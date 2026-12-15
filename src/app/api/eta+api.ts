import { bad, respond } from "@/server/respond";
import { eta } from "@/server/transit";

const inBogota = (lat: number, lon: number) => lat > 3.5 && lat < 5.5 && lon > -75 && lon < -73;

/**
 * /api/eta?route=G22&lat=&lon=&stops=lat,lon;lat,lon;...
 * Segundos que faltan desde ahora para llegar a cada parada de [stops] (en orden), yendo en ese bus desde (lat, lon).
 * Respuesta: { basis: "model"|"schedule", asOf, seconds: [n|null, ...] } alineado con stops. Sin caché: es personal.
 */
export function GET(request: Request) {
  const params = new URL(request.url).searchParams;
  const route = (params.get("route") ?? "").trim().slice(0, 20);
  const lat = Number(params.get("lat"));
  const lon = Number(params.get("lon"));
  // Una posición por parada pedida (las inválidas quedan en null), para que la respuesta siga alineada con lo pedido.
  const stops = (params.get("stops") ?? "").split(";").slice(0, 150).map((s) => {
    const [a, b] = s.split(",").map(Number);
    return Number.isFinite(a) && Number.isFinite(b) && inBogota(a, b) ? ([a, b] as [number, number]) : null;
  });
  if (!route) return bad("route is required.");
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || !inBogota(lat, lon)) return bad("lat and lon must be a point in Bogotá.");
  if (stops.filter(Boolean).length < 2) return bad("stops needs at least two points.");
  return respond(() => eta(route, lat, lon, stops), 0, 0, true);
}
