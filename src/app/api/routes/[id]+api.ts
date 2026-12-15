import { bad, respond, validId } from "@/server/respond";
import { routeDetail } from "@/server/transit";

/**
 * /api/routes/{id}: la ruta completa. ?live=1: solo feed, route (identificación), buses y alerts, para refrescar una ruta
 * ya abierta. ?patterns=1: añade `patterns` (todos sus recorridos; lo usa la web).
 */
export function GET(request: Request, { id }: Record<string, string>) {
  if (!validId(id)) return bad("Invalid route id.");
  const q = new URL(request.url).searchParams;
  return respond(() => routeDetail(id, { live: q.get("live") === "1", patterns: q.get("patterns") === "1" }), 3, 3);
}
