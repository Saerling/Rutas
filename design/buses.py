"""
Buses de Rutas (diseño de la versión 10): un solo generador para los dos dibujos que usa la app.

- 2D, vistos desde arriba (mapa plano): res/drawable-nodpi/bus_<sistema>.png, a 3x, con el frente hacia arriba.
- 3D, de lado (mapa inclinado a 50°): assets/buses3d/bus3d_<sistema>_tNN.png, a 2x, en 32 rumbos.

Mismo lenguaje en los dos: carrocería del color del sistema (paleta de Paradero), techo claro con su aire,
franja de ventanas oscura, parabrisas al frente, fuelle oscuro en los articulados y un contorno suave para que
el bus se lea sobre cualquier calle. TransMiCable es una cabina colgada de su brazo.

Uso:  python3 design/buses.py todo      -> escribe los PNG de la app
      python3 design/buses.py muestra   -> design/buses_preview.png (hoja para revisar)
Solo necesita numpy y Pillow.
"""
import math, os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

AQUI = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(AQUI, "..", "app-android", "app", "src", "main")
# color, largo (m), forma — colores de Paradero (src/theme/palettes.ts, systems); largos de buses_blender.py
SIS = {
    "troncal": ("#C8323C", 18.0, "art"),
    "dual": ("#D9733A", 12.0, "bus"),
    "zonal_urbano": ("#3D63C9", 12.0, "bus"),
    "alimentador": ("#4E9A55", 10.0, "bus"),
    "zonal_complementario": ("#C99A2E", 10.5, "bus"),
    "zonal_especial": ("#7C62B0", 9.0, "bus"),
    "transmicable": ("#2C8C84", 8.0, "cabina"),
    "other": ("#8A93A6", 10.0, "bus"),
}
W, H = 2.55, 3.05            # ancho y alto de un bus (m)
TURNS, PITCH = 32, math.radians(50)
TECHO = (238, 234, 228)      # techo claro, como el papel de Paradero
VIDRIO = (24, 30, 40)
OSCURO = (32, 33, 37)
LUZ = np.array([-0.35, 0.45, 0.82]); LUZ /= np.linalg.norm(LUZ)

def rgb(h): return np.array([int(h[i:i+2], 16) for i in (1, 3, 5)], float)
def tinte(p, a): return np.array(p, float) * (1 - a) + 255 * a   # el color del sistema, aclarado

def quad(pts, n, col, kind="solid"): return ([np.array(p, float) for p in pts], np.array(n, float), np.array(col, float), kind)

def extruir(perfil, y0, y1, col, techo=None, kind="solid"):
    """Un cuerpo de sección [perfil] (x, z, sentido antihorario visto desde el frente) de y0 a y1."""
    caras = []
    m = len(perfil)
    for i in range(m):
        (xa, za), (xb, zb) = perfil[i], perfil[(i + 1) % m]
        n = np.array([zb - za, 0, -(xb - xa)]); n /= (np.linalg.norm(n) or 1)
        c = techo if (techo is not None and n[2] > 0.95) else col
        caras.append(quad([(xa, y0, za), (xb, y0, zb), (xb, y1, zb), (xa, y1, za)], n, c, kind))
    caras.append(([np.array((x, y1, z), float) for x, z in perfil], np.array((0, 1, 0), float), np.array(col, float), kind))
    caras.append(([np.array((x, y0, z), float) for x, z in reversed(perfil)], np.array((0, -1, 0), float), np.array(col, float), kind))
    return caras

def perfil_bus(w, z0, h, ch):
    a = w / 2
    return [(-a, z0), (a, z0), (a, h - ch), (a - ch, h), (-a + ch, h), (-a, h - ch)]

def caja(c, s, col, kind="solid"):
    (cx, cy, cz), (sx, sy, sz) = c, s
    p = [(cx - sx/2, cz - sz/2), (cx + sx/2, cz - sz/2), (cx + sx/2, cz + sz/2), (cx - sx/2, cz + sz/2)]
    return extruir(p, cy - sy/2, cy + sy/2, col, kind=kind)

