"""
Une los archivos de historial de cada día (ya cerrado) en uno solo, para que la versión "historial" no llegue
al máximo de 1.000 archivos de GitHub.

Seguridad: no borra nada hasta haber subido el archivo unido, haberlo vuelto a bajar y comprobado que contiene
todas las filas de los originales (solo se quitan filas idénticas repetidas). Si algo falla, ese día queda como estaba.

Uso: python3 unir.py [--seco] [--mantenimiento]
  --seco           no sube ni borra: solo cuenta y muestra lo que haría.
  --mantenimiento  no hace nada si la versión ya está llena (eso se resuelve con el flujo "Unir historial").
  --bajar CARPETA  baja los últimos 45 días (para entrenar) y borra lo de hace más de 75.
"""
import gzip, json, os, re, subprocess, sys, tempfile, time, urllib.request

REPO = os.environ.get("GITHUB_REPOSITORY", "Saerling/Rutas")
VERSION, TEMPORAL, TOPE = "historial", "historial-union", 1000
CABECERA = b"t,viaje,ruta,bus,seq,parada"
NOMBRE = re.compile(r"^pasos-(\d{8})-(\d{4}|dia\d+)\.csv\.gz$")


def esperar_cupo(necesarias=0):
    """GITHUB_TOKEN da 1.000 peticiones por hora para todo el repositorio: se deja margen para el recolector."""
    r = subprocess.run(["gh", "api", "rate_limit", "--jq", ".resources.core | [.remaining, .reset] | @tsv"], capture_output=True, text=True)
    if r.returncode != 0:
        return
    quedan, reinicio = map(int, r.stdout.split())
    if quedan < necesarias + 150:
        espera = max(0, reinicio - time.time()) + 10
        print(f"Cupo de la API casi agotado: espero {int(espera / 60)} min", flush=True)
        time.sleep(espera)


def gh(*args, binario=False, intentos=3):
    for i in range(intentos):
        r = subprocess.run(["gh", *args], capture_output=True)
        if r.returncode == 0:
            return r.stdout if binario else r.stdout.decode()
        if i < intentos - 1:
            if b"rate limit" in r.stderr.lower():
                esperar_cupo(200)
            time.sleep(10)
    raise RuntimeError(f"gh {' '.join(args)}: {r.stderr.decode().strip()}")


def archivos(etiqueta):
    """(id de la versión, {nombre: datos}) o (None, {}) si no existe."""
    r = subprocess.run(["gh", "api", f"repos/{REPO}/releases/tags/{etiqueta}", "--jq", ".id"], capture_output=True, text=True)
    if r.returncode != 0:
        if "404" in r.stderr:
            return None, {}
        raise RuntimeError(r.stderr.strip())
    vid, out, pagina = r.stdout.strip(), {}, 1
    while True:
        lote = json.loads(gh("api", f"repos/{REPO}/releases/{vid}/assets?per_page=100&page={pagina}"))
        out.update({a["name"]: a for a in lote})
        if len(lote) < 100:
            return vid, out
        pagina += 1


def bajar(a, intentos=3):
    try:  # la descarga pública no gasta cupo de la API
        with urllib.request.urlopen(a["browser_download_url"], timeout=120) as r:
            datos = r.read()
    except Exception:
        datos = gh("api", "-H", "Accept: application/octet-stream", f"repos/{REPO}/releases/assets/{a['id']}", binario=True, intentos=intentos)
    if len(datos) != a["size"]:
        raise RuntimeError(f"{a['name']}: bajada incompleta")
    return datos


def filas(datos, nombre):
    lineas = gzip.decompress(datos).splitlines()  # un gzip cortado o dañado lanza error
    if not lineas or lineas[0] != CABECERA:
        raise RuntimeError(f"{nombre}: cabecera inesperada")
    return lineas[1:]


def subir(etiqueta, ruta):
    """Sube sin --clobber y comprueba bajándolo otra vez."""
    gh("release", "upload", etiqueta, ruta, "-R", REPO, intentos=1)
    comprobar(etiqueta, ruta)


def filas_de(ruta):
    with open(ruta, "rb") as f:
        return set(filas(f.read(), ruta))


def comprobar(etiqueta, ruta):
    """Lo que está en GitHub tiene exactamente las mismas filas que el archivo local."""
    nombre = os.path.basename(ruta)
    remoto = archivos(etiqueta)[1].get(nombre)
    if not remoto or remoto["state"] != "uploaded" or set(filas(bajar(remoto), nombre)) != filas_de(ruta):
        raise RuntimeError(f"{nombre}: lo subido a {etiqueta} no coincide")


def borrar(a):
    gh("api", "-X", "DELETE", f"repos/{REPO}/releases/assets/{a['id']}")


def anotar(texto):
    print(texto, flush=True)
    resumen = os.environ.get("GITHUB_STEP_SUMMARY")
    if resumen:
        with open(resumen, "a") as f:
            f.write(texto + "\n")


def nombre_libre(dia, *listas):
    n = 1
    while any(f"pasos-{dia}-dia{n}.csv.gz" in lista for lista in listas):
        n += 1
    return f"pasos-{dia}-dia{n}.csv.gz"


