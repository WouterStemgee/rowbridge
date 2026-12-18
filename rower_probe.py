#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.10"
# dependencies = ["bleak>=0.22"]
# ///
"""Find a Bluetooth rowing machine (e.g. Domyos 500B) and show what it sends.

Start rowing first: the 500B console is powered by your strokes and only
shows up over Bluetooth while it is awake. Close MyWhoosh, Kinomap, QZ and the
Decathlon app, because the rower accepts only one connection at a time.

Run it from Terminal or iTerm. macOS asks once to allow Bluetooth for that app;
if the script dies with "Abort trap" right after "Scanning", allow it under
System Settings > Privacy & Security > Bluetooth.

    uv run rower_probe.py                  # find the rower, show its services, stream live data
    uv run rower_probe.py --list           # only list nearby Bluetooth devices
    uv run rower_probe.py --csv row.csv    # also save every data packet to a CSV file
    uv run rower_probe.py --raw            # also print each packet as hex (for bug reports)
"""

from __future__ import annotations

import argparse
import asyncio
import csv
import sys
from contextlib import nullcontext
from datetime import datetime
from typing import Callable, TextIO

from bleak import BleakClient, BleakScanner
from bleak.backends.device import BLEDevice
from bleak.backends.scanner import AdvertisementData


def sig_uuid(short_uuid: int) -> str:
    """Expand a 16-bit Bluetooth SIG UUID to the 128-bit form bleak reports."""
    return f"0000{short_uuid:04x}-0000-1000-8000-00805f9b34fb"


FTMS_SERVICE = sig_uuid(0x1826)
FTMS_FEATURE = sig_uuid(0x2ACC)
ROWER_DATA = sig_uuid(0x2AD1)
HEART_RATE_SERVICE = sig_uuid(0x180D)
# Older Domyos consoles use this serial-over-BLE service instead of FTMS.
DOMYOS_SERIAL_SERVICE = "49535343-fe7d-4ae5-8fa9-9fafd205e455"

FTMS_DATA_TYPES = {
    sig_uuid(0x2AD1): "Rower Data",
    sig_uuid(0x2AD2): "Indoor Bike Data",
    sig_uuid(0x2ACD): "Treadmill Data",
    sig_uuid(0x2ACE): "Cross Trainer Data",
}

DEVICE_INFO_FIELDS = {
    sig_uuid(0x2A29): "Manufacturer",
    sig_uuid(0x2A24): "Model",
    sig_uuid(0x2A25): "Serial",
    sig_uuid(0x2A27): "Hardware",
    sig_uuid(0x2A26): "Firmware",
    sig_uuid(0x2A28): "Software",
}

# Bit positions from the FTMS spec, section 4.3.1 (Fitness Machine Feature).
MACHINE_FEATURES = [
    "average speed", "cadence", "total distance", "inclination", "elevation gain",
    "pace", "step count", "resistance level", "stride count", "expended energy",
    "heart rate", "metabolic equivalent", "elapsed time", "remaining time",
    "power", "force on belt", "user data retention",
]
TARGET_SETTINGS = [
    "speed", "inclination", "resistance", "power", "heart rate",
    "expended energy", "step number", "stride number", "distance",
    "training time", "2 HR zones", "3 HR zones", "5 HR zones",
    "indoor bike simulation", "wheel circumference", "spin down", "cadence",
]

# (byte count, signed)
U8, U16, S16, U24 = (1, False), (2, False), (2, True), (3, False)

