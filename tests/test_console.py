"""Drive DomyosConsole against a fake console instead of real Bluetooth."""

import asyncio

from rowerbridge import console, domyos
from tests.test_domyos import status_frame

FRAME = status_frame(strokes=5, pace=125, spm=24)


class FakeConsoleClient:
    """Answers polls with a status frame and drops the link after a few polls."""

    polls_before_disconnect = 3

    def __init__(self, _device, disconnected_callback):
        self._disconnected_callback = disconnected_callback
        self._notify = None
        self.writes: list[bytes] = []
        FakeConsoleClient.last = self

    async def __aenter__(self):
        return self

    async def __aexit__(self, *_exc):
        return False

    async def start_notify(self, _char, callback):
        self._notify = callback

    async def write_gatt_char(self, _char, data, response):
        self.writes.append(bytes(data))
        if data == domyos.POLL:
            self._notify(None, bytearray(FRAME[:20]))  # split, as a small BLE link would
            self._notify(None, bytearray(FRAME[20:]))
            if self.writes.count(domyos.POLL) == self.polls_before_disconnect:
                self._disconnected_callback(self)


def test_console_runs_qz_start_up_then_polls_until_disconnect(monkeypatch):
    monkeypatch.setattr(console, "BleakClient", FakeConsoleClient)
    monkeypatch.setattr(console, "POLL_INTERVAL_S", 0)
    monkeypatch.setattr(console, "REPLY_TIMEOUT_S", 0.01)
    frames: list[bytes] = []

    asyncio.run(console.DomyosConsole(device=None, on_frame=frames.append).run())

    writes = FakeConsoleClient.last.writes
    init_count = len(domyos.INIT_WRITES)
    assert writes[:init_count] == [command for command, _ in domyos.INIT_WRITES]
    assert writes[init_count:] == [domyos.POLL] * FakeConsoleClient.polls_before_disconnect
    assert frames == [FRAME] * FakeConsoleClient.polls_before_disconnect
