import { CromaError, renovable } from "./croma";
import { leerFeed, leerViajes, type AlertaRt, type Vehiculo, type ViajeRt } from "./gtfsrt";
import { contexto, tiempos } from "./modelo";

/**
 * La red de TransMilenio/SITP sin intermediarios: el índice que arma scripts/red.py con el GTFS oficial
 * (publicado en la versión "red" del repo) y los feeds abiertos de GTFS Realtime de TransMilenio.
 */

const RED_URL = process.env.RED_URL ?? "https://github.com/Saerling/Rutas/releases/download/red/red.json.gz";
const RT = process.env.TRANSMI_RT ?? "https://gtfs.transmilenio.gov.co/";
const RT_TTL_MS = 15_000;
const BOGOTA_MS = -5 * 3600_000;

type RutaCruda = [id: string, corto: string, largo: string, sistema: string, color: string];
type ParadaCruda = [id: string, nombre: string, lat: number, lon: number, estacion: 0 | 1, accesible: 0 | 1, padre: string];

export interface Patron {
  i: number;
  r: number;
  s: number[];
  t: number[];
  p: string;
  d: Record<string, number[]>;
}

interface RedCruda {
  version: string;
  rutas: RutaCruda[];
  paradas: ParadaCruda[];
  patrones: Omit<Patron, "i">[];
  servicios: Record<string, { dias: number[]; mas: string[]; menos: string[] }>;
}

export interface Red {
  version: string;
  rutas: RutaCruda[];
  paradas: ParadaCruda[];
  patrones: Patron[];
  servicios: RedCruda["servicios"];
  rutaIdx: Map<string, number>;
  paradaIdx: Map<string, number>;
  hijos: Map<number, number[]>;
  porRuta: Map<number, Patron[]>;
  porParada: Map<number, Patron[]>;
  nombresNorm: string[];
  /** Cuántas redes ha cargado esta instancia: las cachés que guardan por índice de recorrido (p.i) lo llevan en la clave. */
  gen: number;
}

let generacion = 0;

export function normalizar(t: string): string {
  return t.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
}

async function descargar(): Promise<Red> {
  const res = await fetch(RED_URL, { signal: AbortSignal.timeout(20_000) });
  if (!res.ok) throw new CromaError("red_unavailable", `No se pudo bajar la red (${res.status}).`, 503);
  const cruda = (await new Response(res.body!.pipeThrough(new DecompressionStream("gzip"))).json()) as RedCruda;
  const patrones = cruda.patrones.map((p, i) => ({ ...p, i }));
  const red: Red = {
    ...cruda,
    patrones,
    rutaIdx: new Map(cruda.rutas.map((r, i) => [r[0], i])),
    paradaIdx: new Map(cruda.paradas.map((p, i) => [p[0], i])),
    hijos: new Map(),
    porRuta: new Map(),
    porParada: new Map(),
    nombresNorm: cruda.paradas.map((p) => normalizar(p[1])),
    gen: ++generacion,
  };
  const agregar = <K, V>(m: Map<K, V[]>, k: K, v: V) => { const l = m.get(k); if (l) l.push(v); else m.set(k, [v]); };
  const padreDe = cruda.paradas.map((p) => (p[6] ? red.paradaIdx.get(p[6]) : undefined));
  padreDe.forEach((padre, i) => { if (padre !== undefined) agregar(red.hijos, padre, i); });
  // Un patrón por parada (y por la estación de cada vagón), sin repetirlo y en el orden en que aparece.
  const vistos = new Map<number, Set<Patron>>();
  const poner = (k: number, p: Patron) => {
    let v = vistos.get(k);
    if (!v) { v = new Set(); vistos.set(k, v); }
    if (!v.has(p)) { v.add(p); agregar(red.porParada, k, p); }
  };
  for (const p of patrones) {
    agregar(red.porRuta, p.r, p);
    for (const s of new Set(p.s)) {
      poner(s, p);
      const padre = padreDe[s];
      if (padre !== undefined) poner(padre, p);
    }
  }
  return red;
}