# Rower Data fields in transmission order (FTMS spec, section 4.8).
# Each row: (flag bit, field name, byte layout, scale factor).
ROWER_DATA_FIELDS = [
    (0, "stroke_rate_spm", U8, 0.5),
    (0, "stroke_count", U16, 1),
    (1, "avg_stroke_rate_spm", U8, 0.5),
    (2, "distance_m", U24, 1),
    (3, "pace_s_per_500m", U16, 1),
    (4, "avg_pace_s_per_500m", U16, 1),
    (5, "power_w", S16, 1),
    (6, "avg_power_w", S16, 1),
    (7, "resistance", S16, 1),
    (8, "energy_kcal", U16, 1),
    (8, "energy_kcal_per_hour", U16, 1),
    (8, "energy_kcal_per_minute", U8, 1),
    (9, "heart_rate_bpm", U8, 1),
    (10, "metabolic_equivalent", U8, 0.1),
    (11, "elapsed_s", U16, 1),
    (12, "remaining_s", U16, 1),
]
ROWER_FIELD_NAMES = list(dict.fromkeys(name for _, name, _, _ in ROWER_DATA_FIELDS))

# Bit 0 ("More Data") is inverted: stroke rate and count are present when it is 0.
MORE_DATA_BIT = 0x0001


def parse_rower_data(payload: bytes) -> dict[str, float]:
    """Decode one FTMS Rower Data notification into named values."""
    present = int.from_bytes(payload[:2], "little") ^ MORE_DATA_BIT
    values: dict[str, float] = {}
    offset = 2
    for bit, name, (size, signed), scale in ROWER_DATA_FIELDS:
        if not present & (1 << bit):
            continue
        field_bytes = payload[offset:offset + size]
        if len(field_bytes) < size:
            raise ValueError(f"packet ends before field '{name}'")
        values[name] = int.from_bytes(field_bytes, "little", signed=signed) * scale
        offset += size
    return values


def set_bit_names(bitmask: int, names: list[str]) -> list[str]:
    return [name for bit, name in enumerate(names) if bitmask & (1 << bit)]


def describe_machine_features(payload: bytes) -> str:
    features = set_bit_names(int.from_bytes(payload[0:4], "little"), MACHINE_FEATURES)
    targets = set_bit_names(int.from_bytes(payload[4:8], "little"), TARGET_SETTINGS)
    return (f"  {'Reports:':22s}{', '.join(features) or 'nothing listed'}\n"
            f"  {'Apps can set:':22s}{', '.join(targets) or 'nothing (no app control)'}")


def format_pace(seconds: float) -> str:
    if seconds in (0, 0xFFFF):
        return "-:--"
    return f"{int(seconds) // 60}:{int(seconds) % 60:02d}"


SAMPLE_DISPLAY: list[tuple[str, Callable[[float], str]]] = [
    ("elapsed_s", lambda v: f"{int(v) // 60:02d}:{int(v) % 60:02d}"),
    ("stroke_rate_spm", lambda v: f"{v:4.1f} spm"),
    ("stroke_count", lambda v: f"{int(v)} strokes"),
    ("distance_m", lambda v: f"{int(v)} m"),
    ("pace_s_per_500m", lambda v: f"{format_pace(v)} /500m"),
    ("power_w", lambda v: f"{int(v)} W"),
    ("resistance", lambda v: f"res {int(v)}"),
    ("energy_kcal", lambda v: f"{int(v)} kcal"),
    ("heart_rate_bpm", lambda v: f"{int(v)} bpm"),
]


def format_sample(values: dict[str, float]) -> str:
    parts = [show(values[key]) for key, show in SAMPLE_DISPLAY if key in values]
    return " | ".join(parts) or "(packet without stroke data)"


def advertised_name(device: BLEDevice, adv: AdvertisementData) -> str:
    return adv.local_name or device.name or "(no name)"


def advertises_ftms(adv: AdvertisementData) -> bool:
    # FTMS machines may announce the service in the UUID list, the service data, or both.
    return FTMS_SERVICE in adv.service_uuids or FTMS_SERVICE in adv.service_data


def matches_filter(device: BLEDevice, adv: AdvertisementData, text: str) -> bool:
    text = text.lower()
    return text in advertised_name(device, adv).lower() or text in device.address.lower()


def looks_like_rower(device: BLEDevice, adv: AdvertisementData, name_filter: str | None) -> bool:
    if name_filter:
        return matches_filter(device, adv, name_filter)
    return advertises_ftms(adv) or "DOMYOS" in advertised_name(device, adv).upper()


