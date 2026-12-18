"""Bluetooth link to the Domyos rower console (the Mac acts as the central)."""

from __future__ import annotations

import asyncio
from typing import Callable

from bleak import BleakClient, BleakScanner
from bleak.backends.device import BLEDevice
from bleak.backends.scanner import AdvertisementData

from rowerbridge import domyos

POLL_INTERVAL_S = 0.3
REPLY_TIMEOUT_S = 0.3


async def find_console(name_prefix: str, timeout_s: float) -> BLEDevice | None:
    """Scan for a rower whose Bluetooth name starts with name_prefix (case-insensitive)."""
    prefix = name_prefix.upper()

    def is_console(device: BLEDevice, adv: AdvertisementData) -> bool:
        return (adv.local_name or device.name or "").upper().startswith(prefix)

    return await BleakScanner.find_device_by_filter(is_console, timeout=timeout_s)


class DomyosConsole:
    """Runs QZ's start-up sequence, then polls the console and hands each status frame on."""

    def __init__(self, device: BLEDevice, on_frame: Callable[[bytes], None]) -> None:
        self._device = device
        self._on_frame = on_frame
        self._assembler = domyos.FrameAssembler()
        self._reply = asyncio.Event()
        self._disconnected = asyncio.Event()

    async def run(self) -> None:
        """Stay connected and polling until the console disconnects."""
        async with BleakClient(self._device, disconnected_callback=self._on_disconnect) as client:
            await client.start_notify(domyos.NOTIFY_CHAR, self._on_notification)
            for command, wait_for_reply in domyos.INIT_WRITES:
                await self._send(client, command, wait_for_reply)
            while not self._disconnected.is_set():
                await self._send(client, domyos.POLL, wait_for_reply=True)
                await asyncio.sleep(POLL_INTERVAL_S)

    async def _send(self, client: BleakClient, command: bytes, wait_for_reply: bool) -> None:
        self._reply.clear()
        await client.write_gatt_char(domyos.WRITE_CHAR, command, response=True)
        if wait_for_reply:
            try:
                await asyncio.wait_for(self._reply.wait(), REPLY_TIMEOUT_S)
            except asyncio.TimeoutError:
                pass  # QZ carries on after a missed reply as well

    def _on_notification(self, _sender: object, chunk: bytearray) -> None:
        self._reply.set()
        frame = self._assembler.feed(bytes(chunk))
        if frame is not None:
            self._on_frame(frame)

    def _on_disconnect(self, _client: BleakClient) -> None:
        self._disconnected.set()
