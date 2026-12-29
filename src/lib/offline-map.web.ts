import type { useOfflineMap as usePhoneOfflineMap } from "./offline-map";

/** The browser has no map to download: MapLibre's offline packs only exist on the phone, and importing them broke Ajustes. */
export function useOfflineMap(): ReturnType<typeof usePhoneOfflineMap> {
  return { state: { status: "none" }, download: async () => undefined, remove: async () => undefined };
}
