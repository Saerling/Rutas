import { renovable } from "./croma";
import { metros, relojBogota, type Patron, type Red } from "./red";

/**
 * Modelo de tiempos (scripts/ml/entrenar.py): cuánto tarda de verdad cada tramo entre dos paradas comparado con el
 * horario publicado, según la hora, el día, los festivos, la lluvia y cómo suele ir ese tramo. Se entrena a diario con
 * el historial del GPS abierto de TransMilenio y se publica en la versión "modelo" del repo. Si no hay modelo (o no
 * mejora al horario), todo sigue con el horario como antes.
 */

const MODELO_URL = process.env.MODELO_URL ?? "https://github.com/Saerling/Rutas/releases/download/modelo/modelo.json.gz";
const LLUVIA_URL = "https://api.open-meteo.com/v1/forecast?latitude=4.65&longitude=-74.08&current=precipitation&timezone=America%2FBogota";

interface Arbol { f: number[]; u: number[]; i: number[]; d: number[]; h: number[] }
interface ModeloCrudo {
  version: string;
  caracteristicas: string[];
  franja_h: number;
  media: number;
  sistemas: Record<string, number>;
  festivos: string[];
  te: { tramo: Record<string, number>; tramo_h: Record<string, number>; ruta_h: Record<string, number> };
  arboles: Arbol[];
}
export interface Modelo extends ModeloCrudo { festSet: Set<string>; col: Record<string, number> }

async function bajar(): Promise<Modelo | null> {
  const res = await fetch(MODELO_URL, { signal: AbortSignal.timeout(20_000) });
  if (!res.ok) return null; // todavía no hay modelo publicado
  const m = (await new Response(res.body!.pipeThrough(new DecompressionStream("gzip"))).json()) as ModeloCrudo;
  return { ...m, festSet: new Set(m.festivos), col: Object.fromEntries(m.caracteristicas.map((c, i) => [c, i])) };
}

/**
 * Una descarga por instancia, renovada cada hora (el modelo se reentrena cada hora); mientras no hay modelo publicado
 * se vuelve a mirar cada 10 min (así se empieza a usar apenas sale). Mientras baja el nuevo se usa el anterior.
 */
const cargaModelo = renovable<Modelo | null>({ ttl: (m) => (m ? 3600_000 : 10 * 60_000), reintento: 60_000, maxReintento: 10 * 60_000 }, bajar);

/** Espera la descarga si aún no hay modelo (para la pantalla de estado). Las consultas de los pasajeros usan [contexto]. */
export function modelo(): Promise<Modelo | null> {
  return cargaModelo().catch(() => null);
}

/** Lluvia de ahora en Bogotá (mm en la última hora), de Open-Meteo; 0 si no responde. */
const lluvia = renovable<number>({ ttl: 15 * 60_000, reintento: 60_000, maxReintento: 15 * 60_000 }, () =>
  fetch(LLUVIA_URL, { signal: AbortSignal.timeout(6_000) })
    .then((r) => r.json())
    .then((j: { current?: { precipitation?: number } }) => j.current?.precipitation ?? 0),
);

export function lluviaAhora(): Promise<number> {
  return lluvia().catch(() => 0);
}

export interface Contexto { ms: number; hora: number; dia: number; festivo: number; lluvia: number }

/**
 * El modelo y el contexto de ahora, solo si el modelo ya está en memoria: un pasajero nunca espera su descarga (la
 * dispara en segundo plano y, mientras tanto, se sigue con el horario). Sin lluvia medida aún, 0.
 */
export function contexto(ms = Date.now()): { m: Modelo; ctx: Contexto } | null {
  const m = cargaModelo.ya();
  const mm = lluvia.ya() ?? 0;
  if (!m) return null;
  const { fecha, dia, seg } = relojBogota(ms);
  const iso = `${fecha.slice(0, 4)}-${fecha.slice(4, 6)}-${fecha.slice(6, 8)}`;
  return { m, ctx: { ms, hora: seg / 3600, dia, festivo: m.festSet.has(iso) ? 1 : 0, lluvia: mm } };
}

function evaluar(m: Modelo, x: number[]): number {
  let y = 0;
  for (const a of m.arboles) {
    let n = a.f.length ? 0 : -1;
    while (n >= 0) n = x[a.f[n]] <= a.u[n] ? a.i[n] : a.d[n];
    y += a.h[-n - 1];
  }
  return y;
}