/**
 * Una sola descarga por instancia; se refresca cada 12 h para tomar el GTFS del día. Mientras baja la nueva se sigue
 * sirviendo la anterior (nadie espera la descarga salvo la primera vez). Si falla, se reintenta a los 15 s, luego 30 s…
 * hasta cada 10 min.
 */
export const red = renovable<Red>({ ttl: 12 * 3600_000, reintento: 15_000, maxReintento: 10 * 60_000 }, descargar);

// ───────────────────────── Tiempo real ─────────────────────────

/**
 * Un feed de GTFS Realtime con su caché: vigente [ttl]; vencido, se sirve el anterior mientras baja el nuevo, salvo que
 * tenga más de 8 [ttl] (una instancia que estuvo dormida): entonces se espera el nuevo. Si TransMilenio falla, el último
 * que haya (la app ve la hora del dato) y se reintenta tras [ttl].
 */
function feedRt<T>(archivo: string, ttl: number, leer: (b: Uint8Array) => T) {
  return renovable<T>({ ttl, reintento: ttl, maxReintento: ttl, maxViejo: ttl * 8 }, () =>
    fetch(RT + archivo, { signal: AbortSignal.timeout(10_000), headers: { "User-Agent": "Mozilla/5.0 (Linux; Android 15) Rutas/0.2 (+https://github.com/Saerling/Rutas)", Accept: "*/*" } })
      .then(async (r) => {
        if (!r.ok) {
          const cuerpo = (await r.text().catch(() => "")).slice(0, 160).replace(/\s+/g, " ");
          console.error("[rt]", archivo, r.status, r.headers.get("server"), cuerpo);
          throw new CromaError("feed_unavailable", `TransMilenio respondió ${r.status}.`, 502);
        }
        return leer(new Uint8Array(await r.arrayBuffer()));
      }),
  );
}

export interface Posiciones { ts: number; vehiculos: Vehiculo[]; porRuta: Map<string, Vehiculo[]> }

/** Rastro corto por bus en esta instancia: dice hacia dónde va cuando la ida y la vuelta van por la misma vía. */
const rastro = new Map<string, { lat: number; lon: number; ts: number; mov: number | null }>();

/**
 * Velocidad real de cada bus: el feed no la trae, así que se compara cada reporte con el anterior del mismo bus
 * (en esta instancia). Sirve para ver trancones y para animar el bus en el mapa. `desde` es dónde estaba antes.
 */
export interface Marcha { kmh: number; desde: [number, number]; ts: number }
const ultimoReporte = new Map<string, { lat: number; lon: number; ts: number }>();
export const marchas = new Map<string, Marcha>();

const crudas = feedRt<Posiciones>("positions.pb", RT_TTL_MS, (b) => {
  const { ts, vehiculos } = leerFeed(b);
  for (const v of vehiculos) {
    const antes = ultimoReporte.get(v.id);
    if (antes && v.ts > antes.ts) {
      const dt = v.ts - antes.ts;
      const d = metros(antes.lat, antes.lon, v.lat, v.lon);
      // Saltos imposibles (GPS que brinca, cambio de bus) no cuentan.
      if (dt >= 10 && dt <= 300 && d / dt < 25) marchas.set(v.id, { kmh: Math.round((d / dt) * 3.6 * 10) / 10, desde: [antes.lon, antes.lat], ts: v.ts });
    }
    if (!antes || v.ts > antes.ts) ultimoReporte.set(v.id, { lat: v.lat, lon: v.lon, ts: v.ts });
  }
  return { ts, vehiculos, porRuta: new Map() };
});

const viajesRt = feedRt("tripupdates.pb", 30_000, leerViajes);

/** Buses con GPS reciente por debajo de esto = el feed de posiciones está caído y se completa con el horario. */
const POCOS_GPS = 150;

