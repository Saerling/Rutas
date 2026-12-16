import { humanizeAlert } from "@/transit/alerts";
import { dedupeRoutes, describeRoute } from "@/transit/codes";
import type { Alert, Arrival, Bus, Feed, Health, IncomingBus, LiveBus, Nearby, Traffic, TrafficCell, TrafficLevel, Vehicles, RouteDetail, RouteLive, RouteRef, SearchResult, Stop, StopDetail, StopsArrivals, StopsBatch } from "@/transit/types";

import type { AlertaRt, Vehiculo } from "./gtfsrt";
import { conTomTom } from "./tomtom";
import { contexto, ritmo, ritmoHorario, tiempos, type Contexto, type Modelo } from "./modelo";
import { alertas, caminoDesde, enVia, faltan, marchas, metros, tramoEntre, normalizar, pasadasHoy, posiciones, red, relojBogota, rumbo, trazo, ubicar, ubicarPunto, type EnVia, type Patron, type Posiciones, type Red, type Ubicado } from "./red";

/**
 * Todo sale de los datos abiertos de TransMilenio: el GTFS (índice "red") y sus feeds de GTFS Realtime.
 * Sin Croma, sin créditos. Las llegadas en vivo se calculan con la posición del bus y los tiempos del horario.
 */

const VIEJO_S = 300;
const iso = (s: number) => new Date(s * 1000).toISOString().replace(/\.\d+Z$/, "Z");

type Mc = { m: Modelo; ctx: Contexto } | null;

/**
 * Lo que se deriva de la red una sola vez (no en cada petición): la descripción de cada ruta, sus alias normalizados,
 * sus fichas (para filtrar por código) y, a medida que se piden, las rutas de cada paradero. Una red nueva trae su propio
 * índice. Los objetos son compartidos: no se modifican.
 */
interface Indice {
  refs: RouteRef[];
  norm: Map<RouteRef, { alias: string[]; compactos: string[]; nombre: string }>;
  fichas: Set<string>[];
  rutasParada: Map<number, RouteRef[]>;
}
const indices = new WeakMap<Red, Indice>();

function indice(rd: Red): Indice {
  let x = indices.get(rd);
  if (!x) {
    const refs = rd.rutas.map((r) => describeRoute({ id: r[0], shortName: r[1], longName: r[2], system: r[3] }));
    const norm = new Map<RouteRef, { alias: string[]; compactos: string[]; nombre: string }>();
    for (const r of refs) {
      const alias = r.aliases.map(normalizar);
      norm.set(r, { alias, compactos: alias.map((a) => a.replace(/ /g, "")), nombre: normalizar(r.name) });
    }
    // También el nombre corto tal como viene en el feed (el planeador lo usa así y a veces difiere del alias).
    x = { refs, norm, fichas: refs.map((r, i) => new Set([r.code, ...(r.aliases ?? []), rd.rutas[i][1]].filter((c): c is string => typeof c === "string" && c.length > 0).flatMap(fichas))), rutasParada: new Map() };
    indices.set(rd, x);
  }
  return x;
}

function ref(rd: Red, i: number): RouteRef {
  return indice(rd).refs[i];
}

function rutasDe(rd: Red, parada: number): RouteRef[] {
  const x = indice(rd);
  let hecho = x.rutasParada.get(parada);
  if (!hecho) {
    const pats = rd.porParada.get(parada) ?? [];
    hecho = dedupeRoutes([...new Set(pats.map((p) => p.r))].map((i) => ref(rd, i))).sort((a, b) => a.code.localeCompare(b.code, "es", { numeric: true }));
    x.rutasParada.set(parada, hecho);
  }
  return hecho;
}

function parada(rd: Red, i: number, desde?: { lat: number; lon: number }): Stop {
  const p = rd.paradas[i];
  return {
    id: p[0], name: p[1], kind: p[4] ? "station" : "stop", lat: p[2], lon: p[3], accessible: !!p[5],
    distanceM: desde ? Math.round(metros(desde.lat, desde.lon, p[2], p[3])) : null,
    routes: rutasDe(rd, i),
  };
}

/** Paraderos que un pasajero reconoce: estaciones y paradas sueltas, no los vagones de cada estación. */
function visible(rd: Red, i: number): boolean {
  const p = rd.paradas[i];
  return !p[6] && (rd.porParada.get(i)?.length ?? 0) > 0;
}