def placa_lado(lado, y0, y1, z0, z1, col, kind="glass"):
    x = lado * (W / 2 + 0.012)
    pts = [(x, y0, z0), (x, y1, z0), (x, y1, z1), (x, y0, z1)]
    return [quad(pts if lado > 0 else pts[::-1], (lado, 0, 0), col, kind)]

def placa_frente(y, x0, x1, z0, z1, col, kind="glass", sentido=1):
    pts = [(x0, y, z0), (x1, y, z0), (x1, y, z1), (x0, y, z1)]
    return [quad(pts if sentido < 0 else pts[::-1], (0, sentido, 0), col, kind)]

def seccion(y0, y1, pint, frente=False, atras=False):
    f = extruir(perfil_bus(W, 0.32, H, 0.38), y0, y1, pint, techo=tinte(pint, 0.22))
    ln = y1 - y0
    for k in range(2 if ln > 6 else 1):                                           # aire acondicionado en el techo
        cy = y0 + ln * ((k + 1) / (3 if ln > 6 else 2))
        f += extruir(perfil_bus(1.5, H - 0.01, H + 0.22, 0.12), cy - 0.9, cy + 0.9, np.array((205, 200, 193), float), techo=np.array((222, 218, 211), float))
    for s in (1, -1):
        f += placa_lado(s, y0 + 0.35, y1 - (0.9 if frente else 0.35), 1.45, 2.4, VIDRIO)   # franja de ventanas
        f += placa_lado(s, y0 + 0.2, y1 - 0.2, 0.32, 0.55, OSCURO, "solid")                # faldón
        for wy in ([y0 + 1.4, y1 - 1.6] if ln > 3.5 else [(y0 + y1) / 2]):
            f += caja((s * (W / 2 - 0.12), wy, 0.47), (0.3, 1.0, 0.94), OSCURO)          # llantas
    if frente:
        f += placa_frente(y1 + 0.012, -W/2 + 0.18, W/2 - 0.18, 1.15, 2.55, VIDRIO, sentido=1)
        for x in (-0.85, 0.85): f += placa_frente(y1 + 0.016, x - 0.22, x + 0.22, 0.65, 0.85, (255, 246, 214), "light", 1)
    if atras:
        f += placa_frente(y0 - 0.012, -W/2 + 0.3, W/2 - 0.3, 1.9, 2.5, VIDRIO, sentido=-1)
        for x in (-0.9, 0.9): f += placa_frente(y0 - 0.016, x - 0.18, x + 0.18, 0.7, 0.95, (230, 72, 77), "light", -1)
    return f

def modelo(sis):
    col, ln, forma = SIS[sis]; p = rgb(col)
    if forma == "art":
        g = 0.75; h = ln / 2
        f = seccion(-h, -g/2, p, atras=True) + seccion(g/2, h, p, frente=True)
        for k in range(5):                                                                    # fuelle
            yy = -g/2 + (k + 0.5) * g / 5
            f += extruir(perfil_bus(W - 0.2, 0.5, H - 0.12, 0.3), yy - g/10, yy + g/10, np.array((42, 43, 47) if k % 2 else (58, 59, 64), float))
        return f, ln, H
    if forma == "cabina":
        hc = 2.5; f = extruir(perfil_bus(2.3, 0.0, hc, 0.45), -ln/4, ln/4, p, techo=tinte(p, 0.22))
        for s in (1, -1): f += [quad(((s*(1.162), -ln/4 + 0.3, 0.9), (s*1.162, ln/4 - 0.3, 0.9), (s*1.162, ln/4 - 0.3, 1.95), (s*1.162, -ln/4 + 0.3, 1.95))[::(1 if s > 0 else -1)], (s, 0, 0), VIDRIO, "glass")]
        f += placa_frente(ln/4 + 0.012, -0.85, 0.85, 0.9, 1.95, VIDRIO, sentido=1) + placa_frente(-ln/4 - 0.012, -0.85, 0.85, 0.9, 1.95, VIDRIO, sentido=-1)
        f += caja((0, 0, hc + 0.5), (0.18, 0.18, 1.0), OSCURO) + caja((0, 0, hc + 1.05), (0.5, 1.4, 0.22), OSCURO)  # brazo y pinza
        return f, ln / 2, hc + 1.2
    return seccion(-ln/2, ln/2, p, frente=True, atras=True), ln, H