/** Lo armado con la última foto cruda, por tandas de 15 s (los estimados por horario avanzan con el reloj). */
let armadas: { cruda: Posiciones; tanda: number; valor: Promise<Posiciones> } | null = null;

/**
 * Posiciones de los buses. Si TransMilenio deja de publicar el GPS (pasa: positions.pb queda casi vacío), cada bus
 * que tripupdates.pb dice que va en viaje se ubica sobre su recorrido según la hora de salida y el retraso.
 * Se arma una vez por foto cruda (y tanda de 15 s), no en cada petición.
 */
export async function posiciones(): Promise<Posiciones> {
  const cruda = await crudas();
  const tanda = Math.floor(Date.now() / 15_000);
  if (!armadas || armadas.cruda !== cruda || armadas.tanda !== tanda) {
    const valor = armar(cruda);
    armadas = { cruda, tanda, valor };
    valor.catch(() => { if (armadas?.valor === valor) armadas = null; });
  }
  return armadas.valor;
}

async function armar(p: Posiciones): Promise<Posiciones> {
  const ahora = Date.now() / 1000;
  let vehiculos = p.vehiculos;
  let ts = p.ts;
  const frescos = vehiculos.filter((v) => ahora - v.ts <= 300);
  if (frescos.length < POCOS_GPS) {
    const [rd, vj] = await Promise.all([red(), viajesRt().catch(() => null)]);
    const mc = contexto();
    if (vj) {
      const conGps = new Set(frescos.map((v) => v.id));
      // Con el modelo, el avance de cada bus sigue los tiempos reales de cada tramo a esa hora, no solo el horario.
      const tiemposDe = mc ? (p: Patron, salidaSeg: number) => tiempos(mc.m, mc.ctx, rd, p, salidaSeg / 3600) : undefined;
      vehiculos = [...frescos, ...estimados(rd, vj.viajes, ahora, tiemposDe).filter((v) => !conGps.has(v.id))];
      ts = Math.max(ts, vj.ts);
    }
  }
  const porRuta = new Map<string, Vehiculo[]>();
  for (const v of vehiculos) {
    const l = porRuta.get(v.rutaId);
    if (l) l.push(v); else porRuta.set(v.rutaId, [v]);
  }
  return { ts, vehiculos, porRuta };
}

const segDe = (h: string) => { const [a, b, c] = h.split(":").map(Number); return a * 3600 + b * 60 + (c || 0); };