export async function nearby(lat: number, lon: number): Promise<Nearby> {
  const rd = await red();
  const cerca: [number, number][] = [];
  rd.paradas.forEach((p, i) => {
    const d = metros(lat, lon, p[2], p[3]);
    if (d <= 700 && visible(rd, i)) cerca.push([d, i]);
  });
  cerca.sort((a, b) => a[0] - b[0]);
  return { stops: cerca.slice(0, 25).map(([, i]) => parada(rd, i, { lat, lon })) };
}

export async function search(query: string): Promise<SearchResult> {
  const rd = await red();
  const q = normalizar(query);
  if (!q) return { stops: [], routes: [] };
  const palabras = q.split(" ");
  const stops: [number, number][] = [];
  rd.nombresNorm.forEach((n, i) => {
    if (!visible(rd, i) || !palabras.every((w) => n.includes(w))) return;
    stops.push([n.startsWith(q) ? 0 : n.includes(q) ? 1 : 2, i]);
  });
  stops.sort((a, b) => a[0] - b[0] || rd.paradas[a[1]][1].length - rd.paradas[b[1]][1].length);
  const qc = q.replace(/ /g, "");
  const { refs, norm } = indice(rd);
  const exacta = (r: RouteRef) => norm.get(r)!.alias.includes(q);
  const routes = dedupeRoutes(refs.filter((r) => { const n = norm.get(r)!; return n.compactos.some((a) => a.startsWith(qc)) || n.nombre.includes(q); }))
    .sort((a, b) => Number(!exacta(a)) - Number(!exacta(b)) || a.code.length - b.code.length)
    .slice(0, 15);
  return { stops: stops.slice(0, 15).map(([, i]) => parada(rd, i)), routes };
}

function aAlerta(rd: Red, a: AlertaRt): Alert {
  const routes = a.rutas.flatMap((id) => {
    const i = rd.rutaIdx.get(id);
    return i === undefined ? [] : [rd.rutas[i][1]];
  });
  const h = humanizeAlert({ effect: a.efecto, description: a.detalle || a.titulo, routes });
  return { id: a.id, effect: a.efecto, title: h.title, detail: h.detail, places: h.places, note: h.note, routes, until: a.hasta ? iso(a.hasta) : null };
}

async function alertasDe(rd: Red, filtro: { paradas?: Set<string>; ruta?: string }): Promise<Alert[]> {
  const todas = await alertas().catch(() => [] as AlertaRt[]);
  return todas
    .filter((a) => (filtro.ruta ? a.rutas.includes(filtro.ruta) : a.paradas.some((p) => filtro.paradas?.has(p))))
    .slice(0, 6)
    .map((a) => aAlerta(rd, a));
}

function feedDe(ts: number): Feed {
  return { asOf: iso(ts), live: Date.now() / 1000 - ts <= VIEJO_S };
}

/** Sin posiciones (el feed no respondió y no hay ninguna anterior): la hora de ahora, no en vivo. */
function sinFeed(ahora = Date.now() / 1000): Feed {
  return { asOf: iso(ahora), live: false };
}

/** Un vagón se muestra como su estación: el pasajero busca "Héroes", no "Héroes A - 4 ó 6". */
function publica(rd: Red, k: number): number {
  const padre = rd.paradas[k][6];
  return padre ? (rd.paradaIdx.get(padre) ?? k) : k;
}

function paradaCorta(rd: Red, k: number) {
  const p = rd.paradas[publica(rd, k)];
  return { id: p[0], name: p[1], lat: p[2], lon: p[3] };
}

function nombreParada(rd: Red, id: string): string | null {
  const i = rd.paradaIdx.get(id);
  return i === undefined ? null : rd.paradas[publica(rd, i)][1];
}

/** El reporte del bus pegado a la vía de su recorrido, una vez por reporte (lo piden aBus y el camino del bus). */
const vias = new WeakMap<Vehiculo, { patron: Patron; via: EnVia | null }>();
function viaDe(v: Vehiculo, u: Ubicado): EnVia | null {
  const hecho = vias.get(v);
  if (hecho && hecho.patron === u.patron) return hecho.via;
  const via = enVia(u.patron, v.lat, v.lon);
  vias.set(v, { patron: u.patron, via });
  return via;
}

