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

let cargando: Promise<Modelo | null> | null = null;
let cargadoEn = 0;

async function bajar(): Promise<Modelo | null> {
  const res = await fetch(MODELO_URL, { signal: AbortSignal.timeout(20_000) });
  if (!res.ok) return null; // todavía no hay modelo publicado
  const m = (await new Response(res.body!.pipeThrough(new DecompressionStream("gzip"))).json()) as ModeloCrudo;
  return { ...m, festSet: new Set(m.festivos), col: Object.fromEntries(m.caracteristicas.map((c, i) => [c, i])) };
}

/** Una descarga por instancia, renovada cada 6 h (el modelo se reentrena a diario). */
export function modelo(): Promise<Modelo | null> {
  if (!cargando || Date.now() - cargadoEn > 6 * 3600_000) {
    cargadoEn = Date.now();
    const antes = cargando;
    cargando = bajar().catch(() => (antes ? antes : null));
  }
  return cargando;
}

let lluviaFoto: { en: number; mm: Promise<number> } | null = null;
/** Lluvia de ahora en Bogotá (mm en la última hora), de Open-Meteo; 0 si no responde. */
export function lluviaAhora(): Promise<number> {
  if (!lluviaFoto || Date.now() - lluviaFoto.en > 15 * 60_000) {
    lluviaFoto = {
      en: Date.now(),
      mm: fetch(LLUVIA_URL, { signal: AbortSignal.timeout(6_000) })
        .then((r) => r.json())
        .then((j: { current?: { precipitation?: number } }) => j.current?.precipitation ?? 0)
        .catch(() => 0),
    };
  }
  return lluviaFoto.mm;
}

export interface Contexto { ms: number; hora: number; dia: number; festivo: number; lluvia: number }

export async function contexto(ms = Date.now()): Promise<{ m: Modelo; ctx: Contexto } | null> {
  const [m, lluvia] = await Promise.all([modelo(), lluviaAhora()]);
  if (!m) return null;
  const { fecha, dia, seg } = relojBogota(ms);
  const iso = `${fecha.slice(0, 4)}-${fecha.slice(4, 6)}-${fecha.slice(6, 8)}`;
  return { m, ctx: { ms, hora: seg / 3600, dia, festivo: m.festSet.has(iso) ? 1 : 0, lluvia } };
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

const cache = new Map<string, number[]>();

/**
 * Los tiempos del recorrido corregidos por el modelo (mismo formato que patron.t: segundos desde la salida hasta cada
 * parada), para un bus que sale de la primera parada a la [hora] de [desde] (por defecto, ahora). Cada tramo usa la
 * hora a la que el bus llega a él. Se guardan por 10 minutos.
 */
export function tiempos(m: Modelo, ctx: Contexto, rd: Red, p: Patron, desdeHora = ctx.hora): number[] {
  const clave = `${p.i}|${Math.round(desdeHora * 6)}|${ctx.dia}|${ctx.lluvia > 0.2 ? 1 : 0}|${Math.floor(ctx.ms / 600_000)}`;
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

/** Ritmo esperado (km/h) en el tramo k del recorrido: lo usa la app para mover el bus entre reportes. */
export function ritmo(m: Modelo, ctx: Contexto, rd: Red, p: Patron, k: number): number | null {
  if (k + 1 >= p.s.length) return null;
  const horario = p.t[k + 1] - p.t[k];
  if (horario <= 0) return null;
  const a = rd.paradas[p.s[k]], b = rd.paradas[p.s[k + 1]];
  const s = horario * razon(m, ctx, rd, p, k, ctx.hora);
  const kmh = (metros(a[2], a[3], b[2], b[3]) / s) * 3.6;
  return Number.isFinite(kmh) ? Math.round(Math.min(60, kmh) * 10) / 10 : null;
}