/** Dónde va cada bus en viaje según su horario: en qué tramo y cuánto lleva, pegado a la vía. */
function estimados(rd: Red, viajes: ViajeRt[], ahora: number, tiemposDe?: (p: Patron, salidaSeg: number) => number[]): Vehiculo[] {
  const out: Vehiculo[] = [];
  const svcs = new Map<string, Set<string>>();
  for (const v of viajes) {
    const ri = rd.rutaIdx.get(v.rutaId);
    if (ri === undefined || v.fecha.length !== 8) continue;
    const y = +v.fecha.slice(0, 4), m = +v.fecha.slice(4, 6), d = +v.fecha.slice(6, 8);
    const sal = segDe(v.inicio);
    const base = Date.UTC(y, m - 1, d) / 1000 - BOGOTA_MS / 1000;
    const e = ahora - (base + sal) - v.retraso;
    if (e < 0 || e > 4 * 3600) continue;
    let activos = svcs.get(v.fecha);
    if (!activos) { activos = serviciosDe(rd, v.fecha, (new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7); svcs.set(v.fecha, activos); }
    // El recorrido: el que tiene una salida a esa hora (o la más cercana, para los viajes agregados).
    let patron: Patron | null = null, mejor = 1800;
    for (const p of rd.porRuta.get(ri) ?? []) {
      if (e > p.t[p.t.length - 1] + 600) continue;
      for (const [svc, salidas] of Object.entries(p.d)) {
        if (!activos.has(svc)) continue;
        for (const x of salidas) { const dd = Math.abs(x - sal); if (dd < mejor) { mejor = dd; patron = p; } }
      }
    }
    if (!patron) continue;
    const t = tiemposDe?.(patron, sal) ?? patron.t;
    let k = 0;
    while (k < t.length - 2 && t[k + 1] <= e) k++;
    if (e >= t[t.length - 1]) continue; // ya llegó
    const f = t[k + 1] > t[k] ? Math.min(1, Math.max(0, (e - t[k]) / (t[k + 1] - t[k]))) : 0;
    const A = rd.paradas[patron.s[k]], B = rd.paradas[patron.s[k + 1]];
    let lat = A[2] + (B[2] - A[2]) * f, lon = A[3] + (B[3] - A[3]) * f;
    const tp = tramoParadas(rd, patron, k);
    if (tp) {
      const { tramo, largos } = tp;
      let falta = tp.total * f;
      for (let i = 0; i < largos.length; i++) {
        if (falta <= largos[i] || i === largos.length - 1) {
          const g = largos[i] > 0 ? Math.min(1, falta / largos[i]) : 0;
          lon = tramo[i][0] + (tramo[i + 1][0] - tramo[i][0]) * g; lat = tramo[i][1] + (tramo[i + 1][1] - tramo[i][1]) * g;
          break;
        }
        falta -= largos[i];
      }
    }
    out.push({
      id: v.vehiculo, tripId: v.tripId, rutaId: v.rutaId, lat, lon, secuencia: k + 2, paradaId: B[0],
      ts: Math.floor(ahora / 15) * 15, etiqueta: v.etiqueta, placa: v.placa, estimado: { patron: patron.i, k, f },
    });
  }
  return out;
}

/** El trazado entre las paradas k y k+1 del recorrido, con el largo de cada pedazo: igual para todos los buses, se calcula una vez. */
const tramosParadas = new WeakMap<Patron, Map<number, { tramo: [number, number][]; largos: number[]; total: number } | null>>();
function tramoParadas(rd: Red, patron: Patron, k: number) {
  let m = tramosParadas.get(patron);
  if (!m) { m = new Map(); tramosParadas.set(patron, m); }
  if (m.has(k)) return m.get(k)!;
  const A = rd.paradas[patron.s[k]], B = rd.paradas[patron.s[k + 1]];
  const ea = enVia(patron, A[2], A[3], 150), eb = enVia(patron, B[2], B[3], 150);
  const tramo = ea && eb ? tramoEntre(patron, ea, eb, 50_000) : null;
  let r: { tramo: [number, number][]; largos: number[]; total: number } | null = null;
  if (tramo && tramo.length > 1) {
    const largos = tramo.slice(1).map((q, i) => metros(tramo[i][1], tramo[i][0], q[1], q[0]));
    r = { tramo, largos, total: largos.reduce((a, b) => a + b, 0) };
  }
  m.set(k, r);
  return r;
}

const alertasRt = feedRt("alerts.pb", 60_000, (b) => leerFeed(b).alertas);

export async function alertas(): Promise<AlertaRt[]> {
  const ahora = Date.now() / 1000;
  return (await alertasRt()).filter((a) => a.hasta === null || a.hasta > ahora);
}

// ───────────────────────── Geometría y estimación ─────────────────────────

const RAD = Math.PI / 180;
const MLAT = 111_320;
const MLON = 111_320 * Math.cos(4.65 * RAD);

export function metros(la1: number, lo1: number, la2: number, lo2: number): number {
  return Math.hypot((la1 - la2) * MLAT, (lo1 - lo2) * MLON);
}

function aSegmento(px: number, py: number, ax: number, ay: number, bx: number, by: number): { d: number; f: number } {
  const dx = bx - ax, dy = by - ay;
  const l2 = dx * dx + dy * dy;
  const f = l2 > 0 ? Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2)) : 0;
  return { d: Math.hypot(px - (ax + f * dx), py - (ay + f * dy)), f };
}