/** Cuántas veces el horario tarda de verdad el tramo k→k+1 del recorrido, a la [hora] dada. */
export function razon(m: Modelo, ctx: Contexto, rd: Red, p: Patron, k: number, hora: number): number {
  const horario = p.t[k + 1] - p.t[k];
  if (horario <= 0) return 1;
  const ruta = rd.rutas[p.r];
  const a = rd.paradas[p.s[k]], b = rd.paradas[p.s[k + 1]];
  const h = ((hora % 24) + 24) % 24;
  const franja = Math.floor(h / m.franja_h);
  const clave = `${ruta[0]}|${a[0]}|${b[0]}`;
  const x = new Array<number>(m.caracteristicas.length);
  const c = m.col;
  x[c.hora] = h;
  x[c.dia] = ctx.dia;
  x[c.festivo] = ctx.festivo;
  x[c.sistema] = m.sistemas[ruta[3]] ?? -1;
  x[c.horario_s] = horario;
  x[c.largo_m] = metros(a[2], a[3], b[2], b[3]);
  x[c.avance] = k / Math.max(1, p.s.length - 2);
  x[c.lluvia] = ctx.lluvia;
  x[c.te_tramo] = m.te.tramo[clave] ?? m.media;
  x[c.te_tramo_h] = m.te.tramo_h[`${clave}|${franja}`] ?? m.media;
  x[c.te_ruta_h] = m.te.ruta_h[`${ruta[0]}|${franja}`] ?? m.media;
  return Math.min(6, Math.max(0.15, Math.exp(evaluar(m, x))));
}

/** Por red (gen) y versión del modelo: un índice de recorrido de otra red o un modelo viejo no se cruzan. */
const cache = new Map<string, number[]>();

/**
 * Los tiempos del recorrido corregidos por el modelo (mismo formato que patron.t: segundos desde la salida hasta cada
 * parada), para un bus que sale de la primera parada a la [hora] de [desde] (por defecto, ahora). Cada tramo usa la
 * hora a la que el bus llega a él. Se guardan por 10 minutos.
 */
export function tiempos(m: Modelo, ctx: Contexto, rd: Red, p: Patron, desdeHora = ctx.hora): number[] {
  const clave = `${rd.gen}|${m.version}|${p.i}|${Math.round(desdeHora * 6)}|${ctx.dia}|${ctx.lluvia > 0.2 ? 1 : 0}|${Math.floor(ctx.ms / 600_000)}`;
  const hecho = cache.get(clave);
  if (hecho) return hecho;
  const t = [0];
  for (let k = 0; k < p.s.length - 1; k++) {
    const horario = p.t[k + 1] - p.t[k];
    t.push(t[k] + (horario > 0 ? horario * razon(m, ctx, rd, p, k, desdeHora + t[k] / 3600) : Math.max(0, horario)));
  }
  if (cache.size > 4000) cache.clear();
  cache.set(clave, t);
  return t;
}

/**
 * Ritmo (km/h) en el tramo k según el horario solo, sin el modelo: el respaldo cuando el modelo aún no carga en la
 * instancia (sin él, los buses se quedaban quietos entre reportes). Misma corrección 0,45 y tope que [ritmo].
 */
export function ritmoHorario(rd: Red, p: Patron, k: number): number | null {
  if (k + 1 >= p.s.length) return null;
  const s = p.t[k + 1] - p.t[k];
  if (s <= 0) return null;
  const a = rd.paradas[p.s[k]], b = rd.paradas[p.s[k + 1]];
  const kmh = (metros(a[2], a[3], b[2], b[3]) / s) * 3.6 * 0.45;
  return Number.isFinite(kmh) && kmh > 0 ? Math.round(Math.min(35, kmh) * 10) / 10 : null;
}

/** Ritmo esperado (km/h) en el tramo k del recorrido: lo usa la app para mover el bus entre reportes. */
export function ritmo(m: Modelo, ctx: Contexto, rd: Red, p: Patron, k: number): number | null {
  if (k + 1 >= p.s.length) return null;
  const horario = p.t[k + 1] - p.t[k];
  if (horario <= 0) return null;
  const a = rd.paradas[p.s[k]], b = rd.paradas[p.s[k + 1]];
  const s = horario * razon(m, ctx, rd, p, k, ctx.hora);
  // Distancia en recta entre paradas / tiempo del tramo sobreestima unas 2 veces lo que se mide en vivo (no cuenta las
  // paradas ni las curvas): 0,45 es la mediana medida (auditoría con 3555 buses). Tope de 35 km/h.
  const kmh = (metros(a[2], a[3], b[2], b[3]) / s) * 3.6 * 0.45;
  return Number.isFinite(kmh) ? Math.round(Math.min(35, kmh) * 10) / 10 : null;
}