/** [u]: el recorrido ya calculado (ubicar() guarda uno por reporte). */
function aBus(rd: Red, v: Vehiculo, u: Ubicado | null = ubicar(rd, v)): Bus {
  let bearing: number | null = null;
  let nextStop = nombreParada(rd, v.paradaId);
  let lat = v.lat, lon = v.lon;
  if (u) {
    // Sobre la vía: posición pegada a la calle y rumbo de la calle (no la recta entre paraderos).
    const via = viaDe(v, u);
    if (via) { lat = via.lat; lon = via.lon; bearing = via.rumbo; }
    if (u.k + 1 < u.patron.s.length) {
      nextStop = rd.paradas[publica(rd, u.patron.s[u.k + 1])][1];
      if (bearing === null) {
        const a = rd.paradas[u.patron.s[u.k]], b = rd.paradas[u.patron.s[u.k + 1]];
        bearing = Math.round(rumbo(a[2], a[3], b[2], b[3]));
      }
    }
  } else {
    // Sin recorrido seguro: el rumbo de lo que acaba de moverse, si se movió.
    const m = marchas.get(v.id);
    if (m && m.ts === v.ts && metros(m.desde[1], m.desde[0], v.lat, v.lon) > 30) bearing = Math.round(rumbo(m.desde[1], m.desde[0], v.lat, v.lon));
  }
  const toward = u ? rd.paradas[publica(rd, u.patron.s[u.patron.s.length - 1])][1] : null;
  return { id: v.id, lat: round5(lat), lon: round5(lon), nextStop, plate: v.placa || null, reportedAt: iso(v.ts), bearing, label: v.etiqueta || null, toward };
}

const round5 = (x: number) => Math.round(x * 1e5) / 1e5;

/** Paradas que cuentan como "este paradero": él y, si es una estación, sus vagones. */
function objetivoDe(rd: Red, i: number): Set<number> {
  return new Set([i, ...(rd.hijos.get(i) ?? [])]);
}

/**
 * Las próximas llegadas a un paradero: en vivo con los buses ubicados en su recorrido ([pos] solo si el feed está en
 * vivo) y, para las rutas sin buses ubicados, del horario (próximos 90 min). Máximo 30.
 */
function llegadasDe(rd: Red, i: number, pos: Posiciones | null, mc: Mc, ahora: number): Arrival[] {
  const objetivo = objetivoDe(rd, i);
  const patrones = rd.porParada.get(i) ?? [];
  const llegadas: (Arrival & { _s: number })[] = [];
  const conVivo = new Set<number>();

  // En vivo: buses de las rutas que paran aquí, ubicados en su recorrido antes de esta parada.
  if (pos) {
    for (const r of new Set(patrones.map((p) => p.r))) {
      for (const v of pos.porRuta.get(rd.rutas[r][0]) ?? []) {
        if (ahora - v.ts > VIEJO_S) continue;
        const u = ubicar(rd, v);
        if (!u) continue;
        const j = u.patron.s.findIndex((s, x) => x > u.k && objetivo.has(s));
        if (j < 0) continue;
        // Con el modelo: los tiempos de cada tramo a esta hora (con la hora de salida aproximada del bus).
        const t = mc ? tiempos(mc.m, mc.ctx, rd, u.patron, mc.ctx.hora - u.patron.t[u.k] / 3600) : u.patron.t;
        const en = v.ts + faltan(u, j, t) - ahora;
        if (en < -90 || en > 90 * 60) continue;
        const rr = ref(rd, r);
        conVivo.add(r);
        llegadas.push({
          routeId: rr.id, code: rr.code, aliases: rr.aliases, name: rr.name, system: rr.system,
          minutes: Math.max(0, Math.floor(en / 60)), at: iso(ahora + Math.max(0, en)), basis: "estimated", delaySeconds: null,
          vehicle: v.etiqueta || null, plate: v.placa || null, _s: en,
        });
      }
    }
  }

  // Del horario: rutas sin buses ubicados (o todas, si el feed está caído), próximas 90 minutos.
  const { seg } = relojBogota(ahora * 1000);
  for (const p of patrones) {
    if (conVivo.has(p.r)) continue;
    const j = p.s.findIndex((s, x) => x < p.s.length - 1 && objetivo.has(s));
    if (j < 0) continue;
    const rr = ref(rd, p.r);
    for (const h of pasadasHoy(rd, p, j, ahora * 1000).filter((h) => h >= seg - 60 && h <= seg + 90 * 60).slice(0, 4)) {
      const en = h - seg;
      llegadas.push({
        routeId: rr.id, code: rr.code, aliases: rr.aliases, name: rr.name, system: rr.system,
        minutes: Math.max(0, Math.floor(en / 60)), at: iso(ahora + en), basis: "scheduled", delaySeconds: null, vehicle: null, plate: null, _s: en,
      });
    }
  }
  llegadas.sort((a, b) => a._s - b._s);
  const vistos = new Set<string>();
  return llegadas
    .filter((a) => { const k = `${a.code}|${a.vehicle ?? a.at}`; if (vistos.has(k)) return false; vistos.add(k); return true; })
    .slice(0, 30)
    .map(({ _s, ...a }) => a);
}

