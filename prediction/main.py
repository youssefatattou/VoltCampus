"""API interne de prévision pour le bâtiment universitaire."""

from fastapi import FastAPI, HTTPException
from pydantic import AwareDatetime, BaseModel, ConfigDict, Field

from model import DAY, STEP_SECONDS, InsufficientHistory, Point, forecast

app = FastAPI(title="Campus énergie · Prévision", version="1.0.0")


class Sample(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    at: AwareDatetime
    powerW: float = Field(ge=0, le=1_000_000)
    occupied: float = Field(ge=0, le=10)
    temperature: float = Field(ge=-50, le=100)
    lux: float = Field(ge=0, le=250_000)


class Request(BaseModel):
    samples: list[Sample] = Field(min_length=1, max_length=31 * DAY)


class Prediction(BaseModel):
    powerW: float
    maeW: float
    trainingRows: int


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}


@app.post("/predict", response_model=Prediction)
def predict(payload: Request) -> Prediction:
    """Prévoit la puissance moyenne des 12 créneaux suivant la dernière mesure."""
    points: dict[int, Point] = {}
    for m in sorted(payload.samples, key=lambda m: m.at):
        slot = int(m.at.timestamp() // STEP_SECONDS)
        points[slot] = Point(slot, m.powerW, m.occupied, m.temperature, m.lux)
    try:
        power, mae, count = forecast(tuple(points.values()))
    except InsufficientHistory as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    return Prediction(powerW=round(power, 2), maeW=round(mae, 2), trainingRows=count)
