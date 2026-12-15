import { estadoModelo } from "@/server/modelo";
import { respond } from "@/server/respond";

/** Cómo va el modelo de tiempos: si el servidor lo está usando, cuánto mejora al horario y cuánto historial hay. */
export function GET() {
  return respond(estadoModelo, 60, 300);
}