export async function stopDetail(stopId: string): Promise<StopDetail | null> {
  const rd = await red();
  const i = rd.paradaIdx.get(stopId);
  if (i === undefined) return null;
  const ids = new Set([...objetivoDe(rd, i)].map((k) => rd.paradas[k][0]));
  const [pos, avisos] = await Promise.all([posiciones().catch(() => null), alertasDe(rd, { paradas: ids })]);
  const mc = contexto();
  const ahora = Date.now() / 1000;
  const feed = pos ? feedDe(pos.ts) : sinFeed(ahora);
  const vivo = pos && feed.live ? pos : null;
  const arrivals = llegadasDe(rd, i, vivo, mc, ahora);

  const p = rd.paradas[i];
  const sirven = new Set((rd.porParada.get(i) ?? []).map((x) => rd.rutas[x.r][0]));
  const incoming: IncomingBus[] = vivo
    ? vivo.vehiculos
        .filter((v) => sirven.has(v.rutaId) && ahora - v.ts <= VIEJO_S && metros(p[2], p[3], v.lat, v.lon) <= 3000)
        .slice(0, 40)
        .map((v) => vivoDe(rd, v, mc) ?? (() => { const rr = ref(rd, rd.rutaIdx.get(v.rutaId)!); return { ...aBus(rd, v), code: rr.code, system: rr.system }; })())
    : [];

  return { feed, stop: parada(rd, i), arrivals, incoming, alerts: avisos };
}

/** Tope de paraderos por consulta en /api/stops?ids=. */
export const MAX_PARADEROS = 20;

/** Solo las llegadas de varios paraderos a la vez (una sola foto del feed para todos). Los ids que no existen se omiten. */
export async function stopsArrivals(ids: string[]): Promise<StopsArrivals> {
  const rd = await red();
  const pos = await posiciones().catch(() => null);
  const mc = contexto();
  const ahora = Date.now() / 1000;
  const feed = pos ? feedDe(pos.ts) : sinFeed(ahora);
  const vivo = pos && feed.live ? pos : null;
  const stops: StopsArrivals["stops"] = [];
  for (const id of new Set(ids)) {
    const i = rd.paradaIdx.get(id);
    if (i !== undefined) stops.push({ id, arrivals: llegadasDe(rd, i, vivo, mc, ahora) });
  }
  return { feed, stops };
}

/** El detalle completo de varios paraderos (lo mismo que /api/stops/{id} para cada uno). Los ids que no existen se omiten. */
export async function stopsDetail(ids: string[]): Promise<StopsBatch> {
  const detalles = await Promise.all([...new Set(ids)].map(stopDetail));
  const stops = detalles.filter((d): d is StopDetail => d !== null);
  return { feed: stops[0]?.feed ?? (await health()).feed, stops };
}

