"""Mide una versión de Rutas en el emulador: python3 scripts/medir.py app.apk carpeta-de-salida

Arranque en frío, memoria, procesador, red, cuadros dibujados y GPS, con la app quieta en Cerca, en una ruta abierta y en
segundo plano. Lo usa .github/workflows/medir.yml para comparar dos versiones en el mismo emulador."""
import json, os, re, statistics, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "co.saerling.rutas"
apk, salida = sys.argv[1], sys.argv[2]
os.makedirs(salida, exist_ok=True)
SEG = 60


def adb(*a, binario=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=180)
    return r.stdout if binario else r.stdout.decode("utf8", "replace")


def sh(c):
    return adb("shell", c)


def pid():
    return sh(f"pidof {PKG}").strip().split(" ")[0]


def cpu_ms(p):
    try:
        s = sh(f"cat /proc/{p}/stat").rsplit(")", 1)[1].split()
        return (int(s[11]) + int(s[12])) * 10
    except Exception:
        return None


def red_bytes(uid):
    """Bytes bajados y subidos por el teléfono (sin servicios de Google, casi todo es la app; adb no pasa por aquí)."""
    total = 0
    for l in sh("cat /proc/net/dev").splitlines():
        m = re.match(r"\s*([\w.]+):\s*(.*)", l)
        if m and m[1] != "lo" and not re.match(r"(sit|ip6|ip_vti|gre|erspan|dummy|ifb|hwsim)", m[1]):
            n = m[2].split(); total += int(n[0]) + int(n[8])
    return total


