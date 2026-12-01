"""
Buses de Rutas modelados en Blender, como lo cuenta Croma en «Los detalles de Paradero»: cada bus se arma por código
con piezas simples (carrocería con bordes redondeados, franja de ventanas, parabrisas, techo con aire, llantas, luces)
y se pinta del color de su sistema. Se renderiza con la cámara a 50° (la inclinación del mapa) en TURNS rumbos.

Uso:  python3 design/buses_blender.py preview   -> design/buses_preview.png (hoja para revisar)
      python3 design/buses_blender.py sprites   -> design/buses/<sistema>_<giro>.png
Requiere `pip install bpy`.
"""
import math, os, sys
import bpy

AQUI = os.path.dirname(os.path.abspath(__file__))
TURNS = 32
PITCH = 50  # grados de inclinación del mapa
ARRIBA = False  # se pone en True para los dibujos vistos desde arriba
PXM = 10    # px por metro en los dibujos de la app (a 2x)

# color, largo (m), forma  — colores de los sistemas de TransMilenio
SIS = {
    "troncal": ("#D7262C", 18.0, "art"),
    "dual": ("#E0602A", 12.0, "bus"),
    "zonal_urbano": ("#2F6FC6", 12.0, "bus"),
    "alimentador": ("#3FA34D", 10.0, "bus"),
    "zonal_complementario": ("#F0A322", 10.5, "bus"),
    "zonal_especial": ("#8B5CB8", 9.0, "bus"),
    "transmicable": ("#0FA3A8", 8.0, "bus"),
    "other": ("#8E8E93", 10.0, "bus"),
}
W, H = 2.55, 3.05


def rgb(h, a=1.0):
    h = h.lstrip("#")
    c = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return tuple(x ** 2.2 for x in c) + (a,)  # sRGB -> lineal


def material(nombre, color, rough=0.45, metal=0.0, emit=0.0, coat=0.0):
    m = bpy.data.materials.get(nombre) or bpy.data.materials.new(nombre)
    m.use_nodes = True
    p = m.node_tree.nodes["Principled BSDF"]
    p.inputs["Base Color"].default_value = color
    p.inputs["Roughness"].default_value = rough
    p.inputs["Metallic"].default_value = metal
    if coat: p.inputs["Coat Weight"].default_value = coat
    if emit:
        p.inputs["Emission Color"].default_value = color
        p.inputs["Emission Strength"].default_value = emit
    return m


def caja(nombre, centro, tam, mat, bisel=0.0, padre=None):
    bpy.ops.mesh.primitive_cube_add(size=1, location=centro)
    o = bpy.context.active_object
    o.name = nombre
    o.scale = tam
    bpy.ops.object.transform_apply(scale=True)
    if bisel:
        b = o.modifiers.new("b", "BEVEL"); b.width = bisel; b.segments = 4; b.limit_method = "ANGLE"
        o.modifiers.new("n", "WEIGHTED_NORMAL")
        bpy.ops.object.shade_smooth()
    o.data.materials.append(mat)
    if padre: o.parent = padre
    return o


def llanta(x, y, padre, mats):
    bpy.ops.mesh.primitive_cylinder_add(radius=0.5, depth=0.32, location=(x, y, 0.5), rotation=(0, math.pi / 2, 0), vertices=24)
    o = bpy.context.active_object; o.data.materials.append(mats["llanta"]); o.parent = padre
    bpy.ops.object.shade_smooth()
    bpy.ops.mesh.primitive_cylinder_add(radius=0.28, depth=0.34, location=(x, y, 0.5), rotation=(0, math.pi / 2, 0), vertices=24)
    o = bpy.context.active_object; o.data.materials.append(mats["rin"]); o.parent = padre