function horaTexto(s: number): string {
  const h = Math.floor(s / 3600) % 24, m = Math.floor((s % 3600) / 60);
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

/**
 * [live]: solo lo que cambia (feed, buses y avisos) más la ruta (lo mínimo para identificarla), para refrescar una
 * ruta ya abierta sin volver a bajar su trazo y paradas. [patterns]: añade los recorridos (la web los usa; la app no).
 */
export async function routeDetail(routeId: string, opciones: { live?: boolean; patterns?: boolean } = {}): Promise<RouteDetail | RouteLive | null> {
  const rd = await red();
  const r = rd.rutaIdx.get(routeId);
  if (r === undefined) return null;
  const pats = [...(rd.porRuta.get(r) ?? [])].sort((a, b) => cuenta(b) - cuenta(a));
  const main = pats[0];
  if (!main) return null;
  const [pos, avisos] = await Promise.all([posiciones().catch(() => null), alertasDe(rd, { ruta: routeId })]);
  const mc = contexto();
  const ahora = Date.now() / 1000;
  const feed = pos ? feedDe(pos.ts) : sinFeed(ahora);
  const buses = (pos?.porRuta.get(routeId) ?? []).filter((v) => ahora - v.ts <= VIEJO_S).map((v) => vivoDe(rd, v, mc) ?? aBus(rd, v));
  if (opciones.live) return { feed, route: ref(rd, r), buses, alerts: avisos };
  const hoy = pasadasHoy(rd, main, 0);
  return {
    feed,
    route: { ...ref(rd, r), firstDeparture: hoy.length ? horaTexto(hoy[0]) : null, lastDeparture: hoy.length ? horaTexto(hoy[hoy.length - 1]) : null },
    path: trazo(main),
    ...(opciones.patterns ? { patterns: pats.slice(0, 4).map((p) => ({ path: trazo(p), stops: p.s.map((k) => rd.paradas[k][0]) })) } : {}),
    variants: sentidos(rd, pats),
    stops: main.s.map((k) => paradaCorta(rd, k)),
    buses,
    alerts: avisos,
  };
}

/** Un recorrido por destino (el que más sale hoy), con sus salidas de hoy desde la primera parada. */
function sentidos(rd: Red, pats: Patron[]) {
  const conHoy = pats.map((p) => ({ p, hoy: pasadasHoy(rd, p, 0) })).sort((a, b) => b.hoy.length - a.hoy.length || cuenta(b.p) - cuenta(a.p));
  const vistos = new Set<string>();
  const out = [];
  for (const { p, hoy } of conHoy) {
    const toward = rd.paradas[publica(rd, p.s[p.s.length - 1])][1];
    if (vistos.has(toward) || (!hoy.length && out.length)) continue;
    vistos.add(toward);
    out.push({ toward, stops: p.s.map((k) => paradaCorta(rd, k)), path: trazo(p), departures: [...new Set(hoy.map(horaTexto))] });
    if (out.length === 4) break;
  }
  return out;
}

function cuenta(p: Patron): number {
  return Object.values(p.d).reduce((n, v) => n + v.length, 0);
}

/** Novedades activas de toda la red, sin repetir las que dicen lo mismo. */
export async function allAlerts(): Promise<{ alerts: Alert[] }> {
  const rd = await red();
  const vistas = new Map<string, Alert>();
  for (const a of await alertas()) {
    const x = aAlerta(rd, a);
    const k = `${x.title}|${x.detail}`;
    const prev = vistas.get(k);
    if (prev) prev.routes = [...new Set([...prev.routes, ...x.routes])];
    else vistas.set(k, x);
  }
  return { alerts: [...vistas.values()].slice(0, 80) };
}

export async function health(): Promise<Health> {
  const pos = await posiciones().catch(() => null);
  return { feed: pos ? feedDe(pos.ts) : sinFeed() };
}

// ───────────────────────── Buses en vivo y tráfico ─────────────────────────

const MIXTO = new Set(["zonal_urbano", "zonal_complementario", "zonal_especial", "alimentador", "other"]);
/** Lo que el tráfico necesita de un bus: dónde está, de qué sistema es y su velocidad medida. */
interface Marchante { lat: number; lon: number; kmh?: number | null; system: string }
/** Un bus quieto entre dos reportes casi siempre está parqueado (patio, terminal o parada larga), no en un trancón. */
const enMarcha = (b: Marchante) => b.kmh != null && b.kmh >= 1.5 && MIXTO.has(b.system);
const nivel = (kmh: number): TrafficLevel => (kmh >= 15 ? "fluido" : kmh >= 8 ? "moderado" : "lento");
const mediana = (v: number[]) => { const s = [...v].sort((a, b) => a - b); return s.length ? s[s.length >> 1] : null; };

/** Lo calculado de un bus por reporte (cada foto trae objetos nuevos): sin el camino, que se arma solo si se pide. */
const vivos = new WeakMap<Vehiculo, { rd: Red; conModelo: boolean; base: LiveBus | null; camino?: [number, number][] | null }>();

/** [conCamino]: con false el bus va sin `camino` (lo más pesado de la respuesta). */
function vivoDe(rd: Red, v: Vehiculo, mc: Mc = null, conCamino = true): LiveBus | null {
  let e = vivos.get(v);
  if (!e || e.rd !== rd || e.conModelo !== !!mc) {
    e = { rd, conModelo: !!mc, base: vivoBase(rd, v, mc) };
    vivos.set(v, e);
  }
  if (!e.base) return null;
  if (!conCamino) return e.base;
  if (e.camino === undefined) {
    const u = ubicar(rd, v);
    const via = u ? viaDe(v, u) : null;
    e.camino = u && via ? caminoDesde(u.patron, via) : null;
  }
  return { ...e.base, camino: e.camino };
}

function vivoBase(rd: Red, v: Vehiculo, mc: Mc): LiveBus | null {
  const ri = rd.rutaIdx.get(v.rutaId);
  if (ri === undefined) return null;
  const r = ref(rd, ri);
  const m = marchas.get(v.id);
  // En las primeras paradas el bus suele estar esperando turno en la terminal: su velocidad no dice nada del tráfico.
  // Y si no está sobre su recorrido, está en el patio.
  const u = ubicar(rd, v);
  const fresca = m && m.ts === v.ts && v.secuencia > 2 && u ? m : null;
  // El tramo que acaba de recorrer, siguiendo la calle (sirve para pintar el tráfico y animar el bus por la vía).
  let trail: [number, number][] | null = null;
  if (u && m && m.ts === v.ts) {
    const a = enVia(u.patron, m.desde[1], m.desde[0]), b = viaDe(v, u);
    if (a && b) trail = tramoEntre(u.patron, a, b)?.map(([x, y]) => [round5(x), round5(y)] as [number, number]) ?? null;
  }
  // Ritmo que el modelo espera en el tramo en que va: la app lo usa para mover el bus mientras llega el próximo reporte.
  // Sin el modelo cargado todavía (instancia recién arrancada), el del horario: así el bus nunca queda sin ritmo.
  const expectedKmh = u ? (mc ? ritmo(mc.m, mc.ctx, rd, u.patron, u.k) : null) ?? ritmoHorario(rd, u.patron, u.k) : null;
  return { ...aBus(rd, v, u), routeId: v.rutaId, code: r.code, system: r.system, kmh: fresca?.kmh ?? null, from: fresca?.desde ?? null, trail, expectedKmh, camino: null };
}

/**
 * Modo liviano para el tráfico: sin camino, rastro, ritmo esperado ni pegar el punto a la vía (para celdas de ~650 m el
 * GPS crudo basta). Solo se ubica en su recorrido el bus de tráfico mixto que trae una velocidad medida.
 */
function marchaDe(rd: Red, v: Vehiculo): Marchante | null {
  const ri = rd.rutaIdx.get(v.rutaId);
  if (ri === undefined) return null;
  const system = ref(rd, ri).system;
  const m = marchas.get(v.id);
  const kmh = m && m.ts === v.ts && v.secuencia > 2 && MIXTO.has(system) && ubicar(rd, v) ? m.kmh : null;
  return { lat: v.lat, lon: v.lon, kmh, system };
}

/** El paradero visible más cercano a un punto, para nombrar una zona. */
function cercano(rd: Red, lat: number, lon: number): string {
  let mejor = "", d = Infinity;
  rd.paradas.forEach((p, i) => {
    if (Math.abs(p[2] - lat) > 0.006 || Math.abs(p[3] - lon) > 0.006 || p[6]) return;
    const x = metros(lat, lon, p[2], p[3]);
    if (x < d && visible(rd, i)) { d = x; mejor = p[1]; }
  });
  return mejor;
}

/** Celdas de ~650 m con la mediana de velocidad de los buses en tráfico mixto (mínimo 3 buses), sin nombre (se pone aparte). */
function celdas(buses: Marchante[]): TrafficCell[] {
  const G = 0.006;
  const grupos = new Map<string, { lat: number[]; lon: number[]; kmh: number[] }>();
  for (const b of buses) {
    if (!enMarcha(b)) continue;
    const k = `${Math.round(b.lat / G)}|${Math.round(b.lon / G)}`;
    const g = grupos.get(k) ?? { lat: [], lon: [], kmh: [] };
    g.lat.push(b.lat); g.lon.push(b.lon); g.kmh.push(b.kmh!);
    grupos.set(k, g);
  }
  const out: TrafficCell[] = [];
  for (const g of grupos.values()) {
    if (g.kmh.length < 3) continue;
    const kmh = mediana(g.kmh)!;
    const c = { lat: g.lat.reduce((a, b) => a + b) / g.lat.length, lon: g.lon.reduce((a, b) => a + b) / g.lon.length };
    out.push({ lat: Math.round(c.lat * 1e5) / 1e5, lon: Math.round(c.lon * 1e5) / 1e5, kmh: Math.round(kmh), n: g.kmh.length, level: nivel(kmh), near: "" });
  }
  return out;
}

/** Las fichas de un código: «A215 · D215» → A215, D215; «HK635» → HK635, H635, K635 (igual que MisRutas.fichas en la app). */
function fichas(codigo: string): string[] {
  const out: string[] = [];
  for (const parte of codigo.toUpperCase().replace(/\s/g, "").split(/·|\//)) {
    if (!parte) continue;
    out.push(parte);
    const m = /^([A-Z])([A-Z])(\d{2,4}[A-Z]?)$/.exec(parte);
    if (m) out.push(m[1] + m[3], m[2] + m[3]);
  }
  return out;
}

/** Tope de buses por respuesta de /api/vehicles, y cuántos de ellos (los más cercanos) llevan `camino`. */
const MAX_BUSES = 200;
const CON_CAMINO = 80; // con camino el bus se mueve por la calle entre reportes; sin él solo se desliza

const sinTrafico = (): Vehicles["traffic"] => ({ kmh: null, n: 0, level: null, slow: [] });

/**
 * Todos los buses en vía en un radio, con su velocidad y cómo va el tráfico ahí. Solo los [CON_CAMINO] más cercanos
 * llevan `camino`. [soloTrafico]: sin buses (lista vacía), solo el tráfico de la zona, calculado en modo liviano.
 */
export async function vehicles(lat: number, lon: number, radio: number, rutas: string[] | null = null, soloTrafico = false): Promise<Vehicles> {
  const quiero = rutas ? new Set(rutas.flatMap(fichas)) : null;
  const [rd, pos] = await Promise.all([red(), posiciones().catch(() => null)]);
  if (!pos) return { feed: sinFeed(), buses: [], traffic: sinTrafico() };
  const mc = soloTrafico ? null : contexto();
  const x = indice(rd);
  const ahora = Date.now() / 1000;
  const cerca: [number, Vehiculo][] = [];
  for (const v of pos.vehiculos) {
    if (ahora - v.ts > VIEJO_S) continue;
    const d = metros(lat, lon, v.lat, v.lon);
    if (d > radio) continue;
    const ri = rd.rutaIdx.get(v.rutaId);
    if (ri === undefined) continue;
    if (quiero) {
      let sirve = false;
      for (const f of x.fichas[ri]) if (quiero.has(f)) { sirve = true; break; }
      if (!sirve) continue;
    }
    cerca.push([d, v]);
  }
  cerca.sort((a, b) => a[0] - b[0]);
  const elegidos = cerca.slice(0, MAX_BUSES);
  const buses = soloTrafico ? [] : elegidos.map(([, v], k) => vivoDe(rd, v, mc, k < CON_CAMINO)).filter((b): b is LiveBus => b != null);
  const marchantes: Marchante[] = soloTrafico ? elegidos.map(([, v]) => marchaDe(rd, v)).filter((b): b is Marchante => b != null) : buses;
  const mixtos = marchantes.filter(enMarcha).map((b) => b.kmh!);
  const kmh = mixtos.length >= 3 ? mediana(mixtos) : null;
  // Se nombran solo las 5 zonas lentas que se devuelven: buscar el paradero de cada celda es lo más caro.
  const slow = celdas(marchantes).filter((c) => c.level !== "fluido").sort((a, b) => a.kmh - b.kmh).slice(0, 5);
  for (const c of slow) c.near = cercano(rd, c.lat, c.lon);
  return { feed: feedDe(pos.ts), buses, traffic: { kmh: kmh == null ? null : Math.round(kmh), n: mixtos.length, level: kmh == null ? null : nivel(kmh), slow } };
}

/** El tráfico de toda la ciudad, calculado una vez por foto del feed (y red). */
let trafico: { pos: Posiciones; rd: Red; valor: Omit<Traffic, "feed"> } | null = null;

/** Cómo va el tráfico en toda Bogotá, por zonas. */
export async function traffic(): Promise<Traffic> {
  const [rd, pos] = await Promise.all([red(), posiciones().catch(() => null)]);
  if (!pos) return { feed: sinFeed(), cells: [], kmh: null, n: 0, tomtom: conTomTom() };
  if (!trafico || trafico.pos !== pos || trafico.rd !== rd) {
    const ahora = Date.now() / 1000;
    const buses = pos.vehiculos.filter((v) => ahora - v.ts <= VIEJO_S).map((v) => marchaDe(rd, v)).filter((b): b is Marchante => b != null);
    const cells = celdas(buses);
    // Solo se nombran las zonas lentas: buscar el paradero de cada celda es lo más caro.
    for (const c of cells) if (c.level === "lento") c.near = cercano(rd, c.lat, c.lon);
    const todas = buses.filter(enMarcha).map((b) => b.kmh!);
    const kmh = todas.length >= 10 ? mediana(todas) : null;
    trafico = { pos, rd, valor: { cells, kmh: kmh == null ? null : Math.round(kmh), n: todas.length, tomtom: conTomTom() } };
  }
  return { feed: feedDe(pos.ts), ...trafico.valor };
}

// ───────────────────────── Tiempos del viaje en vivo ─────────────────────────

export interface Eta { basis: "model" | "schedule"; asOf: string; seconds: (number | null)[] }

/**
 * /api/eta: cuántos segundos faltan desde ahora para llegar a cada parada de un tramo en bus, contando desde donde vas
 * ([lat],[lon]: el GPS del teléfono, que va en el bus). Las paradas del planeador no traen los ids del GTFS, así que se
 * emparejan por cercanía (en orden) con las del recorrido de esa ruta que mejor coincida. Con el modelo de tiempos si
 * está cargado; si no, con el horario. null para las paradas que ya pasaste o que no se pudieron emparejar.
 */
export async function eta(code: string, lat: number, lon: number, paradas: ([number, number] | null)[]): Promise<Eta | null> {
  const rd = await red();
  const x = indice(rd);
  const quiero = new Set(fichas(code));
  const P = rd.paradas;
  let mejor: { p: Patron; js: (number | null)[]; n: number; d: number } | null = null;
  for (let ri = 0; ri < rd.rutas.length; ri++) {
    let sirve = false;
    for (const f of x.fichas[ri]) if (quiero.has(f)) { sirve = true; break; }
    if (!sirve) continue;
    for (const p of rd.porRuta.get(ri) ?? []) {
      // Cada parada pedida, con la más cercana del recorrido (a menos de 200 m) que venga después de la anterior.
      const js: (number | null)[] = [];
      let desde = 0, n = 0, dTotal = 0;
      for (const par of paradas) {
        if (!par) { js.push(null); continue; }
        const [la, lo] = par;
        let jm = -1, dm = 200;
        for (let j = desde; j < p.s.length; j++) {
          const q = P[p.s[j]];
          const d = metros(la, lo, q[2], q[3]);
          if (d < dm) { dm = d; jm = j; }
          // La primera pasada que coincide (no una segunda vuelta por la misma vía): al alejarse de nuevo, se corta.
          else if (jm >= 0 && d > dm + 300) break;
        }
        if (jm >= 0) { js.push(jm); desde = jm + 1; n++; dTotal += dm; } else js.push(null);
      }
      if (n >= 2 && (!mejor || n > mejor.n || (n === mejor.n && dTotal < mejor.d))) mejor = { p, js, n, d: dTotal };
    }
  }
  // Sin datos personales en el registro: solo la ruta y el motivo (para saber por qué una app no recibe tiempos).
  if (!mejor) { console.warn("[eta] sin recorrido que coincida", code, paradas.length); return null; }
  const { p, js } = mejor;
  const validos = js.filter((j): j is number => j !== null);
  // El teléfono manda su posición redondeada a 3 decimales (hasta ~80 m): se busca hasta 250 m de la vía.
  const u = ubicarPunto(rd, p, lat, lon, Math.max(0, validos[0] - 1), validos[validos.length - 1] + 1, 250);
  if (!u) { console.warn("[eta] posición fuera del recorrido", code); return null; }
  const mc = contexto();
  const t = mc ? tiempos(mc.m, mc.ctx, rd, p, mc.ctx.hora - p.t[u.k] / 3600) : p.t;
  const ub: Ubicado = { patron: p, k: u.k, f: u.f };
  const ahora = Date.now() / 1000;
  return {
    basis: mc ? "model" : "schedule",
    asOf: iso(ahora),
    seconds: js.map((j) => (j === null || j <= u.k ? null : Math.max(0, Math.round(faltan(ub, j, t))))),
  };
}
