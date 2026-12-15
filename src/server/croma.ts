/** Error con código y estado HTTP que las rutas de la API devuelven tal cual (el nombre viene de cuando los datos salían de Croma). */
export class CromaError extends Error {
  constructor(
    readonly code: string,
    message: string,
    readonly status = 502,
  ) {
    super(message);
  }
}

/** One answer per key for `ttlMs`, shared by every rider on this instance, joining a request already in flight. */
export function cached<T>(ttlMs: number, graceMs = 0) {
  const entries = new Map<string, { at: number; value: Promise<T>; last?: { at: number; value: T } }>();
  return (key: string, load: () => Promise<T>): Promise<T> => {
    const hit = entries.get(key);
    if (hit && Date.now() - hit.at < ttlMs) return hit.value;
    const last = hit?.last;
    const entry: { at: number; value: Promise<T>; last?: { at: number; value: T } } = { at: Date.now(), value: Promise.resolve(undefined as T), last };
    entry.value = load().then(
      (value) => {
        entry.last = { at: Date.now(), value };
        return value;
      },
      (error: unknown) => {
        // The source stumbles now and then. A recent answer, which says how old it is, serves a rider better than an error.
        if (last && Date.now() - last.at < graceMs) return last.value;
        entries.delete(key);
        throw error;
      },
    );
    entries.set(key, entry);
    if (entries.size > 2_000) entries.delete(entries.keys().next().value as string);
    return entry.value;
  };
}

export interface Renovable<T> {
  /** El dato: el guardado si está vigente; si venció, el anterior mientras baja el nuevo (si no es más viejo que `maxViejo`). */
  (): Promise<T>;
  /** Lo que haya ya, sin esperar (si venció o no hay nada, dispara la descarga en segundo plano). */
  ya(): T | undefined;
}

/**
 * Un dato de una fuente externa que se renueva cada `ttl` sin hacer esperar a nadie (stale-while-revalidate en memoria):
 * mientras baja el nuevo se sirve el anterior. Si una descarga falla se sigue con el anterior y se reintenta tras
 * `reintento`, doblando la espera en cada fallo seguido hasta `maxReintento` (por defecto, `ttl`): así un error no queda
 * guardado todo el `ttl` ni se insiste sin pausa contra una fuente caída o con cupo.
 */
export function renovable<T>(
  o: { ttl: number | ((valor: T) => number); reintento?: number; maxReintento?: number; maxViejo?: number },
  cargar: () => Promise<T>,
): Renovable<T> {
  const ttlDe = (v: T) => (typeof o.ttl === "function" ? o.ttl(v) : o.ttl);
  const base = o.reintento ?? (typeof o.ttl === "number" ? o.ttl : 60_000);
  const tope = o.maxReintento ?? (typeof o.ttl === "number" ? o.ttl : base);
  let ultimo: { en: number; valor: T } | null = null;
  let enCurso: Promise<T> | null = null;
  let falloEn = 0;
  let fallo: unknown = null;
  let espera = base;
  let proxima = base;

  const pedir = () => {
    const p = cargar().then(
      (valor) => {
        ultimo = { en: Date.now(), valor };
        falloEn = 0;
        proxima = base;
        return valor;
      },
      (e: unknown) => {
        falloEn = Date.now();
        fallo = e;
        espera = proxima;
        proxima = Math.min(tope, proxima * 2);
        if (ultimo) return ultimo.valor;
        throw e;
      },
    );
    enCurso = p;
    // También marca el rechazo como atendido cuando nadie espera la descarga (la disparó ya()).
    const soltar = () => { if (enCurso === p) enCurso = null; };
    p.then(soltar, soltar);
  };

  const vencido = (ahora: number) => !ultimo || ahora - ultimo.en >= ttlDe(ultimo.valor);
  const disparar = (ahora: number) => {
    if (!enCurso && (!falloEn || ahora - falloEn >= espera)) pedir();
  };

  const obtener = (() => {
    const ahora = Date.now();
    if (ultimo && !vencido(ahora)) return Promise.resolve(ultimo.valor);
    disparar(ahora);
    if (ultimo && (!enCurso || ahora - ultimo.en < (o.maxViejo ?? Infinity))) return Promise.resolve(ultimo.valor);
    if (enCurso) return enCurso;
    return Promise.reject(fallo);
  }) as Renovable<T>;
  obtener.ya = () => {
    const ahora = Date.now();
    if (vencido(ahora)) disparar(ahora);
    return ultimo?.valor;
  };
  return obtener;
}
