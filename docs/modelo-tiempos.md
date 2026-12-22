# Modelo de tiempos

Corrige los minutos de llegada, el avance de los buses sin GPS y el ritmo con que la app mueve cada bus entre reportes.

## Cómo funciona

1. **Historial** (`.github/workflows/historial.yml`, `scripts/ml/recolectar.py`): cuatro turnos al día de casi 6 h leen
   cada 20 s el GPS abierto de TransMilenio. Cuando un bus pasa una parada (el número de la parada a la que va sube),
   se guarda la hora del paso. Los archivos quedan en la versión `historial` (se borran a los 75 días). Los días ya cerrados se juntan en un
   solo archivo (`scripts/ml/unir.py`) para no llegar al máximo de 1.000 archivos; si la versión ya está llena, se lanza
   a mano el flujo "Unir historial". Solo corre un turno a la vez.
2. **Entrenamiento** (`.github/workflows/modelo.yml`, `scripts/ml/entrenar.py`), a diario a las 5 a. m.:
   - arma los tramos entre paradas seguidas y compara lo que tardó el bus con el horario publicado (razón);
   - le suma la hora, el día, si es festivo (biblioteca `holidays`), la lluvia (Open-Meteo, sin llave) y cómo suele
     ir ese tramo, esa ruta y esa franja de 2 h (codificación fuera de pliegue);
   - entrena LightGBM con los días viejos y lo mide con los últimos (como se usa: prediciendo lo que viene);
   - **solo publica en la versión `modelo` si se equivoca menos que el horario**. Las cifras quedan en las notas.
3. **Servidor** (`src/server/modelo.ts`): baja el modelo cada 6 h y evalúa los árboles en TypeScript (mismo resultado
   que Python, comprobado). Lo usan las llegadas en vivo (`stopDetail`), los buses ubicados por horario cuando el GPS
   se cae (`estimados`) y el ritmo esperado de cada bus (`expectedKmh` en `/api/vehicles`). Sin modelo, todo sigue con
   el horario como antes.

## Qué esperar

Con unos 3 a 7 días de historial ya entrena; mejora con cada semana (festivos, lluvias, temporadas). En una prueba con
datos simulados, el error por tramo bajó de 27 s (horario) a 15 s. Con datos reales la cifra sale en las notas de la
versión `modelo`.

## Entrenar a mano

```bash
pip install -r scripts/ml/requirements.txt
gh release download historial -D pasos && gh release download red -p red.json.gz
python3 scripts/ml/entrenar.py pasos red.json.gz modelo.json.gz
```

O desde GitHub: Actions › «Modelo de tiempos» › Run workflow.
