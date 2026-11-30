"""
Entrena el modelo de tiempos de Rutas con el historial de pasos (recolectar.py) y lo exporta para el servidor.

Qué aprende: para cada tramo entre dos paradas seguidas de una ruta, cuánto tarda de verdad el bus comparado con el
horario publicado (razón = real / horario), según la hora, el día, si es festivo, si llueve y cómo suele ir ese tramo.
El horario de TransMilenio es casi el mismo a toda hora; el tráfico de Bogotá no. Con la razón el servidor corrige
los minutos de llegada, ubica mejor los buses sin GPS y le dice a la app a qué ritmo va cada bus.

Modelo: LightGBM (árboles de gradiente) sobre log(razón), con codificación por tramo (cómo suele ir ese tramo, a esa
franja de la hora) calculada fuera de pliegue para no hacer trampa. Se valida con los últimos días (como se usaría:
prediciendo el futuro) y solo se publica si mejora al horario.

Uso: python3 entrenar.py CARPETA_PASOS red.json.gz SALIDA.json.gz [--lluvia lluvia.json]
"""
import argparse, glob, gzip, json, math, sys, urllib.request
from datetime import date, datetime, timedelta, timezone

import numpy as np
import pandas as pd

BOGOTA = timezone(timedelta(hours=-5))
FRANJA_H = 2          # franjas de 2 horas para la codificación por tramo y hora
SUAVE = 8.0           # cuántas observaciones pesa el promedio general al codificar un tramo con pocos datos
MIN_TRAMOS = 5_000    # con menos que esto no se entrena
MAX_TRAMOS = 3_000_000  # tope para que quepa en la máquina de GitHub (se toma una muestra al azar)
CARACT = ["hora", "dia", "festivo", "sistema", "horario_s", "largo_m", "avance", "lluvia", "te_tramo", "te_tramo_h", "te_ruta_h"]


def metros(la1, lo1, la2, lo2):
    return math.hypot((la1 - la2) * 111_320, (lo1 - lo2) * 111_320 * math.cos(math.radians(4.65)))


def leer_pasos(carpeta):
    partes = [pd.read_csv(f, dtype={"viaje": str, "ruta": str, "bus": str, "parada": str}) for f in sorted(glob.glob(f"{carpeta}/pasos-*.csv.gz"))]
    if not partes:
        return pd.DataFrame(columns=["t", "viaje", "ruta", "bus", "seq", "parada"])
    p = pd.concat(partes, ignore_index=True).drop_duplicates(["bus", "viaje", "seq"])
    return p.sort_values(["viaje", "bus", "seq"])


def indice_tramos(red):
    """(ruta, paradaA, paradaB) -> horario en s, largo en m, avance en el recorrido y sistema."""
    P = red["paradas"]
    acum = {}
    for pt in red["patrones"]:
        ruta = red["rutas"][pt["r"]]
        s, t = pt["s"], pt["t"]
        n = len(s)
        for k in range(n - 1):
            a, b = P[s[k]], P[s[k + 1]]
            clave = (ruta[0], a[0], b[0])
            acum.setdefault(clave, []).append((t[k + 1] - t[k], metros(a[2], a[3], b[2], b[3]), k / max(1, n - 2), ruta[3]))
    return {c: (float(np.median([x[0] for x in v])), v[0][1], v[0][2], v[0][3]) for c, v in acum.items()}


def tramos(pasos, idx):
    p = pasos.reset_index(drop=True)
    sig = p.shift(-1)
    mismo = (sig["viaje"] == p["viaje"]) & (sig["bus"] == p["bus"]) & (sig["seq"] > p["seq"])
    d = pd.DataFrame({"ruta": p.loc[mismo, "ruta"].to_numpy(), "pa": p.loc[mismo, "parada"].to_numpy(),
                      "pb": sig.loc[mismo, "parada"].to_numpy(), "t": p.loc[mismo, "t"].to_numpy(np.int64),
                      "real_s": (sig.loc[mismo, "t"] - p.loc[mismo, "t"]).to_numpy(float)})
    tabla = pd.DataFrame([(*k, *v) for k, v in idx.items()], columns=["ruta", "pa", "pb", "horario_s", "largo_m", "avance", "sistema_txt"])
    d = d.merge(tabla, on=["ruta", "pa", "pb"], how="inner")  # solo paradas seguidas del recorrido
    d = d[(d["horario_s"] > 0) & d["real_s"].between(5, 3600)].copy()
    d["razon"] = (d["real_s"] / d["horario_s"]).clip(0.15, 6.0)
    d["y"] = np.log(d["razon"])
    return d.reset_index(drop=True)


