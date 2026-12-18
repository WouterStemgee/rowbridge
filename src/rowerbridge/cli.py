"""rower-bridge: read the Domyos rower and re-broadcast it as a standard FTMS rower.

Start rowing and switch the console's Bluetooth on (pull the handle, press OK),
then run `uv run rower-bridge`. In MyWhoosh on your iPad/iPhone/Apple TV, start a
rowing session and pair the rower called "RowBridge" (not the Domyos one).
"""

from __future__ import annotations

import argparse
import asyncio
import logging
import sys

from bleak.exc import BleakError

from rowerbridge import domyos, ftms
from rowerbridge.console import DomyosConsole, find_console
from rowerbridge.session import RowingSession, RowingState
from rowerbridge.virtual_rower import ADVERTISED_NAME, VirtualRower

RECONNECT_DELAY_S = 2
APP_CHECK_INTERVAL_S = 2
READVERTISE_INTERVAL_S = 10


def format_pace(seconds: int) -> str:
    return f"{seconds // 60}:{seconds % 60:02d}" if seconds else "-:--"


def format_status(state: RowingState, reading: domyos.ConsoleReading) -> str:
    minutes, seconds = divmod(state.elapsed_s, 60)
    heart_rate = f" | {state.heart_rate_bpm} bpm" if state.heart_rate_bpm else ""
    return (f"{minutes:02d}:{seconds:02d} | {state.stroke_rate_spm:.0f} spm | {state.stroke_count} strokes | "
            f"{state.distance_m:.0f} m | {format_pace(state.pace_s_per_500m)} /500m | {state.power_w} W | "
            f"{state.energy_kcal} kcal{heart_rate} | console distance {reading.console_distance:g}")


class Bridge:
    """Decodes each console frame, updates the session and publishes it to the app."""

    def __init__(self, virtual_rower: VirtualRower, show_raw: bool) -> None:
        self._virtual_rower = virtual_rower
        self._session = RowingSession()
        self._show_raw = show_raw

    def on_frame(self, frame: bytes) -> None:
        reading = domyos.parse_status_frame(frame)
        state = self._session.update(reading)
        self._virtual_rower.publish(ftms.encode_rower_data(state))
        if self._show_raw:
            print(f"raw {frame.hex(' ')}")
        print(f"\r{format_status(state, reading)}   ", end="\n" if self._show_raw else "", flush=True)


async def report_app_connection(virtual_rower: VirtualRower) -> None:
    connected = False
    while True:
        now_connected = await virtual_rower.has_app_connected()
        if now_connected != connected:
            print(f"\n[app {'connected to' if now_connected else 'disconnected from'} {ADVERTISED_NAME}]")
            connected = now_connected
        await asyncio.sleep(APP_CHECK_INTERVAL_S)


async def keep_advertising(virtual_rower: VirtualRower) -> None:
    while True:
        await asyncio.sleep(READVERTISE_INTERVAL_S)
        await virtual_rower.readvertise()


async def keep_console_connected(bridge: Bridge, name_prefix: str, scan_seconds: float) -> None:
    while True:
        print(f"Looking for the rower ({name_prefix}...). Keep rowing with the console's Bluetooth on.")
        device = await find_console(name_prefix, scan_seconds)
        if device is None:
            continue
        print(f"Connected to {device.name or device.address}. Row and watch the numbers below.")
        try:
            await DomyosConsole(device, bridge.on_frame).run()
        except (BleakError, TimeoutError) as error:
            print(f"\nLost the rower ({error or type(error).__name__}).")
        print(f"\nRower disconnected. Reconnecting in {RECONNECT_DELAY_S} s ...")
        await asyncio.sleep(RECONNECT_DELAY_S)


async def run(args: argparse.Namespace) -> None:
    virtual_rower = VirtualRower()
    await virtual_rower.start()
    print(f"Advertising as '{ADVERTISED_NAME}'. In MyWhoosh, start a rowing session and pair '{ADVERTISED_NAME}'.")
    bridge = Bridge(virtual_rower, args.raw)
    try:
        await asyncio.gather(
            report_app_connection(virtual_rower),
            keep_advertising(virtual_rower),
            keep_console_connected(bridge, args.rower_name, args.scan_seconds),
        )
    finally:
        await virtual_rower.stop()


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--rower-name", default=domyos.ADVERTISED_NAME_PREFIX,
                        help=f"start of the rower's Bluetooth name (default {domyos.ADVERTISED_NAME_PREFIX})")
    parser.add_argument("--scan-seconds", type=float, default=10, help="how long each scan for the rower lasts")
    parser.add_argument("--raw", action="store_true", help="also print every console frame as hex")
    parser.add_argument("--ble-log", action="store_true",
                        help="also log bless's own Bluetooth details (subscriptions, advertising)")
    return parser.parse_args()


def configure_logging(bless_details: bool) -> None:
    """Always show what the app reads and writes; bless's DEBUG log adds subscriptions."""
    logging.basicConfig(format="\n[ble] %(message)s")
    logging.getLogger("rowerbridge.app").setLevel(logging.INFO)
    if bless_details:
        logging.getLogger("bless").setLevel(logging.DEBUG)


def main() -> int:
    args = parse_args()
    configure_logging(bless_details=args.ble_log)
    try:
        asyncio.run(run(args))
    except KeyboardInterrupt:
        print("\nStopped.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