def recuperar(carpeta):
    """Si una corrida anterior se cortó, lo unido sigue en la versión temporal: se devuelve a "historial"."""
    vid, temporales = archivos(TEMPORAL)
    for nombre, a in temporales.items():
        try:
            if a["state"] != "uploaded":
                borrar(a)  # subida a medias: no se llegó a borrar ningún original
                continue
            _, actuales = archivos(VERSION)
            if nombre in actuales and actuales[nombre]["state"] != "uploaded":
                borrar(actuales.pop(nombre))
            ruta = os.path.join(carpeta, nombre)
            with open(ruta, "wb") as f:
                f.write(bajar(a))
            if nombre not in actuales or set(filas(bajar(actuales[nombre]), nombre)) != filas_de(ruta):
                if len(actuales) >= TOPE:
                    anotar(f"{nombre}: queda en {TEMPORAL} hasta que haya sitio")
                    continue
                if nombre in actuales:  # mismo nombre con otras filas: se guardan los dos
                    nuevo = os.path.join(carpeta, nombre_libre(NOMBRE.match(nombre).group(1), actuales, temporales))
                    os.rename(ruta, nuevo)
                    ruta = nuevo
                subir(VERSION, ruta)
            borrar(a)
            anotar(f"Recuperado {nombre} de {TEMPORAL}")
        except Exception as e:
            anotar(f"{nombre}: sigue en {TEMPORAL}: {e}")


def unir_dia(dia, partes, carpeta, seco):
    if not seco:
        esperar_cupo(len(partes) + 20)
    # lo ya unido va primero; después, por hora: así se conserva el orden en que lo lee el entrenamiento
    partes.sort(key=lambda a: (0 if "-dia" in a["name"] else 1, a["name"]))
    unicas, total = {}, 0
    for a in partes:
        lineas = filas(bajar(a), a["name"])
        total += len(lineas)
        unicas.update(dict.fromkeys(lineas))
    _, actuales = archivos(VERSION)
    ruta = os.path.join(carpeta, nombre_libre(dia, actuales, {} if seco else archivos(TEMPORAL)[1]))
    with open(ruta, "wb") as f:
        f.write(gzip.compress(b"\n".join([CABECERA, *unicas]) + b"\n", mtime=0))
    with open(ruta, "rb") as f:
        unido = filas(f.read(), ruta)
    if len(unido) != len(unicas) or set(unido) != set(unicas):
        raise RuntimeError(f"{dia}: el archivo unido no coincide con los originales")
    anotar(f"| {dia} | {len(partes)} | {total} | {len(unicas)} | {os.path.getsize(ruta)} |")
    if seco:
        return
    lleno = len(actuales) >= TOPE
    if lleno:
        # no cabe otro archivo: la copia comprobada espera en una versión temporal mientras se libera sitio
        if archivos(TEMPORAL)[0] is None:
            gh("release", "create", TEMPORAL, "-R", REPO, "--prerelease", "--latest=false", "--title", "Temporal: unión de historial",
               "--notes", "Copia de paso mientras se unen los archivos del historial. Se vacía sola.")
        subir(TEMPORAL, ruta)
    else:
        subir(VERSION, ruta)
    for a in partes:
        borrar(a)
    if lleno:
        subir(VERSION, ruta)
        borrar(archivos(TEMPORAL)[1][os.path.basename(ruta)])


def hace(dias):
    return time.strftime("%Y%m%d", time.gmtime(time.time() - dias * 86400))


def descargar(carpeta):
    os.makedirs(carpeta, exist_ok=True)
    for vuelta in (1, 2):  # si "unir" cambia un archivo en medio, se vuelve a listar una vez
        faltan = []
        for nombre, a in sorted(archivos(VERSION)[1].items()):
            m = NOMBRE.match(nombre)
            if not m or a["state"] != "uploaded":
                continue
            try:
                if m.group(1) < hace(75):
                    borrar(a)  # ya no se usa
                elif m.group(1) >= hace(45) and not os.path.exists(os.path.join(carpeta, nombre)):
                    datos = bajar(a, intentos=1)  # si "unir" lo acaba de borrar, insistir solo gasta tiempo y cupo
                    with open(os.path.join(carpeta, nombre), "wb") as f:
                        f.write(datos)
            except Exception as e:
                faltan.append(f"{nombre}: {e}")
        if not faltan:
            return
    print(f"Se entrena sin {len(faltan)} archivos, p. ej. {faltan[0]}", file=sys.stderr)


def main(seco=False, mantenimiento=False):
    _, actuales = archivos(VERSION)
    if mantenimiento and len(actuales) >= TOPE - 10:
        sys.exit(f'::error::La versión tiene {len(actuales)} archivos: falta lanzar el flujo "Unir historial".')
    with tempfile.TemporaryDirectory() as carpeta:
        if not seco:
            recuperar(carpeta)
            _, actuales = archivos(VERSION)
        dias = {}
        hoy = time.strftime("%Y%m%d", time.gmtime())
        for nombre, a in actuales.items():
            m = NOMBRE.match(nombre)
            if m and m.group(1) < hoy and a["state"] == "uploaded":
                dias.setdefault(m.group(1), []).append(a)
        anotar(f"{len(actuales)} archivos en la versión.\n\n| día | archivos | filas | filas sin repetir | bytes |\n|---|---|---|---|---|")
        fallos = []
        for dia in sorted(dias, key=lambda d: len(dias[d])):
            if len(dias[dia]) < 2:
                continue
            try:
                with tempfile.TemporaryDirectory() as sub:
                    unir_dia(dia, dias[dia], sub, seco)
            except Exception as e:
                fallos.append(dia)
                anotar(f"{dia}: no se tocó o quedó a medias con copia en {TEMPORAL}: {e}")
        anotar(f"\nQuedan {len(archivos(VERSION)[1])} archivos.")
        if fallos:
            sys.exit(f"Días con fallo: {', '.join(fallos)}")


if __name__ == "__main__":
    if "--bajar" in sys.argv:
        descargar(sys.argv[sys.argv.index("--bajar") + 1])
    else:
        main("--seco" in sys.argv, "--mantenimiento" in sys.argv)