def halo(img, px, a=150):
    """Contorno oscuro suave alrededor del dibujo (como una sombra de contacto), para que se lea sobre el mapa claro."""
    al = img.split()[3].point(lambda v: 255 if v > 120 else 0)
    gr = al.filter(ImageFilter.MaxFilter(px * 2 + 1)).filter(ImageFilter.GaussianBlur(px * 0.5))
    base = Image.new("RGBA", img.size, (9, 9, 11, 0)); base.putalpha(gr.point(lambda v: v * a // 255))
    return Image.alpha_composite(base, img)

def render3d(sis, turn, lado, pxm=10):
    caras, ln, alto = modelo(sis)
    S = lado * 4; P = pxm * 4
    th = math.radians(turn * 360 / TURNS)
    c, s = math.cos(th), math.sin(th)
    R = np.array([[c, s, 0], [-s, c, 0], [0, 0, 1]])
    cp, sp = math.cos(PITCH), math.sin(PITCH)
    vista = np.array([0, -sp, cp])
    ox, oy = S / 2, S / 2                    # el punto del suelo bajo el centro del bus cae en el centro de la imagen
    def pr(p): return (ox + p[0] * P, oy - (p[1] * cp + p[2] * sp) * P)
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    som = Image.new("RGBA", (S, S), (0, 0, 0, 0)); ds = ImageDraw.Draw(som)
    hw, hl = W / 2 + 0.15, ln / 2 + 0.15
    zs = 0 if SIS[sis][2] != "cabina" else -1.4
    base = [R @ np.array(p) for p in ((-hw, -hl, zs), (hw, -hl, zs), (hw, hl, zs), (-hw, hl, zs))]
    ds.polygon([(x + 0.2 * P, y + 0.15 * P) for x, y in map(pr, base)], fill=(9, 9, 11, 70 if zs == 0 else 38))
    sombra = som.filter(ImageFilter.GaussianBlur(0.4 * P))
    d = ImageDraw.Draw(img)
    dib = []
    for vs, n, col, kind in caras:
        n2 = R @ n
        if n2 @ vista <= 1e-6: continue
        pw = [R @ p for p in vs]
        prof = np.mean([p @ vista for p in pw])
        if kind == "light": cc = col
        else:
            luz = 0.66 + 0.40 * max(0.0, float(n2 @ LUZ))
            cc = col * luz
            if kind == "glass": cc = cc + 34 * max(0.0, float(n2 @ np.array([0.3, 0.2, 0.9])))
        dib.append((prof, [pr(p) for p in pw], tuple(int(max(0, min(255, x))) for x in cc), kind in ("glass", "light")))
    # primero la carrocería y luego vidrios y luces encima: así el parabrisas no queda tapado por la tapa del frente
    for _, pts, cc, _g in sorted([x for x in dib if not x[3]], key=lambda t: t[0]): d.polygon(pts, fill=cc + (255,))
    for _, pts, cc, _g in sorted([x for x in dib if x[3]], key=lambda t: t[0]): d.polygon(pts, fill=cc + (255,))
    img = halo(img, int(1.2 * 4))
    img = Image.alpha_composite(sombra, img)
    return img.resize((lado, lado), Image.LANCZOS)

def render2d(sis, size, k=3):
    """Visto desde arriba, frente hacia arriba, dentro de [size] (ancho, alto) a 3x."""
    col, ln, forma = SIS[sis]; p = tuple(int(v) for v in rgb(col))
    Wd, Hd = size; S = 4
    img = Image.new("RGBA", (Wd * S, Hd * S), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    m = 4.5 * S                                     # sitio para el borde blanco
    x0, y0, x1, y1 = m, m, Wd * S - m, Hd * S - m
    w = x1 - x0
    r = w * 0.28
    d.rounded_rectangle((x0 - 1.2 * S, y0 - 1.2 * S, x1 + 1.2 * S, y1 + 1.2 * S), r + 1.2 * S, fill=(9, 9, 11, 70))      # contorno oscuro suave
    d.rounded_rectangle((x0, y0, x1, y1), r, fill=(255, 255, 255, 255))                           # borde blanco
    b = 1.6 * k * S
    d.rounded_rectangle((x0 + b, y0 + b, x1 - b, y1 - b), r - b, fill=p + (255,))
    # techo claro con su aire
    t = 0.18 * w
    d.rounded_rectangle((x0 + t, y0 + 0.16 * w + b, x1 - t, y1 - 0.12 * w - b), (w - 2 * t) * 0.3, fill=tuple(int(v) for v in tinte(p, 0.1)) + (255,))
    if forma == "cabina":
        d.rounded_rectangle((x0 + w * 0.4, (y0 + y1) / 2 - w * 0.22, x1 - w * 0.4, (y0 + y1) / 2 + w * 0.22), w * 0.05, fill=OSCURO + (255,))
    else:
        largo = y1 - y0
        n = 2 if largo > 4 * w else 1
        for i in range(n):
            cy = y0 + largo * (i + 1) / (n + 1)
            d.rounded_rectangle((x0 + w * 0.32, cy - w * 0.32, x1 - w * 0.32, cy + w * 0.32), w * 0.08, fill=(205, 200, 193, 255))
    # parabrisas al frente (arriba)
    d.rounded_rectangle((x0 + b + w * 0.08, y0 + b + w * 0.04, x1 - b - w * 0.08, y0 + b + w * 0.2), w * 0.06, fill=VIDRIO + (255,))
    if forma == "art":
        cy = (y0 + y1) / 2
        d.rectangle((x0 + b, cy - w * 0.16, x1 - b, cy + w * 0.16), fill=OSCURO + (255,))
        for j in range(-2, 3): d.line((x0 + b, cy + j * w * 0.06, x1 - b, cy + j * w * 0.06), fill=(70, 71, 76, 255), width=max(1, int(0.5 * S)))
    return img.resize((Wd, Hd), Image.LANCZOS)

def todo():
    for sis, (_, ln, _) in SIS.items():
        for t in range(TURNS):
            f = os.path.join(APP, "assets", "buses3d", f"bus3d_{sis}_t{t:02d}.png")
            lado = Image.open(f).size[0] if os.path.exists(f) else int((ln + 3.0) * 10) | 1   # mismo tamaño que la app ya usa
            render3d(sis, t, lado).save(f, optimize=True)
        f = os.path.join(APP, "res", "drawable-nodpi", f"bus_{sis}.png")
        size = Image.open(f).size
        render2d(sis, size).save(f, optimize=True)

def muestra():
    fila3 = [render3d(s, t, int((SIS[s][1] + 3.0) * 10) | 1) for s in ("troncal", "zonal_urbano", "transmicable") for t in (0, 4, 8, 12)]
    fila2 = [render2d(s, Image.open(os.path.join(APP, "res", "drawable-nodpi", f"bus_{s}.png")).size) for s in SIS]
    Wt = sum(i.size[0] for i in fila3) + 12 * len(fila3); Ht = max(i.size[1] for i in fila3) + max(i.size[1] for i in fila2) + 40
    c = Image.new("RGBA", (max(Wt, 900), Ht), (241, 239, 236, 255)); x = 10
    for i in fila3: c.alpha_composite(i, (x, 10)); x += i.size[0] + 12
    x = 10; y = max(i.size[1] for i in fila3) + 30
    for i in fila2: c.alpha_composite(i, (x, y)); x += i.size[0] + 20
    c.convert("RGB").save(os.path.join(AQUI, "buses_preview.png"))

if __name__ == "__main__":
    {"todo": todo, "muestra": muestra}[sys.argv[1] if len(sys.argv) > 1 else "muestra"]()
