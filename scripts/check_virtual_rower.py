"""Developer check: does MyWhoosh read the 'RowBridge' virtual rower? No rowing needed.

Starts the virtual rower, replays what an app does when it pairs (read the features,
request control), then sends a simulated steady row every second until Ctrl+C:
2:05 /500m at 24 strokes/min, which is about 179 W. Pair 'RowBridge' in MyWhoosh's
rowing mode; if it shows those numbers, the MyWhoosh side of the bridge works.

    uv run python scripts/check_virtual_rower.py
"""

import asyncio

from rowerbridge import ftms
from rowerbridge.cli import configure_logging
from rowerbridge.session import RowingState, watts_from_pace
from rowerbridge.virtual_rower import ADVERTISED_NAME, VirtualRower

PACE_S_PER_500M = 125
STROKE_RATE_SPM = 24


def steady_row(elapsed_s: int) -> RowingState:
    """What a rower holding a steady pace reports after elapsed_s seconds."""
    return RowingState(
        stroke_rate_spm=STROKE_RATE_SPM,
        stroke_count=elapsed_s * STROKE_RATE_SPM // 60,
        distance_m=elapsed_s * 500 / PACE_S_PER_500M,
        pace_s_per_500m=PACE_S_PER_500M,
        power_w=round(watts_from_pace(PACE_S_PER_500M)),
        energy_kcal=elapsed_s // 10,
        heart_rate_bpm=None,
        elapsed_s=elapsed_s,
    )


async def check_pairing_replies(rower: VirtualRower) -> None:
    server = rower._server  # reaching in on purpose: this plays the app's side
    print(f"advertising as {ADVERTISED_NAME}: {await server.is_advertising()}")
    print(f"feature read:        {bytes(server.read_request('2ACC')).hex(' ')}")
    server.write_request("2AD9", bytearray([ftms.REQUEST_CONTROL]))
    await asyncio.sleep(0.2)
    print(f"control point reply: {bytes(server.get_characteristic(ftms.CONTROL_POINT).value).hex(' ')}"
          "   (expect 80 00 01)")


async def send_steady_row(rower: VirtualRower) -> None:
    elapsed_s = 0
    while True:
        elapsed_s += 1
        rower.publish(ftms.encode_rower_data(steady_row(elapsed_s)))
        if elapsed_s % 10 == 0:
            await rower.readvertise()  # macOS silently stops advertising when a device connects
        app ="app connected" if await rower.has_app_connected() else "no app connected yet"
        print(f"\rsent {elapsed_s:4d} s of simulated rowing ({app})   ", end="", flush=True)
        await asyncio.sleep(1)


async def main() -> None:
    configure_logging(bless_details=False)
    rower = VirtualRower()
    await rower.start()
    try:
        await check_pairing_replies(rower)
        print(f"Sending a steady 2:05 /500m, {STROKE_RATE_SPM} spm, "
              f"{round(watts_from_pace(PACE_S_PER_500M))} W every second. Ctrl+C to stop.")
        await send_steady_row(rower)
    finally:
        await rower.stop()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\nStopped.")