// ───────────────────────── Estado (pantalla «Modelo de tiempos» de la app) ─────────────────────────

const GH = "https://api.github.com/repos/Saerling/Rutas/releases/tags/";
interface Activo { name: string; size: number; updated_at: string }
const pedirGh = (tag: string) =>
  fetch(GH + tag, { signal: AbortSignal.timeout(8_000), headers: { Accept: "application/vnd.github+json", "User-Agent": "Rutas", ...(process.env.GITHUB_TOKEN ? { Authorization: `Bearer ${process.env.GITHUB_TOKEN}` } : {}) } })
    .then((r) => (r.ok ? r.json() : null)).catch(() => null) as Promise<{ assets?: Activo[]; updated_at?: string; published_at?: string } | null>;

const versiones = renovable({ ttl: 10 * 60_000 }, () =>
  Promise.all([pedirGh("historial"), pedirGh("modelo")]).then(([h, m]) => ({
    historial: h?.assets?.filter((a) => a.name.startsWith("pasos-")) ?? null,
    modelo: m?.assets?.find((a) => a.name === "modelo.json.gz")?.updated_at ?? null,
  })),
);

/** El próximo entrenamiento: cada hora a los :10, de 5:10 a. m. a 11:10 p. m. (Bogotá). */
function proximo(ms = Date.now()): string {
  for (let h = 0; h < 30; h++) {
    const t = new Date(Math.floor(ms / 3600_000) * 3600_000 + h * 3600_000 + 10 * 60_000);
    const local = (t.getUTCHours() + 19) % 24;
    if (t.getTime() > ms && local >= 5 && local <= 23) return t.toISOString();
  }
  return new Date(ms + 3600_000).toISOString();
}

export interface EstadoModelo {
  /** activo: el servidor ya lo usa · esperando: hay historial pero aún no un modelo publicado · juntando: casi sin datos. */
  estado: "activo" | "esperando" | "juntando";
  enUso: boolean;
  modelo: {
    version: string; publicado: string | null; tramos: number; dias: number; mejoraPct: number;
    errorHorarioS: number; errorModeloS: number; arboles: number; tramosConocidos: number;
  } | null;
  historial: { archivos: number; mb: number; dias: number; ultimo: string | null } | null;
  ahora: { lluviaMm: number; festivo: boolean; hora: string };
  proximo: string;
}

export async function estadoModelo(): Promise<EstadoModelo> {
  const [m, gh, lluvia] = await Promise.all([modelo(), versiones(), lluviaAhora()]);
  const met = (m as unknown as { metricas?: Record<string, number> } | null)?.metricas;
  const h = gh.historial;
  const dias = h ? new Set(h.map((a) => a.name.slice(6, 14))).size : 0;
  const { fecha, seg } = relojBogota();
  const iso = `${fecha.slice(0, 4)}-${fecha.slice(4, 6)}-${fecha.slice(6, 8)}`;
  return {
    estado: m ? "activo" : h && h.length > 0 ? "esperando" : "juntando",
    enUso: !!m,
    modelo: m ? {
      version: m.version, publicado: gh.modelo, tramos: met?.tramos ?? 0, dias: met?.dias ?? 0, mejoraPct: met?.mejora_pct ?? 0,
      errorHorarioS: met?.mae_horario_s ?? 0, errorModeloS: met?.mae_modelo_s ?? 0, arboles: m.arboles.length, tramosConocidos: Object.keys(m.te.tramo).length,
    } : null,
    historial: h ? {
      archivos: h.length, mb: Math.round(h.reduce((a, b) => a + b.size, 0) / 1e5) / 10, dias,
      ultimo: h.map((a) => a.updated_at).sort().at(-1) ?? null,
    } : null,
    ahora: { lluviaMm: lluvia, festivo: !!m?.festSet.has(iso), hora: `${Math.floor(seg / 3600)}:${String(Math.floor((seg % 3600) / 60)).padStart(2, "0")}` },
    proximo: proximo(),
  };
}
