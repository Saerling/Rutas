"""
Recolector de pasos por parada para el modelo de tiempos de Rutas.

Lee cada 20 s el GPS abierto de TransMilenio (positions.pb). Cada bus dice hacia qué parada va (stop_id y su número
en el viaje); cuando ese número sube, el bus acaba de pasar la parada anterior. La hora del paso se reparte
entre los dos reportes según la distancia a la parada. Escribe una fila por paso:

    t,viaje,ruta,bus,seq,parada

Uso: python3 recolectar.py CARPETA MINUTOS [--subir]
Cada hora cierra un archivo pasos-AAAAMMDD-HHMM.csv.gz (hora UTC de inicio) y, con --subir, lo sube a la versión
"historial" para que el entrenamiento de cada hora ya lo tenga.
"""
import csv, gzip, io, json, math, os, subprocess, sys, time, urllib.request
from google.transit import gtfs_realtime_pb2

RT = "https://gtfs.transmilenio.gov.co/positions.pb"
RED = "https://github.com/Saerling/Rutas/releases/download/red/red.json.gz"
CADA = 20


def bajar(url, intentos=3):
    for i in range(intentos):
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                return r.read()
        except Exception as e:  # la red de TransMilenio a veces corta: se reintenta y si no, se sigue
            if i == intentos - 1:
                print("sin datos:", e, file=sys.stderr)
                return None
            time.sleep(3)


def metros(a, b):
    return math.hypot((a[0] - b[0]) * 111_320, (a[1] - b[1]) * 111_320 * math.cos(math.radians(4.65)))


def abrir(carpeta):
    nombre = os.path.join(carpeta, time.strftime("pasos-%Y%m%d-%H%M.csv.gz", time.gmtime()))
    f = gzip.open(nombre, "wt", newline="")
    w = csv.writer(f)
    w.writerow(["t", "viaje", "ruta", "bus", "seq", "parada"])
    return nombre, f, w


pendientes = []  # archivos que aún no se han podido subir: se reintentan cada hora


def cerrar(nombre, f, subir):
    f.close()
    if subir:
        pendientes.append(nombre)
        for n in list(pendientes):
            r = subprocess.run(["gh", "release", "upload", "historial", n, "--clobber"], capture_output=True, text=True)
            print("subido" if r.returncode == 0 else f"no se pudo subir: {r.stderr.strip()}", n, file=sys.stderr)
            if r.returncode == 0:
                pendientes.remove(n)
        hora_bogota = (time.gmtime().tm_hour - 5) % 24
        repo = os.environ.get("GITHUB_REPOSITORY")
        if len(pendientes) == 0 and repo and 5 <= hora_bogota <= 23:
            # Entrena con lo recién subido. Los cron de GitHub a veces no se disparan; así va cada hora seguro.
            subprocess.run(["gh", "api", "-X", "POST", f"repos/{repo}/actions/workflows/modelo.yml/dispatches", "-f", "ref=main"], capture_output=True)


def main(carpeta, minutos, subir=False):
    os.makedirs(carpeta, exist_ok=True)
    red = json.loads(gzip.decompress(bajar(RED)))
    coords = {p[0]: (p[2], p[3]) for p in red["paradas"]}
    ultimo = {}  # bus -> (ts, viaje, seq, parada, lat, lon)
    fin = time.time() + minutos * 60
    filas = 0
    nombre, f, w = abrir(carpeta)
    hora = time.time()
    while time.time() < fin:
        inicio = time.time()
        if inicio - hora >= 3600:  # cada hora, un archivo nuevo (y el anterior se sube)
            cerrar(nombre, f, subir)
            nombre, f, w = abrir(carpeta)
            hora = inicio
        datos = bajar(RT)
        if datos:
            feed = gtfs_realtime_pb2.FeedMessage()
            try:
                feed.ParseFromString(datos)
            except Exception:
                feed = None
            for e in (feed.entity if feed else []):
                v = e.vehicle
                if not v.timestamp or not v.trip.trip_id or not v.current_stop_sequence or v.stop_id in ("", "0"):
                    continue
                if inicio - v.timestamp > 300:
                    continue  # reporte viejo: el bus no está en vía
                bus = v.vehicle.id
                ahora = (v.timestamp, v.trip.trip_id, v.current_stop_sequence, v.stop_id, v.position.latitude, v.position.longitude)
                antes = ultimo.get(bus)
                ultimo[bus] = ahora
                if not antes or antes[0] >= ahora[0] or antes[1] != ahora[1]:
                    continue
                if ahora[2] > antes[2] and ahora[3] != antes[3] and antes[3] in coords:
                    # Pasó la parada a la que iba: en qué momento entre los dos reportes, según la distancia.
                    p = coords[antes[3]]
                    d1, d2 = metros(antes[4:], p), metros(p, ahora[4:])
                    k = d1 / (d1 + d2) if d1 + d2 > 0 else 0.5
                    t = antes[0] + (ahora[0] - antes[0]) * k
                    w.writerow([int(t), ahora[1], v.trip.route_id, bus, antes[2], antes[3]])
                    filas += 1
        time.sleep(max(1, CADA - (time.time() - inicio)))
    cerrar(nombre, f, subir)
    print(f"{filas} pasos", file=sys.stderr)
    for _ in range(3 if pendientes else 0):  # último intento antes de que se apague la máquina
        time.sleep(30)
        for n in list(pendientes):
            if subprocess.run(["gh", "release", "upload", "historial", n, "--clobber"], capture_output=True).returncode == 0:
                pendientes.remove(n)
    if pendientes:  # que el turno salga en rojo en vez de perder datos sin avisar
        sys.exit(f"Quedaron sin subir: {', '.join(pendientes)}")


if __name__ == "__main__":
    main(sys.argv[1], float(sys.argv[2]), "--subir" in sys.argv)