def cuadros():
    m = re.search(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {PKG}"))
    return int(m[1]) if m else None


def memoria():
    t = sh(f"dumpsys meminfo {PKG}")
    def n(p):
        m = re.search(p + r":?\s+(\d+)", t)
        return round(int(m[1]) / 1024, 1) if m else None
    return {"total_mb": n("TOTAL PSS"), "java_mb": n("Java Heap"), "nativa_mb": n("Native Heap"), "graficos_mb": n("Graphics"), "codigo_mb": n("Code")}


def foto(n):
    with open(f"{salida}/{n}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binario=True))


def nodos():
    sh("uiautomator dump /sdcard/v.xml")
    try:
        return list(ET.fromstring(adb("exec-out", "cat", "/sdcard/v.xml")).iter("node"))
    except Exception:
        return []


def tocar(*textos, exacto=False, intentos=4):
    for _ in range(intentos):
        for n in nodos():
            t = (n.get("text") or "") + "|" + (n.get("content-desc") or "")
            for x in textos:
                if (x in t.split("|")) if exacto else (x.lower() in t.lower()):
                    a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
                    sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
                    return True
        time.sleep(2)
    return False


def tramo(nombre, uid, segundos=SEG):
    p = pid()
    sh(f"dumpsys gfxinfo {PKG} reset")
    r0, c0, t0 = red_bytes(uid), cpu_ms(p), time.time()
    time.sleep(segundos)
    c1, dt = cpu_ms(p), time.time() - t0
    f, r1 = cuadros(), red_bytes(uid)
    por_min = 60 / dt
    return {"cpu_pct": round((c1 - c0) / (dt * 10), 1) if c0 is not None and c1 is not None else None,
            "red_kb_min": round((r1 - r0) / 1024 * por_min, 1), "cuadros_min": round(f * por_min) if f is not None else None, "memoria": memoria()}


def fotos():
    """La página y el mapa de noche, de día y en Nord (el tema se cambia en las preferencias de la app)."""
    prefs = f"/data/data/{PKG}/shared_prefs/rutas.xml"
    for tema, corto in (("OSCURO_PURO", "noche"), ("CLARO", "dia"), ("NORD", "nord")):
        sh(f"am force-stop {PKG}"); time.sleep(1)
        sh(f"[ -f {prefs} ] || (mkdir -p /data/data/{PKG}/shared_prefs; echo '<map></map>' > {prefs})")
        sh(f"sed -i -e 's#<string name=\"modo_tema\">[^<]*</string>##' -e 's#<map */>#<map></map>#' -e 's#</map>#<string name=\"modo_tema\">{tema}</string></map>#' {prefs}; chown $(stat -c %u:%g /data/data/{PKG}) {prefs}; chmod 660 {prefs}")
        sh(f"am start -n {PKG}/.MainActivity"); time.sleep(14)
        tocar("Bajar a la página", intentos=2); time.sleep(6); foto(f"9-{corto}-cerca")
        if tocar("Ver en el mapa", intentos=1):
            time.sleep(8); foto(f"9-{corto}-mapa"); sh("input keyevent 4"); time.sleep(2)


m = {"apk_mb": round(os.path.getsize(apk) / 1e6, 2)}
adb("root"); time.sleep(3); adb("wait-for-device")
adb("uninstall", PKG)
print(adb("install", "-g", apk))
sh("settings put system screen_off_timeout 1800000; settings put secure location_mode 3; cmd location set-location-enabled true; input keyevent 82")
for perm in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION"):
    sh(f"pm grant {PKG} android.permission.{perm}")
adb("emu", "geo", "fix", "-74.0790", "4.6370")
uid = re.search(r"userId=(\d+)|uid[=:](\d+)", sh(f"dumpsys package {PKG}"))
uid = next(x for x in uid.groups() if x)

if os.environ.get("SOLO_FOTOS") == "si":
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(12)
    fotos(); sys.exit()

if os.environ.get("SOLO_FOTOS") == "buscar":
    # Solo Buscar con el teclado abierto y el cursor titilando, dos minutos.
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(25)
    tocar("Bajar a la página", intentos=2); time.sleep(3)
    tocar("Buscar", exacto=True); time.sleep(3); tocar("K635, B10"); time.sleep(8); foto("3-buscar")
    m["buscar"] = tramo("buscar", uid); m["buscar2"] = tramo("buscar2", uid)
    with open(f"{salida}/medidas.json", "w") as f:
        json.dump(m, f, ensure_ascii=False, indent=1)
    sys.exit()

# Arranque en frío: mediana de 7, después de una primera vez que no cuenta.
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(12)
# La apertura en video, en frío: el ícono en la pantalla de inicio del sistema y cómo se enciende la app.
sh(f"am force-stop {PKG}; input keyevent 3"); time.sleep(3)
grab = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 8 --size 540x1200 /sdcard/a.mp4"])
time.sleep(1.5); sh(f"am start -n {PKG}/.MainActivity"); grab.wait(); adb("pull", "/sdcard/a.mp4", f"{salida}/apertura.mp4")
tiempos = []
for _ in range(7):
    sh(f"am force-stop {PKG}"); time.sleep(3)
    x = re.search(r"TotalTime: (\d+)", sh(f"am start -W -S -n {PKG}/.MainActivity"))
    if x:
        tiempos.append(int(x[1]))
    time.sleep(6)
m["arranque_ms"] = {"mediana": statistics.median(tiempos) if tiempos else None, "todos": tiempos}

# Quieta en Cerca.
for k in range(3):
    adb("emu", "geo", "fix", "-74.0790", "4.6370"); time.sleep(6)
time.sleep(15)
# Desde la 0.2.90 la app abre en su portada: se mide y se baja a la página, que es lo que se compara.
foto("0-portada")
m["portada"] = tramo("portada", uid)
if not tocar("Bajar a la página", intentos=2):
    m["portada"] = None
time.sleep(8); foto("1-cerca")
m["cerca"] = tramo("cerca", uid)
foto("2-cerca-60s")
with open(f"{salida}/gps.txt", "w") as f:
    f.write("\n".join(l for l in sh("dumpsys location").splitlines() if PKG in l or "Request[" in l))

# El mapa de la tarjeta crece y vuelve (solo en las versiones que lo tienen): queda en video para revisarlo.
grab = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 25 --size 540x1200 /sdcard/v.mp4"])
time.sleep(2); m["abrio_mapa"] = tocar("Ver en el mapa", intentos=1); time.sleep(9); foto("7-mapa")
if m["abrio_mapa"]:
    sh("input keyevent 4")
time.sleep(3); foto("8-mapa-cerrado"); grab.wait(); adb("pull", "/sdcard/v.mp4", f"{salida}/mapa.mp4")

# La página de una ruta.
m["abrio_buscar"] = tocar("Buscar", exacto=True)
time.sleep(3)
tocar("K635, B10", "Paradero, ruta", "paradero o ruta", "Busca", intentos=2); time.sleep(1)
m["buscar"] = tramo("buscar", uid)
sh("input text B10"); time.sleep(6); foto("3-buscar")
m["abrio_ruta"] = tocar("Portal Norte", "Troncal")
time.sleep(15); foto("4-ruta")
m["ruta"] = tramo("ruta", uid)
foto("5-ruta-60s")

# Tres idas y vueltas entre pestañas: memoria al final.
for _ in range(4):
    sh("input keyevent 4"); time.sleep(1.5)
    if not pid():
        break
sh(f"am start -n {PKG}/.MainActivity"); time.sleep(4)
for t in ["Ir", "Guardados", "Ajustes", "Cerca"] * 2:
    tocar(t, exacto=True, intentos=1); time.sleep(3)
    if len(os.listdir(salida)) < 16:
        foto("6-" + t.lower())
m["tras_pasear"] = memoria()

# En segundo plano.
sh("input keyevent 3"); time.sleep(8)
m["fondo"] = tramo("fondo", uid)
sh("logcat -d -b crash > /sdcard/c.txt")
with open(f"{salida}/fallos.txt", "w") as f:
    f.write(adb("exec-out", "cat", "/sdcard/c.txt"))
with open(f"{salida}/medidas.json", "w") as f:
    json.dump(m, f, ensure_ascii=False, indent=1)
# Al final y solo de la versión nueva: si el emulador se cae aquí, las medidas ya están guardadas.
if os.path.basename(salida.rstrip("/")) == "despues":
    fotos()