export function rumbo(la1: number, lo1: number, la2: number, lo2: number): number {
  return (Math.atan2((lo2 - lo1) * MLON, (la2 - la1) * MLAT) / RAD + 360) % 360;
}

const difAngulo = (a: number, b: number) => Math.abs(((a - b + 540) % 360) - 180);

export interface Ubicado { patron: Patron; k: number; f: number }

/**
 * En qué recorrido va el bus y por qué tramo (de la parada k a la k+1, con avance f).
 * Primero con la parada y secuencia que reporta el feed; si no cuadra con la posición, por geometría,
 * usando el rastro para separar ida de vuelta.
 */
const ubicados = new WeakMap<Vehiculo, { rd: Red; u: Ubicado | null }>();

/** Igual que [ubicarAhora], una vez por reporte: cada foto trae objetos nuevos, así que se guarda por objeto (y red). */
export function ubicar(rd: Red, v: Vehiculo): Ubicado | null {
  const hecho = ubicados.get(v);
  if (hecho && hecho.rd === rd) return hecho.u;
  const u = ubicarAhora(rd, v);
  ubicados.set(v, { rd, u });
  return u;
}

function ubicarAhora(rd: Red, v: Vehiculo): Ubicado | null {
  const ri = rd.rutaIdx.get(v.rutaId);
  if (ri === undefined) return null;
  if (v.estimado) return { patron: rd.patrones[v.estimado.patron], k: v.estimado.k, f: v.estimado.f };
  const patrones = rd.porRuta.get(ri) ?? [];
  const px = v.lon * MLON, py = v.lat * MLAT;
  const P = rd.paradas;

  // Igual resultado si se llama varias veces con el mismo reporte (antes la segunda llamada perdía el rumbo y el bus
  // cambiaba de sentido o de camino según quién preguntara primero).
  const previo = rastro.get(v.id);
  if (!previo || v.ts - previo.ts > 420) rastro.set(v.id, { lat: v.lat, lon: v.lon, ts: v.ts, mov: null });
  else if (v.ts > previo.ts && metros(previo.lat, previo.lon, v.lat, v.lon) > 40) rastro.set(v.id, { lat: v.lat, lon: v.lon, ts: v.ts, mov: rumbo(previo.lat, previo.lon, v.lat, v.lon) });
  const mov = rastro.get(v.id)!.mov;

  const candidatos: { d: number; patron: Patron; k: number; f: number; g: number; s: number }[] = [];
  const reportada = rd.paradaIdx.get(v.paradaId);
  for (const patron of patrones) {
    for (let k = 0; k < patron.s.length - 1; k++) {
      const a = P[patron.s[k]], b = P[patron.s[k + 1]];
      const { d, f } = aSegmento(px, py, a[3] * MLON, a[2] * MLAT, b[3] * MLON, b[2] * MLAT);
      if (d > 120) continue;
      // El feed dice "voy hacia la parada X": preferir el tramo que termina ahí y con la misma secuencia.
      const s = (patron.s[k + 1] === reportada ? 0 : 1) + (k + 2 === v.secuencia || k + 1 === v.secuencia ? 0 : 0.5);
      candidatos.push({ d, patron, k, f, g: rumbo(a[2], a[3], b[2], b[3]), s });
    }
  }
  let lista = candidatos;
  if (mov !== null) {
    const enSentido = lista.filter((c) => difAngulo(c.g, mov!) <= 70);
    if (enSentido.length) lista = enSentido;
  }
  if (!lista.length) return null;
  lista.sort((a, b) => a.s - b.s || a.d - b.d);
  const mejor = lista[0];
  if (mov === null && mejor.s >= 1) {
    // Sin rumbo ni parada que lo confirme: si los empatados van en sentidos opuestos, no adivinar.
    const cerca = lista.filter((c) => c.d <= mejor.d + 25);
    if (cerca.some((c) => difAngulo(c.g, mejor.g) > 70)) return null;
  }
  return { patron: mejor.patron, k: mejor.k, f: mejor.f };
}