def seccion(y0, y1, mats, padre, frente=False, atras=False):
    ln = y1 - y0; cy = (y0 + y1) / 2
    zc = 0.35 + (H - 0.35) / 2
    caja("carroceria", (0, cy, zc), (W, ln, H - 0.35), mats["pintura"], 0.28, padre)
    caja("faldon", (0, cy, 0.62), (W + 0.02, ln - 0.15, 0.5), mats["oscuro"], 0.12, padre)
    # franja de ventanas a cada lado (vidrio oscuro brillante) y el techo blanco con el aire
    caja("ventanas", (0, cy, 2.0), (W + 0.03, ln - (1.3 if frente else 0.5), 1.15), mats["vidrio"], 0.08, padre)
    caja("filo", (0, cy, 2.66), (W + 0.035, ln - 0.6, 0.07), mats["techo"], 0.02, padre)
    caja("aire", (0, cy - ln * 0.12, H + 0.16), (W - 0.8, min(2.4, ln * 0.3), 0.32), mats["aire"], 0.12, padre)
    if ln > 8: caja("aire2", (0, cy + ln * 0.22, H + 0.12), (W - 1.1, 1.1, 0.24), mats["aire"], 0.1, padre)
    for wy in ([y0 + 1.4, y1 - 2.0] if ln > 7 else [cy]):
        for sx in (1, -1): llanta(sx * (W / 2 - 0.12), wy, padre, mats)
    if frente:
        caja("parabrisas", (0, y1 - 0.02, 1.8), (W - 0.2, 0.12, 1.75), mats["vidrio"], 0.06, padre)
        caja("letrero", (0, y1 - 0.01, 2.78), (W - 0.6, 0.08, 0.22), mats["letrero"], 0.02, padre)
        for sx in (1, -1): caja("faro", (sx * 0.9, y1 + 0.01, 0.82), (0.42, 0.06, 0.18), mats["faro"], 0.03, padre)
        for sx in (1, -1): caja("espejo", (sx * (W / 2 + 0.18), y1 - 0.25, 2.3), (0.08, 0.12, 0.45), mats["oscuro"], 0.02, padre)
    if frente and ARRIBA:  # visto desde arriba: el parabrisas curvo se asoma al techo, como en Uber
        caja("parabrisas_techo", (0, y1 - 0.55, H - 0.04), (W - 0.45, 0.8, 0.1), mats["vidrio"], 0.04, padre)
    if atras and ARRIBA:
        caja("luneta_techo", (0, y0 + 0.35, H - 0.04), (W - 0.7, 0.35, 0.1), mats["vidrio"], 0.03, padre)
    if atras:
        caja("luneta", (0, y0 + 0.02, 2.0), (W - 0.6, 0.1, 0.8), mats["vidrio"], 0.06, padre)
        for sx in (1, -1): caja("stop", (sx * 0.95, y0 - 0.01, 0.95), (0.3, 0.06, 0.4), mats["stop"], 0.03, padre)


def construir(sis):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    col, ln, forma = SIS[sis]
    mats = {
        "pintura": material("pintura", rgb(col), 0.32, 0.0, coat=0.6),
        "oscuro": material("oscuro", rgb("#1A1B1E"), 0.6),
        "vidrio": material("vidrio", rgb("#141C24"), 0.08, 0.2),
        "techo": material("techo", rgb("#F4F4F4"), 0.5),
        "aire": material("aire", rgb("#C9CDD3"), 0.45, 0.3),
        "llanta": material("llanta", rgb("#121214"), 0.8),
        "rin": material("rin", rgb("#9DA3AA"), 0.3, 0.8),
        "faro": material("faro", rgb("#FFF6D8"), 0.2, emit=3.0),
        "stop": material("stop", rgb("#FF2D2D"), 0.3, emit=2.0),
        "letrero": material("letrero", rgb("#FFB020"), 0.3, emit=1.5),
    }
    bpy.ops.object.empty_add(location=(0, 0, 0)); bus = bpy.context.active_object; bus.name = "bus"
    if forma == "art":
        gap = 0.9; h = ln / 2
        seccion(-h, -gap / 2, mats, bus, atras=True)
        seccion(gap / 2, h, mats, bus, frente=True)
        for k in range(5):  # fuelle de cinco segmentos
            caja("fuelle", (0, -gap / 2 + (k + 0.5) * gap / 5, 1.65), (W - 0.3, gap / 5 - 0.03, H - 0.7), mats["oscuro"], 0.05, bus)
    else:
        seccion(-ln / 2, ln / 2, mats, bus, frente=True, atras=True)
    # sombra suave en el piso (solo recibe sombra)
    bpy.ops.mesh.primitive_plane_add(size=60, location=(0, 0, 0)); piso = bpy.context.active_object
    piso.is_shadow_catcher = True
    # luz: sol suave desde arriba a la izquierda + cielo neutro
    bpy.ops.object.light_add(type="SUN", rotation=(math.radians(18), math.radians(-22), math.radians(30)))
    sol = bpy.context.active_object; sol.data.energy = 2.4; sol.data.angle = math.radians(8)
    # luz de borde por detrás: separa el techo y los costados (más volumen)
    bpy.ops.object.light_add(type="SUN", rotation=(math.radians(-55), math.radians(30), 0)); borde = bpy.context.active_object; borde.data.energy = 0.6; borde.data.use_shadow = False
    w = bpy.data.worlds.new("w"); bpy.context.scene.world = w; w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = (0.9, 0.92, 0.95, 1); w.node_tree.nodes["Background"].inputs[1].default_value = 0.22
    # cámara ortográfica a 50° de inclinación, mirando al norte
    bpy.ops.object.camera_add(location=(0, -40 * math.sin(math.radians(PITCH)), 40 * math.cos(math.radians(PITCH))),
                              rotation=(math.radians(PITCH), 0, 0))
    cam = bpy.context.active_object; cam.data.type = "ORTHO"; cam.data.ortho_scale = 20.0 if forma == "art" else 14.0
    sc = bpy.context.scene; sc.camera = cam
    sc.render.engine = "CYCLES"; sc.cycles.samples = 48; sc.cycles.use_denoising = True; sc.cycles.device = "CPU"
    sc.render.film_transparent = True
    sc.view_settings.view_transform = "Standard"
    sc.render.image_settings.file_format = "PNG"; sc.render.image_settings.color_mode = "RGBA"
    return bus, sc


