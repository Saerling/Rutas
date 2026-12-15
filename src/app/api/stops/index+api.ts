import { bad, respond, validId } from "@/server/respond";
import { MAX_PARADEROS, stopsArrivals, stopsDetail } from "@/server/transit";
import type { StopsArrivals, StopsBatch } from "@/transit/types";

/**
 * /api/stops?ids=a,b,c&lite=1 → { feed, stops: [{ id, arrivals }] }: solo las llegadas de cada paradero.
 * /api/stops?ids=a,b,c → { feed, stops: StopDetail[] }: el detalle completo de cada uno, como /api/stops/{id}.
 * Máximo 20 ids; los que no existen se omiten.
 */
export function GET(request: Request) {
  const q = new URL(request.url).searchParams;
  const ids = (q.get("ids") ?? "").split(",").map((s) => s.trim()).filter(Boolean);
  if (!ids.length || ids.length > MAX_PARADEROS || !ids.every(validId)) return bad(`ids must be 1 to ${MAX_PARADEROS} stop ids separated by commas.`);
  return respond<StopsArrivals | StopsBatch>(() => (q.get("lite") === "1" ? stopsArrivals(ids) : stopsDetail(ids)), 3, 3);
}