/**
 * Dónde cae un punto (por ejemplo tu GPS dentro del bus) en el recorrido [p], entre las paradas [desde] y [hasta]:
 * tramo k (de la parada k a la k+1), avance f y distancia d en metros. null si está a más de [maxM] de la vía.
 */
export function ubicarPunto(rd: Red, p: Patron, lat: number, lon: number, desde = 0, hasta = p.s.length - 1, maxM = 150): { k: number; f: number; d: number } | null {
  const px = lon * MLON, py = lat * MLAT;
  const P = rd.paradas;
  let mejor: { k: number; f: number; d: number } | null = null;
  for (let k = Math.max(0, desde); k < Math.min(hasta, p.s.length - 1); k++) {
    const a = P[p.s[k]], b = P[p.s[k + 1]];
    if (!a || !b) continue;
    const { d, f } = aSegmento(px, py, a[3] * MLON, a[2] * MLAT, b[3] * MLON, b[2] * MLAT);
    if (d <= maxM && (!mejor || d < mejor.d)) mejor = { k, f, d };
  }
  return mejor;
}

/** Segundos que le faltan al bus (desde su reporte) para llegar a la parada j del recorrido ([t]: tiempos del modelo o del horario). */
export function faltan(u: Ubicado, j: number, t: number[] = u.patron.t): number {
  const k1 = Math.min(u.k + 1, t.length - 1);
  return (1 - u.f) * (t[k1] - t[u.k]) + (t[j] - t[k1]);
}

// ───────────────────────── Horario ─────────────────────────

/** Fecha y segundos del día en Bogotá. */
export function relojBogota(ms = Date.now()): { fecha: string; dia: number; seg: number } {
  const d = new Date(ms + BOGOTA_MS);
  const fecha = d.toISOString().slice(0, 10).replaceAll("-", "");
  return { fecha, dia: (d.getUTCDay() + 6) % 7, seg: d.getUTCHours() * 3600 + d.getUTCMinutes() * 60 + d.getUTCSeconds() };
}

export function serviciosDe(rd: Red, fecha: string, dia: number): Set<string> {
  const activos = new Set<string>();
  for (const [id, s] of Object.entries(rd.servicios)) {
    if (s.menos.includes(fecha)) continue;
    if (s.dias[dia] || s.mas.includes(fecha)) activos.add(id);
  }
  return activos;
}

/** Horas (segundos desde la medianoche de hoy) a las que el recorrido pasa por la parada j, hoy. */
export function pasadasHoy(rd: Red, patron: Patron, j: number, ms = Date.now()): number[] {
  const hoy = relojBogota(ms);
  const ayer = relojBogota(ms - 86_400_000);
  const sHoy = serviciosDe(rd, hoy.fecha, hoy.dia);
  const sAyer = serviciosDe(rd, ayer.fecha, ayer.dia);
  const out: number[] = [];
  for (const [svc, salidas] of Object.entries(patron.d)) {
    if (sHoy.has(svc)) for (const x of salidas) out.push(x + patron.t[j]);
    if (sAyer.has(svc)) for (const x of salidas) if (x + patron.t[j] >= 86_400) out.push(x + patron.t[j] - 86_400);
  }
  return out.sort((a, b) => a - b);
}

export function decodificar(p: string): [number, number][] {
  const out: [number, number][] = [];
  let i = 0, lat = 0, lon = 0;
  while (i < p.length) {
    for (const k of [0, 1]) {
      let r = 0, s = 0, b: number;
      do { b = p.charCodeAt(i++) - 63; r |= (b & 0x1f) << s; s += 5; } while (b >= 0x20);
      const d = r & 1 ? ~(r >> 1) : r >> 1;
      if (k === 0) lat += d; else lon += d;
    }
    out.push([lon / 1e5, lat / 1e5]);
  }
  return out;
}

// ───────────────────────── Sobre la vía ─────────────────────────

