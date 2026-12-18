"""Bluetooth Fitness Machine Service (FTMS) encoding for a rower.

Field layouts follow the FTMS 1.0 specification (Rower Data: section 4.8,
Fitness Machine Feature: 4.3, Control Point: 4.16). This is what MyWhoosh,
Kinomap and EXR read from a standard smart rower.
"""

from __future__ import annotations

from rowerbridge.session import RowingState


def sig_uuid(short_uuid: int) -> str:
    return f"0000{short_uuid:04x}-0000-1000-8000-00805f9b34fb"


SERVICE = sig_uuid(0x1826)
FEATURE = sig_uuid(0x2ACC)
ROWER_DATA = sig_uuid(0x2AD1)
CONTROL_POINT = sig_uuid(0x2AD9)
STATUS = sig_uuid(0x2ADA)

# Rower Data flag bits. Bit 0 ("More Data") is left at 0, which means
# "stroke rate and stroke count are included".
TOTAL_DISTANCE = 1 << 2
INSTANT_PACE = 1 << 3
INSTANT_POWER = 1 << 5
EXPENDED_ENERGY = 1 << 8
HEART_RATE = 1 << 9
ELAPSED_TIME = 1 << 11

ENERGY_PER_HOUR_UNKNOWN = 0xFFFF
ENERGY_PER_MINUTE_UNKNOWN = 0xFF

# Fitness Machine Feature bits: cadence, total distance, pace, expended energy,
# heart rate, elapsed time and power. No target settings: apps cannot change resistance.
MACHINE_FEATURE_BITS = (1, 2, 5, 9, 10, 12, 14)
FEATURE_VALUE = sum(1 << bit for bit in MACHINE_FEATURE_BITS).to_bytes(4, "little") + bytes(4)

# Control Point op codes the bridge accepts; anything else is answered "not supported".
REQUEST_CONTROL, RESET, START_OR_RESUME, STOP_OR_PAUSE = 0x00, 0x01, 0x07, 0x08
ACCEPTED_OP_CODES = {REQUEST_CONTROL, RESET, START_OR_RESUME, STOP_OR_PAUSE}
RESPONSE_CODE = 0x80
RESULT_SUCCESS, RESULT_NOT_SUPPORTED = 0x01, 0x02


def _u8(value: float) -> bytes:
    return min(max(round(value), 0), 0xFF).to_bytes(1, "little")


def _u16(value: float) -> bytes:
    return min(max(round(value), 0), 0xFFFF).to_bytes(2, "little")


def _s16(value: float) -> bytes:
    return min(max(round(value), -0x8000), 0x7FFF).to_bytes(2, "little", signed=True)


def _u24(value: float) -> bytes:
    return min(max(round(value), 0), 0xFFFFFF).to_bytes(3, "little")


def encode_rower_data(state: RowingState) -> bytes:
    """Build one Rower Data notification (at most 20 bytes, so it fits any BLE link)."""
    flags = TOTAL_DISTANCE | INSTANT_PACE | INSTANT_POWER | EXPENDED_ENERGY | ELAPSED_TIME
    heart_rate = b""
    if state.heart_rate_bpm:
        flags |= HEART_RATE
        heart_rate = _u8(state.heart_rate_bpm)

    return b"".join([
        _u16(flags),
        _u8(state.stroke_rate_spm * 2),  # resolution 0.5 strokes/min
        _u16(state.stroke_count),
        _u24(state.distance_m),
        _u16(state.pace_s_per_500m),
        _s16(state.power_w),
        _u16(state.energy_kcal),
        _u16(ENERGY_PER_HOUR_UNKNOWN),
        _u8(ENERGY_PER_MINUTE_UNKNOWN),
        heart_rate,
        _u16(state.elapsed_s),
    ])


def control_point_response(request: bytes) -> bytes | None:
    """Answer a Control Point write; None if the write was empty."""
    if not request:
        return None
    op_code = request[0]
    result = RESULT_SUCCESS if op_code in ACCEPTED_OP_CODES else RESULT_NOT_SUPPORTED
    return bytes([RESPONSE_CODE, op_code, result])
