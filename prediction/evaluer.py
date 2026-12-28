"""Comparer la forêt et la persistance sur le même extrait simulé et la même période."""
import csv
import json
from pathlib import Path

import numpy as np
from sklearn.metrics import mean_absolute_error

from model import Point, examples, time_split, train


def evaluate(file: Path) -> dict:
    with file.open(encoding="utf-8") as source:
        history = tuple(Point(int(r["slot"]), float(r["power_w"]), float(r["occupied"]),
                              float(r["temperature"]), float(r["lux"])) for r in csv.DictReader(source))
    # L'extrait ne contient que des créneaux terminés.
    slots, values, target = examples(history)
    learn, test = time_split(slots)
    _, forest_mae, rows = train(history)
    persistence_mae = mean_absolute_error(target[test], values[test, 0])
    return {
        "creneaux": len(history), "exemples": rows, "apprentissage": int(learn.sum()),
        "exclus": int(np.sum(~(learn | test))), "validation": int(test.sum()),
        "mae_persistance_w": round(float(persistence_mae), 2),
        "mae_foret_w": round(forest_mae, 2),
        "reduction_erreur_pct": round(100 * (1 - forest_mae / persistence_mae), 2) if persistence_mae else None,
    }


if __name__ == "__main__":
    data = Path(__file__).resolve().parents[1] / "docs" / "echantillon.csv"
    print(json.dumps(evaluate(data), indent=2))
