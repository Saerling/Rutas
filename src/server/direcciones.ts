import type { Place } from "@/transit/plan";

/**
 * Direcciones de Bogotá («Calle 74B #112-15», «cra 7 # 45-10 sur», «AK 68 No. 24-30», «Dg 40 sur 72d 15»…) ubicadas
 * con las placas domiciliarias oficiales de Catastro Bogotá (IDECA, capa «Placa Domiciliaria», datos abiertos):
 * cada placa trae su vía (PDONVIAL, p. ej. «CL 74B») y su texto (PDOTEXTO, p. ej. «112 15»). Si la placa exacta no
 * existe se toma la más cercana de esa cuadra.
 */
const PLACAS = "https://serviciosgis.catastrobogota.gov.co/arcgis/rest/services/Mapa_Referencia/Mapa_Referencia/MapServer/34/query";

// Tipo de vía como lo escribe la gente → códigos de Catastro (la avenida calle/carrera también puede estar como CL/KR).
const TIPOS: [RegExp, string[], string][] = [
  [/^(avenida|av\.?|avda\.?)\s*(calle|cll?\.?|cl)\b|^ac\b/, ["AC", "CL"], "Avenida Calle"],
  [/^(avenida|av\.?|avda\.?)\s*(carrera|cra\.?|kra\.?|kr|cr)\b|^ak\b/, ["AK", "KR"], "Avenida Carrera"],
  [/^(calle|cll?\.?|cl)\b/, ["CL", "AC"], "Calle"],
  [/^(carrera|cra\.?|kra\.?|kr|cr|carr\.?)\b/, ["KR", "AK"], "Carrera"],
  [/^(diagonal|dg\.?|diag\.?)\b/, ["DG"], "Diagonal"],
  [/^(transversal|tv\.?|tr\.?|trans\.?|transv\.?)\b/, ["TV"], "Transversal"],
];

// Número de vía o de cruce: 74, 74B, 74 B, 74 bis, 74 bis A, 74B bis…
const NUM = String.raw`(\d{1,3}(?!\d)\s*(?:[a-h](?![a-z]))?\s*(?:bis)?\s*(?:[a-h](?![a-z]))?)`;

export interface Direccion { conPlaca: boolean; tipos: string[]; nombre: string; via: string; cruce: string; placa: number; sur: boolean; este: boolean }

const limpio = (s: string) => s.toUpperCase().replace(/\s+/g, "");

/** Entiende una dirección de Bogotá; null si el texto no parece una. */
export function leerDireccion(texto: string): Direccion | null {
  let t = texto.toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[,]/g, " ").replace(/\s+/g, " ").trim();
  const tipo = TIPOS.find(([re]) => re.test(t));
  if (!tipo) return null;
  t = t.replace(tipo[0], "").replace(/^[.\s]+/, "");
  const sur = /\bsur\b/.test(t);
  const este = /\beste\b/.test(t);
  t = t.replace(/\b(sur|este|bogota|d\.?c\.?)\b/g, " ").replace(/\s+/g, " ").trim();
  const m = t.match(new RegExp(String.raw`^${NUM}\s*(?:#|no\.?|n°|nº|num\.?|numero|n\.)?\s*${NUM}(?:\s*-?\s*(\d{1,3}))?\b`));
  if (!m) return null;
  const via = limpio(m[1]), cruce = limpio(m[2]), placa = m[3] ? Number(m[3]) : 0;
  const bonito = (s: string) => s.replace(/BIS/, " Bis ").replace(/\s+/g, " ").trim();
  const nombre = `${tipo[2]} ${bonito(via)}${sur && tipo[2].includes("Calle") ? " Sur" : ""}${este && tipo[2].includes("Carrera") ? " Este" : ""} # ${bonito(cruce)}${m[3] ? `-${placa}` : ""}`
    + (sur && !tipo[2].includes("Calle") ? " Sur" : "") + (este && !tipo[2].includes("Carrera") ? " Este" : "");
  return { conPlaca: !!m[3], tipos: tipo[1], nombre, via, cruce, placa, sur, este };
}