/** Por objeto: cada red nueva trae patrones nuevos, así que un índice viejo nunca da el trazo de otro recorrido. No se debe modificar. */
const trazos = new WeakMap<Patron, [number, number][]>();
export function trazo(p: Patron): [number, number][] {
  let t = trazos.get(p);
  if (!t) { t = decodificar(p.p); trazos.set(p, t); }
  return t;
}

/** Un punto pegado al trazado de un recorrido: dónde queda, hacia dónde apunta la vía y en qué tramo va. */
export interface EnVia { lat: number; lon: number; rumbo: number; i: number; f: number; d: number }

/**
 * Pega un punto GPS a la vía por donde pasa el recorrido (el GPS de los buses cae a veces sobre las manzanas) y da
 * el rumbo de la calle en ese punto, no el de la recta entre dos paraderos. [cerca] limita la búsqueda alrededor
 * de un tramo ya conocido.
 */
export function enVia(p: Patron, lat: number, lon: number, maxM = 60): EnVia | null {
  const t = trazo(p);
  if (t.length < 2) return null;
  const px = lon * MLON, py = lat * MLAT;
  let mejor: EnVia | null = null;
  for (let i = 0; i < t.length - 1; i++) {
    const a = t[i], b = t[i + 1];
    const { d, f } = aSegmento(px, py, a[0] * MLON, a[1] * MLAT, b[0] * MLON, b[1] * MLAT);
    if (d > maxM || (mejor && d >= mejor.d)) continue;
    if (a[0] === b[0] && a[1] === b[1]) continue;
    mejor = { lat: a[1] + (b[1] - a[1]) * f, lon: a[0] + (b[0] - a[0]) * f, rumbo: Math.round(rumbo(a[1], a[0], b[1], b[0])), i, f, d };
  }
  return mejor;
}

/**
 * El camino del bus por su recorrido, desde un poco atrás de donde va hasta ~1,5 km adelante ([lon, lat], en orden de
 * marcha y con un punto cada ~30 m como mínimo). La app mueve el bus por aquí entre reportes: así sigue las calles y
 * no corta manzanas en línea recta.
 */
export function caminoDesde(p: Patron, v: EnVia, atrasM = 200, adelanteM = 1500): [number, number][] {
  const t = trazo(p);
  const atras: [number, number][] = [];
  let d = 0;
  for (let k = v.i; k >= 0 && d < atrasM; k--) {
    const q = t[k], prev = atras.length ? atras[atras.length - 1] : [v.lon, v.lat];
    d += metros(prev[1], prev[0], q[1], q[0]);
    atras.push(q);
  }
  const adelante: [number, number][] = [];
  d = 0;
  let ult: [number, number] = [v.lon, v.lat];
  let previo: [number, number] = ult;
  for (let k = v.i + 1; k < t.length && d < adelanteM; k++) {
    const q = t[k];
    d += metros(previo[1], previo[0], q[1], q[0]);
    previo = q;
    adelante.push(q); ult = q; // el trazo ya viene simplificado: adelgazarlo más cortaba glorietas y retornos
  }
  const r = (x: number) => Math.round(x * 1e5) / 1e5;
  return [...atras.reverse(), [v.lon, v.lat] as [number, number], ...adelante].map(([x, y]) => [r(x), r(y)] as [number, number]);
}

/** El pedazo de trazado entre dos puntos pegados a la vía, en orden de recorrido ([lon, lat]). Null si va hacia atrás o es muy largo. */
export function tramoEntre(p: Patron, a: EnVia, b: EnVia, maxM = 1500): [number, number][] | null {
  if (b.i < a.i || (b.i === a.i && b.f < a.f)) return null;
  const t = trazo(p);
  const out: [number, number][] = [[a.lon, a.lat], ...t.slice(a.i + 1, b.i + 1), [b.lon, b.lat]];
  let largo = 0;
  for (let k = 1; k < out.length; k++) largo += metros(out[k - 1][1], out[k - 1][0], out[k][1], out[k][0]);
  return largo <= maxM ? out : null;
}