def limpiar(f, borde=20):
    """La sombra del shadow catcher llena todo el cuadro: se desvanece hacia los bordes para que no quede cortada."""
    import numpy as np
    from PIL import Image
    a = np.array(Image.open(f).convert("RGBA")).astype(float); h, w = a.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w]; d = np.minimum(np.minimum(xx, w - 1 - xx), np.minimum(yy, h - 1 - yy))
    k = np.clip(d / borde, 0, 1); k = k * k * (3 - 2 * k)
    sombra = (a[..., :3].max(-1) < 40) & (a[..., 3] < 160)
    a[..., 3] = np.where(sombra, a[..., 3] * k, a[..., 3]); a[..., 3][a[..., 3] < 3] = 0; a[a[..., 3] == 0] = 0
    Image.fromarray(a.round().astype(np.uint8), "RGBA").save(f, optimize=True)


def render(sis, giros, lado, salida, ortho=None, muestras=48, limpio=False):
    bus, sc = construir(sis)
    if ortho: sc.camera.data.ortho_scale = ortho
    sc.cycles.samples = muestras
    sc.render.resolution_x = sc.render.resolution_y = lado
    for g in giros:
        bus.rotation_euler[2] = -math.radians(g * 360 / TURNS)  # rumbo en sentido horario (0 = hacia arriba)
        sc.render.filepath = salida(g)
        bpy.ops.render.render(write_still=True)
        if limpio: limpiar(sc.render.filepath)


if __name__ == "__main__":
    modo = sys.argv[1] if len(sys.argv) > 1 else "preview"
    if modo == "preview":
        from PIL import Image
        tmp = "/tmp/buses_prev"; os.makedirs(tmp, exist_ok=True)
        filas = ["troncal", "zonal_urbano", "alimentador", "dual"]
        giros = [0, 4, 8, 12, 20]
        for s in filas: render(s, giros, 320, lambda g, s=s: f"{tmp}/{s}_{g}.png")
        hoja = Image.new("RGBA", (320 * len(giros), 320 * len(filas)), (236, 234, 229, 255))
        for i, s in enumerate(filas):
            for j, g in enumerate(giros):
                im = Image.open(f"{tmp}/{s}_{g}.png"); hoja.alpha_composite(im, (j * 320, i * 320))
        hoja.save(os.path.join(AQUI, "buses_preview.png"))
    elif modo == "arriba":
        ARRIBA = True
        # Vista desde arriba (mapa sin inclinar): res/drawable-nodpi/bus_<sistema>.png a 3x, el frente hacia arriba.
        out = os.path.join(AQUI, "..", "app-android", "app", "src", "main", "res", "drawable-nodpi")
        PX3 = 12  # px por metro a 3x
        for s in (sys.argv[2:] or SIS):
            bus, sc = construir(s)
            cam = sc.camera; cam.location = (0, 0, 40); cam.rotation_euler = (0, 0, 0)
            ln = SIS[s][1]; alto = int((ln + 1.6) * PX3); ancho = 54
            sc.render.resolution_x, sc.render.resolution_y = ancho, alto
            cam.data.ortho_scale = alto / PX3; sc.cycles.samples = 48
            for o in bpy.data.objects:
                if o.name.startswith("Plane"): o.hide_render = True  # sin piso: la sombra se pone abajo, suave
            alto += 8; sc.render.resolution_y = alto; cam.data.ortho_scale = alto / PX3
            f = f"{out}/bus_{s}.png"; sc.render.filepath = f
            bpy.ops.render.render(write_still=True)
            from PIL import Image, ImageFilter
            im = Image.open(f).convert("RGBA"); a = im.getchannel("A")
            som = Image.new("RGBA", im.size, (0, 0, 0, 0)); som.putalpha(a.point(lambda v: v * 0.45))
            som = som.transform(im.size, Image.AFFINE, (1, 0, -1, 0, 1, -3)).filter(ImageFilter.GaussianBlur(3))
            Image.alpha_composite(som, im).save(f, optimize=True)
    else:
        # Mismo nombre y escala que usa la app (assets/buses3d, a 2x): PXM px por metro, lado según el largo.
        out = os.path.join(AQUI, "..", "app-android", "app", "src", "main", "assets", "buses3d"); os.makedirs(out, exist_ok=True)
        for s in (sys.argv[2:] or SIS):
            lado = int((SIS[s][1] + 3.0) * PXM) | 1
            render(s, range(TURNS), lado, lambda g, s=s: f"{out}/bus3d_{s}_t{g:02d}.png", ortho=lado / PXM, muestras=32, limpio=True)
