"""Estimation de la puissance moyenne du bâtiment pour les 12 prochains créneaux."""

from datetime import datetime
from functools import lru_cache
import os
import threading
from typing import NamedTuple
from zoneinfo import ZoneInfo

import numpy as np
from numpy.lib.stride_tricks import sliding_window_view
from sklearn.ensemble import RandomForestRegressor
from sklearn.metrics import mean_absolute_error

STEP_SECONDS = 300
HORIZON = 12
DAY = 24 * HORIZON
LOCAL_TIME = ZoneInfo(os.getenv("CAMPUS_TZ", "Europe/Paris"))


class Point(NamedTuple):
    slot: int  # Numéro de créneau de 5 minutes depuis l'époque Unix.
    power: float
    occupied: float
    temperature: float
    lux: float


class InsufficientHistory(ValueError):
    """Les mesures ne permettent pas d'apprendre et de valider le modèle."""


def features(points: tuple[Point, ...]) -> np.ndarray:
    """Les variables de la ligne t ne dépendent que de données connues à t."""
    slots, power, occupied, temperature, lux = np.asarray(points, dtype=float).T
    local = [datetime.fromtimestamp(p.slot * STEP_SECONDS, LOCAL_TIME) for p in points]
    hour = np.array([d.hour + d.minute / 60 for d in local]) * (2 * np.pi / 24)
    weekday = np.array([d.weekday() for d in local])

    # En cas d'interruption, le calcul n'inclut que les mesures présentes
    # dans la durée demandée. Aucun remplissage avec une valeur future.
    def trailing(values: np.ndarray, length: int) -> np.ndarray:
        start = np.searchsorted(slots, slots - length + 1)
        end = np.arange(1, len(values) + 1)
        total = np.r_[0, np.cumsum(values)]
        return (total[end] - total[start]) / (end - start)

    return np.column_stack((
        power, occupied, temperature, lux,
        trailing(power, 3), trailing(power, HORIZON), trailing(occupied, HORIZON),
        np.sin(hour), np.cos(hour), weekday, weekday >= 5,
    ))


def examples(history: tuple[Point, ...]) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Cible à t = moyenne des observations de t+1 à t+12, sans trou."""
    slots = np.array([p.slot for p in history])
    power = np.array([p.power for p in history])
    valid = (slots[HORIZON:] - slots[:-HORIZON]) == HORIZON
    target = sliding_window_view(power[1:], HORIZON).mean(axis=1)
    return slots[:-HORIZON][valid], features(history)[:-HORIZON][valid], target[valid]


def time_split(slots: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    # Les cibles d'apprentissage s'arrêtent AVANT la première observation
    # de validation, même si les horizons de deux lignes successives se recoupent.
    cutoff = slots[4 * len(slots) // 5]
    return slots + HORIZON < cutoff, slots >= cutoff


@lru_cache(maxsize=1)
def train(history: tuple[Point, ...]) -> tuple[RandomForestRegressor, float, int]:
    slots, x, y = examples(history)
    if len(slots) < DAY:
        raise InsufficientHistory("Il faut au moins 288 fenêtres complètes d'une heure.")

    learn, validate = time_split(slots)
    model = RandomForestRegressor(
        n_estimators=64, max_depth=13, min_samples_leaf=3,
        max_features=0.8, random_state=42, n_jobs=1,
    )
    model.fit(x[learn], y[learn])
    mae = mean_absolute_error(y[validate], model.predict(x[validate]))
    # Repartir de zéro sur l'ensemble des cibles disponibles après évaluation.
    model.fit(x, y)
    return model, float(mae), len(y)


_training_lock = threading.Lock()


def forecast(points: tuple[Point, ...]) -> tuple[float, float, int]:
    """Prend des créneaux triés, uniques. Le dernier est encore en cours."""
    if len(points) < 2 * DAY:
        raise InsufficientHistory("Il faut au moins 576 créneaux distincts de 5 minutes (48 h).")

    # Pas de double apprentissage en cas de requêtes simultanées. Tant que
    # seuls les capteurs du créneau courant changent, la forêt reste identique.
    with _training_lock:
        model, mae, rows = train(points[:-1])
    current = features(points[-HORIZON:])[-1:]
    return float(model.predict(current)[0]), mae, rows