/** Patrones LIKE para «74», «74B», «74BISA»…: número exacto (no 740) y luego sus letras con o sin espacios. */
function patrones(antes: string, v: string): string[] {
  const [, num, resto] = v.match(/^(\d+)(.*)$/)!;
  if (!resto) return [`${antes}${num}`, `${antes}${num} %`];
  const letras = resto.split(/(BIS)/).filter(Boolean).join("%");
  return [`${antes}${num}${letras}%`, `${antes}${num} ${letras}%`];
}

interface Placa { attributes: { PDONVIAL: string; PDOTEXTO: string }; geometry?: { x: number; y: number } }

/** Busca la placa en Catastro. Devuelve el punto de la placa exacta o de la más cercana en esa cuadra. */
export async function ubicarDireccion(d: Direccion): Promise<Place | null> {
  // via y cruce solo traen dígitos, A-H y BIS (ver NUM), así que no pueden colar comillas en el where.
  const vias = d.tipos.flatMap((t) => patrones(`${t} `, d.via).map((p) => `PDONVIAL LIKE '${p}'`)).join(" OR ");
  const cruces = patrones("", d.cruce).map((p) => `PDOTEXTO LIKE '${p}'`).join(" OR ");
  const params = new URLSearchParams({
    where: `(${vias}) AND (${cruces})`,
    outFields: "PDONVIAL,PDOTEXTO", returnGeometry: "true", outSR: "4326", resultRecordCount: "1000", f: "json",
  });
  // Si Catastro falla se lanza (y no se cachea); null es solo «esa dirección no existe».
  const res = await fetch(`${PLACAS}?${params}`, { signal: AbortSignal.timeout(5000) });
  if (!res.ok) throw new Error(`Catastro ${res.status}`);
  const data = (await res.json()) as { features?: Placa[]; error?: unknown };
  if (!data || data.error || !Array.isArray(data.features)) throw new Error("Catastro: respuesta inesperada");
  const quiero = limpio(d.via);
  const candidatos = (data?.features ?? []).flatMap((f) => {
    if (!f.geometry) return [];
    // «CL 74B», «CL 74BBIS S», «TV 4 BIS ESTE», «KR 12D E»: el sur/este puede venir en la vía o en el texto de la placa.
    const pv = f.attributes.PDONVIAL.trim().toUpperCase().match(/^(?:AC|AK|CL|KR|DG|TV)\s*(.*?)(?:\s+(S|SUR|E|ESTE))?$/);
    if (!pv || limpio(pv[1]) !== quiero) return [];
    // «112F 47», «45A 14 S», «86 BIS 70», «11F 05 E».
    const p = f.attributes.PDOTEXTO.trim().toUpperCase().match(/^(\d+\s*[A-Z]?(?:\s*BIS)?\s*[A-Z]?)\s+(\d+)\s*(.*)$/);
    if (!p || limpio(p[1]) !== d.cruce) return [];
    const surPlaca = pv[2]?.startsWith("S") || /\bS\b|SUR/.test(p[3]);
    const estePlaca = pv[2]?.startsWith("E") || /\bE\b|ESTE/.test(p[3]);
    if (surPlaca !== d.sur || estePlaca !== d.este) return [];
    return [{ dif: Math.abs(Number(p[2]) - d.placa), lat: f.geometry.y, lon: f.geometry.x }];
  });
  if (!candidatos.length) return null;
  const mejor = candidatos.reduce((a, b) => (b.dif < a.dif ? b : a));
  if (mejor.dif > 60) return null;
  return {
    id: `dir:${limpio(d.nombre)}`,
    name: d.nombre,
    area: !d.conPlaca ? "Esquina · Catastro Bogotá" : mejor.dif === 0 ? "Dirección exacta · Catastro Bogotá" : "Dirección aproximada · Catastro Bogotá",
    kind: "address",
    lat: mejor.lat,
    lon: mejor.lon,
  };
}
