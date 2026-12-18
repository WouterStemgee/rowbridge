"""Turns raw console readings into the numbers a training app expects."""

from __future__ import annotations

import time
from dataclasses import dataclass
from typing import Callable

from rowerbridge.domyos import ConsoleReading

MAX_VALID_PACE = 65000  # QZ treats larger values as "no pace"


def watts_from_pace(pace_s_per_500m: float) -> float:
    """Concept2 power formula: watts = 2.8 * (metres per second) ** 3."""
    if pace_s_per_500m <= 0:
        return 0.0
    speed_m_per_s = 500.0 / pace_s_per_500m
    return 2.8 * speed_m_per_s ** 3


@dataclass(frozen=True)
class RowingState:
    stroke_rate_spm: float
    stroke_count: int
    distance_m: float
    pace_s_per_500m: int  # 0 when not rowing
    power_w: int
    energy_kcal: int
    heart_rate_bpm: int | None
    elapsed_s: int


class RowingSession:
    """Keeps elapsed time and distance across readings, like QZ does for this rower.

    The console's own distance field has an unconfirmed unit, so distance is
    integrated from pace instead. Power is estimated from pace because the
    console does not report it.
    """

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self._clock = clock
        self._started_at: float | None = None
        self._last_reading_at: float | None = None
        self._distance_m = 0.0

    def update(self, reading: ConsoleReading) -> RowingState:
        now = self._clock()
        pace = self._valid_pace(reading)
        if pace and self._started_at is None:
            self._started_at = now
        if pace and self._last_reading_at is not None:
            self._distance_m += (500.0 / pace) * (now - self._last_reading_at)
        self._last_reading_at = now

        return RowingState(
            stroke_rate_spm=reading.stroke_rate_spm,
            stroke_count=reading.stroke_count,
            distance_m=self._distance_m,
            pace_s_per_500m=pace,
            power_w=round(watts_from_pace(pace)),
            energy_kcal=reading.energy_kcal,
            heart_rate_bpm=reading.heart_rate_bpm or None,
            elapsed_s=int(now - self._started_at) if self._started_at is not None else 0,
        )

    @staticmethod
    def _valid_pace(reading: ConsoleReading) -> int:
        """Pace in s/500m while rowing, otherwise 0 (mirrors QZ's GetSpeedFromPacket)."""
        moving = reading.stroke_rate_spm > 0 and 0 < reading.pace_s_per_500m <= MAX_VALID_PACE
        return reading.pace_s_per_500m if moving else 0
