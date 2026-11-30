import math, numpy as np
from PIL import Image, ImageDraw
SIS = {  # color, largo (m), forma — paleta y medidas de Paradero (MIT) + transmicable y otro de Rutas
 "troncal": ("#C8323C", 10.4, "art"), "dual": ("#D9733A", 7.0, "bus"), "zonal_urbano": ("#3D63C9", 7.0, "bus"),
 "alimentador": ("#4E9A55", 5.5, "bus"), "zonal_complementario": ("#C99A2E", 7.0, "bus"),
 "zonal_especial": ("#7C62B0", 5.5, "bus"), "transmicable": ("#0FA3A8", 4.0, "bus"), "other": ("#8E8E93", 6.0, "bus")}
W, H = 2.5, 2.9          # ancho y alto (m)
PITCH = math.radians(50) # inclinación del mapa
PXM = 14 * 4             # px por metro (x4 supermuestreo): 14 px/m a 2x (xhdpi), como los íconos planos
TURNS = 32
L = np.array([-0.35, 0.45, 0.82]); L /= np.linalg.norm(L)
def hexrgb(h): return np.array([int(h[i:i+2], 16) for i in (1, 3, 5)], float)
def box(c, s, col, kind="solid"):
    (cx, cy, cz), (sx, sy, sz) = c, s
    x0, x1, y0, y1, z0, z1 = cx-sx/2, cx+sx/2, cy-sy/2, cy+sy/2, cz-sz/2, cz+sz/2
    v = lambda x, y, z: np.array([x, y, z], float)
    return [  # (vértices, normal, color, tipo)
        ([v(x0,y0,z1),v(x1,y0,z1),v(x1,y1,z1),v(x0,y1,z1)], v(0,0,1), col, kind),
        ([v(x0,y0,z0),v(x0,y1,z0),v(x1,y1,z0),v(x1,y0,z0)], v(0,0,-1), col, kind),
        ([v(x1,y0,z0),v(x1,y1,z0),v(x1,y1,z1),v(x1,y0,z1)], v(1,0,0), col, kind),
        ([v(x0,y0,z0),v(x0,y0,z1),v(x0,y1,z1),v(x0,y1,z0)], v(-1,0,0), col, kind),
        ([v(x0,y1,z0),v(x0,y1,z1),v(x1,y1,z1),v(x1,y1,z0)], v(0,1,0), col, kind),
        ([v(x0,y0,z0),v(x1,y0,z0),v(x1,y0,z1),v(x0,y0,z1)], v(0,-1,0), col, kind)]
def seccion(y0, y1, pint, frente=False, atras=False):
    ln = y1 - y0; cy = (y0 + y1) / 2; f = []
    dark = hexrgb("#1B1C1F"); glass = hexrgb("#22303A"); roof = np.minimum(pint * 1.12 + 18, 255)
    f += box((0, cy, 0.35 + (H-0.35)/2), (W, ln, H-0.35), pint)                    # carrocería
    f += box((0, cy, H + 0.06), (W-0.5, ln-0.6, 0.12), roof)                         # techo (aire acondicionado)
    f += box((W/2+0.005, cy, 1.95), (0.02, ln-0.7, 0.85), glass, "glass")             # ventanas laterales
    f += box((-W/2-0.005, cy, 1.95), (0.02, ln-0.7, 0.85), glass, "glass")
    f += box((0, cy, 0.42), (W+0.03, ln-0.2, 0.14), dark)                             # faldón
    for wy in ([y0+1.2, y1-1.2] if ln > 3.5 else [cy]):
        for sx in (1, -1): f += box((sx*(W/2-0.05), wy, 0.45), (0.3, 0.95, 0.9), dark)  # llantas
    if frente:
        f += box((0, y1+0.005, 1.75), (W-0.3, 0.02, 1.4), glass, "glass")            # parabrisas
        for sx in (1, -1): f += box((sx*0.85, y1+0.01, 0.8), (0.4, 0.02, 0.22), hexrgb("#FFF4C8"), "light")
    if atras:
        for sx in (1, -1): f += box((sx*0.9, y0-0.01, 0.9), (0.35, 0.02, 0.25), hexrgb("#FF3B30"), "light")
    return f
def modelo(sis):
    col, ln, forma = SIS[sis]; pint = hexrgb(col)
    if forma == "art":
        gap = 0.7; h = ln / 2
        f = seccion(-h, -gap/2, pint, atras=True) + seccion(gap/2, h, pint, frente=True)
        f += box((0, 0, 1.6), (W-0.25, gap+0.1, H-0.6), hexrgb("#2A2B2F"))           # fuelle
        return f, ln
    return seccion(-ln/2, ln/2, pint, frente=True, atras=True), ln
def render(sis, turn, lado):
    caras, ln = modelo(sis)
    th = math.radians(turn * 360 / TURNS)    # rumbo relativo a la pantalla (0 = hacia arriba)
    c, s = math.cos(th), math.sin(th)
    R = np.array([[c, s, 0], [-s, c, 0], [0, 0, 1]])  # gira en el sentido de las agujas
    cp, sp = math.cos(PITCH), math.sin(PITCH)
    vista = np.array([0, -sp, cp])           # hacia la cámara
    S = lado * 4; img = Image.new("RGBA", (S, S), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    ox, oy = S / 2, S / 2 + 0.25 * PXM       # centro del bus al centro del dibujo (el suelo un poco abajo)
    dib = []
    for vs, n, col, kind in caras:
        n2 = R @ n
        if n2 @ vista <= 1e-6: continue       # cara de espaldas
        pw = [R @ p for p in vs]
        pts = [(ox + p[0]*PXM, oy - (p[1]*cp + p[2]*sp - H*0.45*sp)*PXM) for p in pw]
        prof = np.mean([p @ vista for p in pw])
        luz = 0.62 + 0.42 * max(0, n2 @ L) if kind not in ("light",) else 1.0
        rgb = col * luz
        if kind == "glass": rgb = rgb + 40 * max(0, n2 @ np.array([0.3, 0.2, 0.9]))
        dib.append((prof + (0.001 if kind in ("glass", "light") else 0), pts, tuple(int(min(255, x)) for x in rgb)))
    # sombra suave en el suelo
    som = Image.new("RGBA", (S, S), (0, 0, 0, 0)); ds = ImageDraw.Draw(som)
    hw, hl = W/2 + 0.2, ln/2 + 0.2
    base = [R @ np.array(p) for p in ((-hw, -hl, 0), (hw, -hl, 0), (hw, hl, 0), (-hw, hl, 0))]
    ds.polygon([(ox + p[0]*PXM + 0.25*PXM, oy - (p[1]*cp - H*0.45*sp)*PXM + 0.2*PXM) for p in base], fill=(0, 0, 0, 90))
    from PIL import ImageFilter
    img = Image.alpha_composite(img, som.filter(ImageFilter.GaussianBlur(0.35 * PXM)))
    d = ImageDraw.Draw(img)
    for _, pts, rgb in sorted(dib, key=lambda t: t[0]):
        d.polygon(pts, fill=rgb + (255,))
    return img.resize((lado, lado), Image.LANCZOS)
if __name__ == "__main__":
    import sys, os
    out = sys.argv[1]; os.makedirs(out, exist_ok=True)
    for sis, (_, ln, _) in SIS.items():
        lado = int((ln + 3.2) * 14) | 1
        for t in range(TURNS):
            render(sis, t, lado).save(f"{out}/bus3d_{sis}_t{t:02d}.png", optimize=True)