def lluvia_por_hora(desde, hasta):
    """mm de lluvia por hora en Bogotá (Open-Meteo, sin llave): archivo para lo viejo y pronóstico para lo reciente."""
    out = {}
    urls = [
        f"https://archive-api.open-meteo.com/v1/archive?latitude=4.65&longitude=-74.08&start_date={desde}&end_date={hasta}&hourly=precipitation&timezone=America%2FBogota",
        "https://api.open-meteo.com/v1/forecast?latitude=4.65&longitude=-74.08&hourly=precipitation&past_days=92&forecast_days=1&timezone=America%2FBogota",
    ]
    for u in urls:
        try:
            with urllib.request.urlopen(u, timeout=60) as r:
                h = json.load(r)["hourly"]
            for t, mm in zip(h["time"], h["precipitation"]):
                if mm is not None:
                    out[t[:13]] = float(mm)
        except Exception as e:
            print("lluvia no disponible:", u[:40], e, file=sys.stderr)
    return out


def agregar_contexto(d, lluvia, festivos):
    local = pd.to_datetime(d["t"], unit="s", utc=True).dt.tz_convert("America/Bogota")
    d["hora"] = local.dt.hour + local.dt.minute / 60
    d["dia"] = local.dt.dayofweek
    d["fecha"] = local.dt.strftime("%Y-%m-%d")
    d["festivo"] = d["fecha"].isin(festivos).astype(int)
    d["lluvia"] = local.dt.strftime("%Y-%m-%dT%H").map(lluvia).fillna(0.0)
    d["franja"] = (d["hora"] // FRANJA_H).astype(int)
    d["k_tramo"] = d["ruta"] + "|" + d["pa"] + "|" + d["pb"]
    d["k_tramo_h"] = d["k_tramo"] + "|" + d["franja"].astype(str)
    d["k_ruta_h"] = d["ruta"] + "|" + d["franja"].astype(str)
    return d


def codificar(entreno, aplicar, col, media):
    g = entreno.groupby(col)["y"].agg(["sum", "count"])
    val = (g["sum"] + SUAVE * media) / (g["count"] + SUAVE)
    return aplicar[col].map(val).fillna(media).to_numpy(), val


def con_codificacion(d, pliegues=5):
    """Codificación fuera de pliegue: cada fila se codifica con los datos de los otros días."""
    media = d["y"].mean()
    dias = d["fecha"].unique()
    rng = np.random.default_rng(7)
    grupo = dict(zip(dias, rng.integers(0, pliegues, len(dias))))
    g = d["fecha"].map(grupo).to_numpy()
    for col, nombre in [("k_tramo", "te_tramo"), ("k_tramo_h", "te_tramo_h"), ("k_ruta_h", "te_ruta_h")]:
        out = np.empty(len(d))
        for f in range(pliegues):
            m = g == f
            out[m], _ = codificar(d[~m], d[m], col, media)
        d[nombre] = out
    return d, media


def entrenar_lgb(X, y, rondas=None, valid=None):
    import lightgbm as lgb
    params = dict(objective="huber", alpha=0.35, learning_rate=0.08, num_leaves=31, max_depth=7, min_data_in_leaf=50,
                  feature_fraction=0.9, bagging_fraction=0.8, bagging_freq=1, lambda_l2=1.0, verbose=-1, seed=7)
    ds = lgb.Dataset(X, y, feature_name=CARACT, free_raw_data=False)
    if valid is not None:
        dv = lgb.Dataset(valid[0], valid[1], reference=ds)
        return lgb.train(params, ds, 700, valid_sets=[dv], callbacks=[lgb.early_stopping(60, verbose=False)])
    return lgb.train(params, ds, rondas or 300)


def arboles_planos(booster):
    """Los árboles en arreglos planos (f, umbral, izq, der; hoja = -(i+1)) para evaluarlos en TypeScript."""
    out = []
    for arbol in booster.dump_model()["tree_info"]:
        f, u, iz, de, hojas = [], [], [], [], []

        def nodo(n):
            if "leaf_value" in n or "split_feature" not in n:
                hojas.append(round(float(n.get("leaf_value", 0.0)), 6))
                return -len(hojas)
            i = len(f)
            f.append(n["split_feature"]); u.append(float(n["threshold"])); iz.append(0); de.append(0)
            iz[i] = nodo(n["left_child"]); de[i] = nodo(n["right_child"])
            return i

        nodo(arbol["tree_structure"])
        out.append({"f": f, "u": u, "i": iz, "d": de, "h": hojas})
    return out


def predecir_planos(arboles, X):
    """Igual que el servidor: sirve para comprobar que la exportación da lo mismo que LightGBM."""
    y = np.zeros(len(X))
    for a in arboles:
        for r, x in enumerate(X):
            n = 0 if a["f"] else -1
            while n >= 0:
                n = a["i"][n] if x[a["f"][n]] <= a["u"][n] else a["d"][n]
            y[r] += a["h"][-n - 1]
    return y


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("pasos"); ap.add_argument("red"); ap.add_argument("salida")
    ap.add_argument("--lluvia", help="JSON {AAAA-MM-DDTHH: mm} (para pruebas sin red)")
    ap.add_argument("--metricas", default="metricas.json")
    a = ap.parse_args()

    red = json.loads(gzip.open(a.red).read())
    pasos = leer_pasos(a.pasos)
    d = tramos(pasos, indice_tramos(red))
    print(f"{len(pasos)} pasos → {len(d)} tramos útiles", file=sys.stderr)
    if len(d) > MAX_TRAMOS:
        d = d.sample(MAX_TRAMOS, random_state=7).sort_values("t").reset_index(drop=True)
    if len(d) < MIN_TRAMOS:
        print(f"Todavía muy pocos tramos (mínimo {MIN_TRAMOS}): se sigue juntando historial.", file=sys.stderr)
        json.dump({"publicar": False, "razon": "pocos datos", "tramos": len(d)}, open(a.metricas, "w"))
        return

    import holidays
    años = range(date.today().year - 1, date.today().year + 3)
    fest = sorted(str(x) for x in holidays.Colombia(years=años).keys())
    loc = pd.to_datetime(d["t"], unit="s", utc=True).dt.tz_convert("America/Bogota")
    lluvia = json.load(open(a.lluvia)) if a.lluvia else lluvia_por_hora(loc.min().date(), loc.max().date())
    d = agregar_contexto(d, lluvia, set(fest))
    sistemas = {s: i for i, s in enumerate(sorted(d["sistema_txt"].unique()))}
    d["sistema"] = d["sistema_txt"].map(sistemas)

    # Validación como en la vida real: se entrena con lo viejo y se mide con los últimos días.
    corte = d["t"].quantile(0.8)
    vie, nue = d[d["t"] <= corte].copy(), d[d["t"] > corte].copy()
    vie, media_v = con_codificacion(vie)
    for col, nombre in [("k_tramo", "te_tramo"), ("k_tramo_h", "te_tramo_h"), ("k_ruta_h", "te_ruta_h")]:
        nue[nombre], _ = codificar(vie, nue, col, media_v)
    b = entrenar_lgb(vie[CARACT].to_numpy(float), vie["y"].to_numpy(), valid=(nue[CARACT].to_numpy(float), nue["y"].to_numpy()))
    pred = np.exp(b.predict(nue[CARACT].to_numpy(float), num_iteration=b.best_iteration)) * nue["horario_s"]
    mae = lambda p: float(np.mean(np.abs(p - nue["real_s"])))
    met = {
        "tramos": int(len(d)), "dias": int(d["fecha"].nunique()), "validacion_tramos": int(len(nue)),
        "mae_horario_s": round(mae(nue["horario_s"]), 2),
        "mae_tramo_s": round(mae(np.exp(nue["te_tramo_h"]) * nue["horario_s"]), 2),
        "mae_modelo_s": round(mae(pred), 2), "rondas": int(b.best_iteration or 300),
    }
    met["mejora_pct"] = round(100 * (1 - met["mae_modelo_s"] / met["mae_horario_s"]), 1)
    met["publicar"] = met["mae_modelo_s"] < met["mae_horario_s"]
    print(json.dumps(met, indent=1), file=sys.stderr)

    # Modelo final con todos los datos y la codificación completa.
    media = d["y"].mean()
    d, _ = con_codificacion(d)
    final = entrenar_lgb(d[CARACT].to_numpy(float), d["y"].to_numpy(), rondas=met["rondas"])
    arboles = arboles_planos(final)
    muestra = d[CARACT].to_numpy(float)[:300]
    dif = np.max(np.abs(predecir_planos(arboles, muestra) - final.predict(muestra)))
    assert dif < 1e-4, f"la exportación no coincide con LightGBM ({dif})"

    def tabla(col, minimo):
        g = d.groupby(col)["y"].agg(["sum", "count"])
        g = g[g["count"] >= minimo]
        return {k: round(float(v), 4) for k, v in ((g["sum"] + SUAVE * media) / (g["count"] + SUAVE)).items()}

    salida = {
        "version": datetime.now(BOGOTA).strftime("%Y-%m-%d %H:%M"), "caracteristicas": CARACT, "franja_h": FRANJA_H,
        "media": round(float(media), 5), "sistemas": sistemas, "festivos": fest, "metricas": met,
        "te": {"tramo": tabla("k_tramo", 3), "tramo_h": tabla("k_tramo_h", 3), "ruta_h": tabla("k_ruta_h", 5)},
        "arboles": arboles,
    }
    with gzip.open(a.salida, "wt") as f:
        json.dump(salida, f, separators=(",", ":"))
    json.dump(met, open(a.metricas, "w"))
    with open("notas.txt", "w") as f:
        f.write(f"Modelo de tiempos entrenado con {met['tramos']:,} tramos de {met['dias']} días. Error medio por tramo: "
                f"horario {met['mae_horario_s']} s → modelo {met['mae_modelo_s']} s ({met['mejora_pct']} % mejor). "
                "Lo usa el servidor de Rutas; no es una versión de la app.".replace(",", "."))
    print(f"modelo: {len(arboles)} árboles, {len(salida['te']['tramo'])} tramos conocidos", file=sys.stderr)


if __name__ == "__main__":
    main()
