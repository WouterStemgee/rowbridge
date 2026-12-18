"""Decathlon Domyos console protocol, as spoken by the Domyos 500B rower.

Ported from QZ (qdomyos-zwift), src/devices/domyosrower/domyosrower.cpp.
The console exposes a serial-over-BLE service: commands go to the write
characteristic and status frames come back as notifications. The console only
sends a status frame in reply to a poll, so the reader polls every 300 ms.
"""

from __future__ import annotations

from dataclasses import dataclass

SERVICE = "49535343-fe7d-4ae5-8fa9-9fafd205e455"
WRITE_CHAR = "49535343-8841-43f4-a8d4-ecbe34729bb3"
NOTIFY_CHAR = "49535343-1e4d-4bd9-ba61-23c647249616"
ADVERTISED_NAME_PREFIX = "DOMYOS-ROW"

FRAME_START = 0xF0
STATUS_FRAME_LENGTH = 26

POLL = bytes.fromhex("f0ac9c")

# QZ's btinit_changyow(startTape=False), one BLE write per entry, in order.
# The bool says whether QZ waits for the console's reply before the next write.
# Long commands are split over two writes because BLE writes carry 20 bytes by default.
# The last command is sent without its 3-byte tail exactly as QZ does when it does not
# start a workout ("start tape"); QZ is known to work with that.
INIT_WRITES: list[tuple[bytes, bool]] = [
    (bytes.fromhex("f0c801b9"), True),
    (bytes.fromhex("f0c9b9"), True),
    (bytes.fromhex("f0a393"), True),
    (bytes.fromhex("f0a494"), True),
    (bytes.fromhex("f0a595"), True),
    (bytes.fromhex("f0ab9b"), True),
    (bytes.fromhex("f0c403b7"), True),
    (bytes.fromhex("f0adffffffffffffffffffffffffffffffff01ff"), False),
    (bytes.fromhex("ffff8b"), True),  # turns on the console's Bluetooth icon
    (bytes.fromhex("f0cb020008ffffffffffffffffffffffffff0100"), False),
    (bytes.fromhex("0001ffffffffb6"), True),  # shows the Bluetooth word on the console
    (bytes.fromhex("f0adffff0005ffffffffffffff0000ffffff01ff"), False),
]


def checksum(data: bytes) -> int:
    """Domyos commands end with the low byte of the sum of all bytes before it."""
    return sum(data) & 0xFF


@dataclass(frozen=True)
class ConsoleReading:
    """One status frame, decoded with QZ's byte offsets (all values big-endian)."""

    stroke_count: int
    pace_s_per_500m: int  # 0 when not rowing
    stroke_rate_spm: int
    energy_kcal: int
    console_distance: float  # bytes 12-13 / 10; unit still to be confirmed against the console display
    resistance: int
    heart_rate_bpm: int


def parse_status_frame(frame: bytes) -> ConsoleReading:
    if len(frame) != STATUS_FRAME_LENGTH:
        raise ValueError(f"status frame must be {STATUS_FRAME_LENGTH} bytes, got {len(frame)}")
    return ConsoleReading(
        stroke_count=int.from_bytes(frame[2:4], "big"),
        pace_s_per_500m=int.from_bytes(frame[6:8], "big"),
        stroke_rate_spm=frame[9],
        energy_kcal=int.from_bytes(frame[10:12], "big"),
        console_distance=int.from_bytes(frame[12:14], "big") / 10,
        resistance=frame[14],
        heart_rate_bpm=frame[18],
    )


class FrameAssembler:
    """Rebuilds status frames in case the console splits them over several notifications."""

    def __init__(self) -> None:
        self._buffer = bytearray()

    def feed(self, chunk: bytes) -> bytes | None:
        """Add a notification; return a complete status frame when one is ready."""
        if chunk[:1] == bytes([FRAME_START]):
            self._buffer = bytearray(chunk)
        else:
            self._buffer += chunk
        if len(self._buffer) != STATUS_FRAME_LENGTH:
            return None
        frame = bytes(self._buffer)
        self._buffer.clear()
        return frame
