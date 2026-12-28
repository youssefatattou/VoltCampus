"""Tests autonomes, sans base de données ni service externe."""

from datetime import UTC, datetime
import unittest

import httpx
import numpy as np

from main import app
from model import DAY, HORIZON, STEP_SECONDS, Point, examples, features, time_split, train


def series(n: int) -> tuple[Point, ...]:
    start = int(datetime(2026, 1, 5, tzinfo=UTC).timestamp() / STEP_SECONDS)
    return tuple(Point(start + i, 800 + i, 4, 22, 300) for i in range(n))


def as_payload(points: tuple[Point, ...]) -> dict:
    return {"samples": [
        dict(at=datetime.fromtimestamp(p.slot * STEP_SECONDS, UTC).isoformat(),
             powerW=p.power, occupied=p.occupied, temperature=p.temperature, lux=p.lux)
        for p in points
    ]}


class TemporalTests(unittest.TestCase):
    def test_next_hour_excludes_current_sample(self):
        pts = series(30)
        slots, x, y = examples(pts)
        self.assertEqual(len(slots), 30 - HORIZON)
        self.assertEqual(x[0, 0], 800)
        self.assertEqual(y[0], 806.5)
        self.assertEqual(y[-1], 823.5)

    def test_window_with_missing_measurement_is_discarded(self):
        pts = series(32)
        slots, _, _ = examples(pts[:14] + pts[15:])
        self.assertEqual(list(slots - pts[0].slot), [0, 1, 15, 16, 17, 18, 19])

    def test_no_lookahead_in_features_or_validation(self):
        pts = series(2 * DAY)
        np.testing.assert_allclose(features(pts)[:200], features(pts[:200]))
        slots, _, _ = examples(pts)
        learn, validate = time_split(slots)
        self.assertLess(slots[learn].max() + HORIZON, slots[validate].min())

    def test_after_an_outage_rolling_mean_uses_only_recent_data(self):
        pts = series(40)
        x = features(pts[:10] + pts[-1:])
        self.assertEqual(x[-1, 5], pts[-1].power)


class ApiTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.client = httpx.AsyncClient(transport=httpx.ASGITransport(app=app),
                                        base_url="http://test")

    async def asyncTearDown(self):
        await self.client.aclose()

    async def test_health(self):
        self.assertEqual((await self.client.get("/health")).status_code, 200)

    async def test_prediction_cache_and_error(self):
        train.cache_clear()
        # Une puissance constante implique une cible exacte sur le jeu de contrôle.
        pts = tuple(p._replace(power=1270.0) for p in series(2 * DAY))
        payload = as_payload(pts)
        output = await self.client.post("/predict", json=payload)
        self.assertEqual(output.status_code, 200)
        self.assertEqual(output.json(), dict(powerW=1270, maeW=0, trainingRows=2 * DAY - 13))
        payload["samples"][-1]["powerW"] = 3000.0
        payload["samples"].reverse()
        await self.client.post("/predict", json=payload)
        self.assertEqual(train.cache_info().hits, 1)
        payload["samples"][-1]["powerW"] = 3000.0
        await self.client.post("/predict", json=payload)
        self.assertEqual(train.cache_info().misses, 2)

    async def test_insufficient_duplicate_and_sparse_history(self):
        pts = series(4 * DAY)
        for data in (pts[:120], (pts[0],) * 600, pts[::2]):
            output = await self.client.post("/predict", json=as_payload(data))
            self.assertEqual(output.status_code, 422)
            self.assertIsInstance(output.json()["detail"], str)

    async def test_invalid_sensor_or_missing_offset(self):
        for field, value in (("occupied", 11), ("powerW", -1), ("lux", -1),
                             ("at", "2026-01-05T00:00:00")):
            payload = as_payload(series(1))
            payload["samples"][0][field] = value
            output = await self.client.post("/predict", json=payload)
            self.assertEqual(output.status_code, 422)
            self.assertEqual(output.json()["detail"][0]["loc"][-1], field)


if __name__ == "__main__":
    unittest.main()
