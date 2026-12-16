import { CromaError } from "./croma";

const ID = /^[A-Za-z0-9_.-]{1,40}$/;

/** Las respuestas de error no se guardan en ninguna caché (ni la del teléfono ni la CDN de Vercel). */
const SIN_CACHE = { "Cache-Control": "no-store" };

export function validId(value: string | undefined): value is string {
  return !!value && ID.test(value);
}

export function bad(message: string): Response {
  return Response.json({ error: { code: "bad_request", message } }, { status: 400, headers: SIN_CACHE });
}

export function notFound(): Response {
  return Response.json({ error: { code: "not_found", message: "Not found." } }, { status: 404, headers: SIN_CACHE });
}

/**
 * [maxAge]: segundos que el cliente puede reusar la respuesta. [cdnMaxAge]: segundos que la CDN de Vercel la sirve sin
 * llamar a la función (y 4 veces eso más, con el dato viejo, mientras la renueva); 0 = sin CDN. Solo las respuestas
 * correctas se guardan.
 */
export async function respond<T>(load: () => Promise<T | null>, maxAge: number, cdnMaxAge = 0, privado = false): Promise<Response> {
  try {
    const data = await load();
    if (data === null) return notFound();
    // [privado]: datos de una persona (su posición): ni el teléfono ni la CDN los guardan.
    const headers: Record<string, string> = privado ? { ...SIN_CACHE } : { "Cache-Control": `public, max-age=${maxAge}, stale-while-revalidate=${maxAge * 4}` };
    // Datos en vivo (≤ 5 s): el dato viejo se sirve como mucho otros tantos segundos, no 4 veces (si no, la app, que
    // consulta cada 15-20 s, recibía siempre la respuesta de la consulta anterior y los buses envejecían).
    if (cdnMaxAge > 0) headers["Vercel-CDN-Cache-Control"] = `max-age=${cdnMaxAge}, stale-while-revalidate=${cdnMaxAge <= 5 ? cdnMaxAge : cdnMaxAge * 4}`;
    return Response.json(data, { headers });
  } catch (error) {
    const e = error instanceof CromaError ? error : new CromaError("internal", "Something went wrong.", 500);
    console.error("[api]", e.code, e.message);
    return Response.json({ error: { code: e.code, message: e.message } }, { status: e.status, headers: SIN_CACHE });
  }
}