def short_uuid(uuid: str) -> str:
    """Show Bluetooth SIG UUIDs as 0x1826; leave vendor-specific UUIDs whole."""
    return f"0x{uuid[4:8]}" if uuid == sig_uuid(int(uuid[4:8], 16)) else uuid


# Bluetooth company IDs that commonly show up nearby, to tell phones and watches apart.
KNOWN_COMPANIES = {0x004C: "Apple", 0x0087: "Garmin", 0x0006: "Microsoft", 0x0075: "Samsung", 0x00E0: "Google"}


def describe_advertisement(adv: AdvertisementData) -> str:
    makers = [KNOWN_COMPANIES.get(company, f"company 0x{company:04x}") for company in adv.manufacturer_data]
    services = [short_uuid(uuid) for uuid in sorted({*adv.service_uuids, *adv.service_data})]
    return ", ".join(makers + services)


async def scan(seconds: float) -> list[tuple[BLEDevice, AdvertisementData]]:
    print(f"Scanning for {seconds:.0f} s ...")
    found = await BleakScanner.discover(timeout=seconds, return_adv=True)
    return sorted(found.values(), key=lambda pair: pair[1].rssi, reverse=True)


def print_device_list(found: list[tuple[BLEDevice, AdvertisementData]]) -> None:
    for device, adv in found:
        tag = "FTMS" if advertises_ftms(adv) else "    "
        print(f"  {adv.rssi:4d} dBm  {tag}  {advertised_name(device, adv):20s}  {device.address}  "
              f"{describe_advertisement(adv)}")


def pick_rower(found: list[tuple[BLEDevice, AdvertisementData]],
               name_filter: str | None) -> BLEDevice | None:
    """Return the strongest-signal device that looks like a rower."""
    for device, adv in found:
        if looks_like_rower(device, adv, name_filter):
            return device
    return None


async def print_device_info(client: BleakClient) -> None:
    for uuid, label in DEVICE_INFO_FIELDS.items():
        if client.services.get_characteristic(uuid) is None:
            continue
        value = await client.read_gatt_char(uuid)
        print(f"  {label + ':':14s}{value.decode('utf-8', errors='replace').strip()}")


def print_gatt_table(client: BleakClient) -> None:
    for service in client.services:
        print(f"  service {service.uuid}  {service.description}")
        for char in service.characteristics:
            print(f"    char  {char.uuid}  {char.description}  [{', '.join(char.properties)}]")


async def print_protocol_summary(client: BleakClient, name: str) -> None:
    service_ids = {service.uuid for service in client.services}
    data_types = [label for uuid, label in FTMS_DATA_TYPES.items()
                  if client.services.get_characteristic(uuid) is not None]

    print(f"  FTMS service:         {'yes' if FTMS_SERVICE in service_ids else 'no'}")
    print(f"  FTMS data types:      {', '.join(data_types) or 'none'}")
    print(f"  Heart rate service:   {'yes' if HEART_RATE_SERVICE in service_ids else 'no'}")
    print(f"  Old Domyos protocol:  {'yes' if DOMYOS_SERIAL_SERVICE in service_ids else 'no'}")
    if client.services.get_characteristic(FTMS_FEATURE) is not None:
        print(describe_machine_features(await client.read_gatt_char(FTMS_FEATURE)))
    print(f"\n{protocol_verdict(data_types, service_ids, name)}")


def protocol_verdict(data_types: list[str], service_ids: set[str], name: str) -> str:
    """Explain in plain words which apps can read this rower directly."""
    if "Rower Data" in data_types:
        return (f"  -> Standard FTMS rower: MyWhoosh, Kinomap and EXR can read it directly as '{name}'.\n"
                "     If the live lines below never show watts (W), the rower does not send power over\n"
                "     Bluetooth, and MyWhoosh will show 0 W even though it is connected.")
    if DOMYOS_SERIAL_SERVICE in service_ids:
        return ("  -> Decathlon's own Domyos protocol, not standard FTMS rower data.\n"
                "     MyWhoosh can connect (for example to the heart-rate service) but gets no rowing data.\n"
                "     Fix: let QZ (qdomyos-zwift) connect to the rower; it reads the Domyos protocol and\n"
                "     offers MyWhoosh a standard virtual rower to pair with instead.")
    return "  -> No rowing data service recognised. Share the service list above to work out the protocol."


