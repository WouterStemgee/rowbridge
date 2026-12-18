import pytest

from rowerbridge.domyos import ConsoleReading
from rowerbridge.session import RowingSession, watts_from_pace


class FakeClock:
    def __init__(self) -> None:
        self.now = 100.0

    def __call__(self) -> float:
        return self.now


def reading(pace: int, spm: int, strokes: int = 0) -> ConsoleReading:
    return ConsoleReading(stroke_count=strokes, pace_s_per_500m=pace, stroke_rate_spm=spm,
                          energy_kcal=0, console_distance=0, resistance=1, heart_rate_bpm=0)


def test_two_minute_split_is_about_203_watts():
    # Concept2 publishes 2:00/500m as 203 W.
    assert watts_from_pace(120) == pytest.approx(202.5, abs=0.5)
    assert watts_from_pace(0) == 0


def test_idle_console_reports_nothing_moving():
    state = RowingSession(FakeClock()).update(reading(pace=0, spm=0))
    assert (state.pace_s_per_500m, state.power_w, state.distance_m, state.elapsed_s) == (0, 0, 0, 0)
    assert state.heart_rate_bpm is None


def test_pace_without_strokes_is_ignored():
    state = RowingSession(FakeClock()).update(reading(pace=125, spm=0))
    assert state.pace_s_per_500m == 0


def test_distance_and_time_accumulate_while_rowing():
    clock = FakeClock()
    session = RowingSession(clock)
    session.update(reading(pace=125, spm=24))
    clock.now += 10
    state = session.update(reading(pace=125, spm=24))
    assert state.distance_m == pytest.approx(40.0)  # 4 m/s for 10 s
    assert state.elapsed_s == 10
    assert state.power_w == round(watts_from_pace(125))


def test_distance_stops_growing_when_rowing_stops():
    clock = FakeClock()
    session = RowingSession(clock)
    session.update(reading(pace=125, spm=24))
    clock.now += 10
    session.update(reading(pace=125, spm=24))
    clock.now += 10
    state = session.update(reading(pace=0, spm=0))
    assert state.distance_m == pytest.approx(40.0)
