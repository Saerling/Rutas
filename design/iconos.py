"""El ícono de Rutas: la línea que dobla tres veces, en blanco sobre la luz naranja.

    python3 design/iconos.py            # escribe todos los tamaños en app-android/app/src/main/res

La luz y el signo son los de la filosofía de diseño (los mismos que pinta la app en ui/Luz.kt y ui/Signo.kt)."""
import os
import numpy as np
from PIL import Image, ImageDraw

RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app-android", "app", "src", "main", "res")
A, B, C = (np.array([int(h[i:i + 2], 16) for i in (1, 3, 5)]) / 255 for h in ("#3b0705", "#ee4a1a", "#ffd3a1"))
FO3 = [(.5, .5), (.25, .38), (.4, .53)]


def fr(x): return x - np.floor(x)
def h(x, y):
    # En 32 bits, como la tarjeta gráfica y el teléfono: con 64 la luz sale distinta.
    x, y = np.float32(x), np.float32(y)
    x = fr(x * np.float32(123.34)); y = fr(y * np.float32(456.21)); d = x * (x + np.float32(45.32)) + y * (y + np.float32(45.32))
    return fr((x + d) * (y + d))
def n(x, y):
    ix, iy = np.floor(x), np.floor(y); a, b = x - ix, y - iy
    a = a * a * (3 - 2 * a); b = b * b * (3 - 2 * b)
    m = lambda p, q, t: p + (q - p) * t
    return m(m(h(ix, iy), h(ix + 1, iy), a), m(h(ix, iy + 1), h(ix + 1, iy + 1), a), b)
def s3(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)
def flow(x, y, q):
    return n(x * .8 + n(x * .9 + q, y * .9 + q) * 2.6 + q * 1.7, y * .8 + n(x * .9 + q + 5.2, y * .9 + q + 5.2) * 2.6 + q * 1.7)
def lava(w, alto, q, grano=True, margen=1.):
    fx, fy = np.meshgrid(np.arange(w) + .5, alto - np.arange(alto) - .5)
    x, y = (fx - w / 2) / alto * 1.5 * margen, (fy - alto / 2) / alto * 1.5 * margen
    v, u = flow(x, y, q), flow(x * .8 + 3.7, y * .8 + 3.7, q)
    c = A + (B - A) * s3(.2, .62, v)[..., None]
    c = c + (C - c) * (s3(.55, .92, u) * s3(.3, .8, v))[..., None]
    if grano: c = c + ((h(fx * .731 + q, fy * .731 + q) - .5) * .13)[..., None]
    return np.clip(c, 0, 1)
def elige(w, alto, q=3.1):
    """La semilla con el fondo más oscuro donde van el signo y las letras blancas."""
    mejor, bs = q, 9
    for i in range(8):
        Q = q + i * 2.7; peor = 0
        for d in (-.3, 0, .3):
            o = lava(w // 5, alto // 5, Q + d, False) @ np.array([.3, .59, .11]); H, W = o.shape; s = max(2, H // 7)
            for a, b in FO3:
                y0, x0 = int(H * b - s / 2), max(0, int(W * a - s / 2)); peor = max(peor, o[y0:y0 + s, x0:x0 + s].mean())
        if peor < bs: bs, mejor = peor, Q
    return mejor


def signo(lado, r, color=(255, 255, 255), ss=4):
    """El signo en reposo, centrado, transparente alrededor. [r]: medio ancho en píxeles."""
    S = lado * ss; im = Image.new("L", (S, S)); d = ImageDraw.Draw(im); z = r * .92 * ss; g = .3 * z
    for i in (-1, 0, 1):
        o = i * .43; c = .414 * o
        p = [(S / 2 + x * z, S / 2 + y * z) for x, y in ((-.85, .42 + o), (-.42 + c, .42 + o), (.42 + c, -.42 + o), (.85, -.42 + o))]
        d.line(p, fill=255, width=round(g))
        for x, y in p: d.ellipse((x - g / 2, y - g / 2, x + g / 2, y + g / 2), fill=255)
    a = im.resize((lado, lado), Image.LANCZOS); o = Image.new("RGBA", (lado, lado), color + (0,)); o.putalpha(a); return o


def imagen(c): return Image.fromarray((c * 255 + .5).astype("uint8"))
def guarda(im, *p):
    f = os.path.join(RES, *p); os.makedirs(os.path.dirname(f), exist_ok=True); im.save(f, **({"quality": 88, "method": 6} if f.endswith("webp") else {"optimize": True}))


def trazos(lado, r):
    """Las tres líneas del signo como un vector de Android, centradas en un lienzo de [lado]."""
    z = r * .92; k = lado / 2; f = lambda v: f"{v:.2f}".rstrip("0").rstrip(".")
    p = []
    for i in (-1, 0, 1):
        o = i * .43; c = .414 * o
        q = [(k + x * z, k + y * z) for x, y in ((-.85, .42 + o), (-.42 + c, .42 + o), (.42 + c, -.42 + o), (.85, -.42 + o))]
        p.append("M" + " L".join(f"{f(x)},{f(y)}" for x, y in q))
    return p, f(.3 * z)


def vector(nombre, lado, r, dp=None, color="#FFFFFFFF"):
    p, g = trazos(lado, r)
    lineas = "\n".join(f'    <path android:pathData="{d}" android:strokeColor="{color}" android:strokeWidth="{g}" android:strokeLineCap="round" android:strokeLineJoin="round"/>' for d in p)
    with open(os.path.join(RES, "drawable", nombre + ".xml"), "w") as a:
        a.write(f'<!-- El signo de Rutas. Lo escribe design/iconos.py. -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{dp or lado}dp" android:height="{dp or lado}dp" android:viewportWidth="{lado}" android:viewportHeight="{lado}">\n{lineas}\n</vector>\n')


if __name__ == "__main__":
    q = elige(600, 600); print("semilla del ícono", q, "de la portada", elige(411, 891))
    # Ícono adaptable: lienzo de 108 con 72 a la vista. La luz se encuadra en lo que se ve y sigue por fuera.
    guarda(imagen(lava(324, 324, q, margen=1.5)), "drawable-nodpi", "ic_fondo.webp")
    vector("ic_frente", 108, 72 * .29)
    vector("ic_noti", 24, 11.4)
    # Pantalla de inicio de Android 12: lienzo de 288 con un círculo de 192 a la vista.
    vector("ic_apertura", 288, 75)
    # La luz del ícono en pequeño, para el signo dentro de la app.
    guarda(imagen(lava(144, 144, q)), "drawable-nodpi", "ic_luz.webp")
    # Antes de Android 8 y en algunos lanzadores: un cuadrado redondeado ya armado.
    for d, l in dict(mdpi=48, hdpi=72, xhdpi=96, xxhdpi=144, xxxhdpi=192).items():
        S = 768; im = imagen(lava(S, S, q)).convert("RGBA"); im.alpha_composite(signo(S, S * .29, ss=2))
        m = Image.new("L", (S, S)); ImageDraw.Draw(m).rounded_rectangle((S * .04, S * .04, S * .96, S * .96), S * .22, fill=255); im.putalpha(m)
        guarda(im.resize((l, l), Image.LANCZOS), f"mipmap-{d}", "ic_launcher.png")
    # El ícono grande, para mostrarlo fuera de la app.
    S = 512; im = imagen(lava(S, S, q)).convert("RGBA"); im.alpha_composite(signo(S, S * .29)); im.convert("RGB").save(os.path.join(os.path.dirname(os.path.abspath(__file__)), "icono.webp"), quality=90)