def make_csv_writer(handle: TextIO) -> csv.DictWriter:
    writer = csv.DictWriter(handle, fieldnames=["timestamp", *ROWER_FIELD_NAMES], restval="")
    writer.writeheader()
    return writer


async def stream_rower_data(client: BleakClient, seconds: float, show_raw: bool,
                            csv_writer: csv.DictWriter | None) -> None:
    def on_packet(_sender: object, payload: bytearray) -> None:
        if show_raw:
            print(f"  raw {payload.hex(' ')}")
        try:
            values = parse_rower_data(bytes(payload))
        except ValueError as error:
            print(f"  could not decode packet ({error}): {payload.hex(' ')}")
            return
        print(f"  {format_sample(values)}")
        if csv_writer:
            csv_writer.writerow({"timestamp": datetime.now().isoformat(timespec="milliseconds"), **values})

    await client.start_notify(ROWER_DATA, on_packet)
    print("Streaming rower data, keep rowing. Press Ctrl+C to stop.\n")
    if seconds > 0:
        await asyncio.sleep(seconds)
    else:
        await asyncio.Event().wait()  # runs until Ctrl+C


async def probe(args: argparse.Namespace) -> int:
    found = await scan(args.scan_seconds)
    if args.list:
        print_device_list(found)
        return 0

    rower = pick_rower(found, args.name)
    if rower is None:
        print("No rower found. Check that:")
        print("  - you keep rowing during the whole scan, so the console stays on;")
        print("  - no phone or tablet app (Decathlon, Kinomap, QZ) is connected to the rower;")
        print("  - the Mac is within a few metres of the console.")
        print("Nearby devices (connect to one with --name and part of its name or address):")
        print_device_list(found)
        return 1

    name = rower.name or rower.address
    print(f"Connecting to {name} ({rower.address}) ...")
    async with BleakClient(rower, timeout=20) as client:
        if not await inspect_rower(client, name):
            return 1
        await record(client, args)
    return 0


async def inspect_rower(client: BleakClient, name: str) -> bool:
    """Print what the rower exposes; return True if it streams FTMS Rower Data."""
    print("\nDevice information")
    await print_device_info(client)
    print("\nServices and characteristics")
    print_gatt_table(client)
    print("\nWhat this means")
    await print_protocol_summary(client, name)
    return client.services.get_characteristic(ROWER_DATA) is not None


async def record(client: BleakClient, args: argparse.Namespace) -> None:
    csv_file = open(args.csv, "w", newline="", encoding="utf-8") if args.csv else nullcontext()
    with csv_file as handle:
        if handle:
            print(f"\nSaving samples to {args.csv}")
        writer = make_csv_writer(handle) if handle else None
        print()
        await stream_rower_data(client, args.seconds, args.raw, writer)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--list", action="store_true", help="only list nearby Bluetooth devices")
    parser.add_argument("--name", help="connect to the device whose name or address contains this text")
    parser.add_argument("--scan-seconds", type=float, default=8, help="how long to scan (default 8)")
    parser.add_argument("--seconds", type=float, default=0, help="stop streaming after this many seconds (default: until Ctrl+C)")
    parser.add_argument("--csv", metavar="FILE", help="save every decoded packet to this CSV file")
    parser.add_argument("--raw", action="store_true", help="also print each packet as hex")
    return parser.parse_args()


def main() -> int:
    try:
        return asyncio.run(probe(parse_args()))
    except KeyboardInterrupt:
        print("\nStopped.")
        return 0


if __name__ == "__main__":
    sys.exit(main())
