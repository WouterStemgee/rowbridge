"""The Mac advertising itself as a standard FTMS rower (the Mac acts as the peripheral)."""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from bleak.uuids import normalize_uuid_str
from bless import BlessServer, GATTAttributePermissions, GATTCharacteristicProperties
from CoreBluetooth import CBAdvertisementDataLocalNameKey, CBAdvertisementDataServiceUUIDsKey

from rowerbridge import ftms

# Kept to 10 characters or less: bless drops the service UUIDs from the advertisement
# for longer names, and MyWhoosh looks for the FTMS service UUID when it scans.
ADVERTISED_NAME = "RowBridge"

app_log = logging.getLogger("rowerbridge.app")

CHARACTERISTIC_NAMES = {
    ftms.FEATURE: "Fitness Machine Feature",
    ftms.ROWER_DATA: "Rower Data",
    ftms.CONTROL_POINT: "Control Point",
    ftms.STATUS: "Fitness Machine Status",
}


def _name_of(characteristic: Any) -> str:
    uuid = normalize_uuid_str(str(characteristic.uuid))
    return CHARACTERISTIC_NAMES.get(uuid, uuid)


class _FtmsServer(BlessServer):
    """bless looks characteristics up with uuid.UUID(), which rejects the short form
    ("2AD9") that macOS reports for Bluetooth SIG UUIDs. Normalise first."""

    def get_characteristic(self, uuid: str) -> Any:
        return super().get_characteristic(normalize_uuid_str(uuid))

    async def restart_advertising(self) -> None:
        """Advertise again from scratch. bless has no call for this, and start() would add the services twice."""
        delegate = self.peripheral_manager_delegate
        await delegate.stop_advertising()
        await delegate.start_advertising({
            CBAdvertisementDataLocalNameKey: self.name,
            CBAdvertisementDataServiceUUIDsKey: [service.obj.UUID() for service in self.services.values()],
        })


def _gatt_tree() -> dict:
    props, perms = GATTCharacteristicProperties, GATTAttributePermissions
    return {
        ftms.SERVICE: {
            # No fixed value: macOS would then answer reads itself, and we could not see
            # an app connect. Served from _on_read instead.
            ftms.FEATURE: {"Properties": props.read, "Permissions": perms.readable, "Value": None},
            ftms.ROWER_DATA: {"Properties": props.notify, "Permissions": perms.readable, "Value": None},
            ftms.CONTROL_POINT: {"Properties": props.write | props.indicate, "Permissions": perms.writeable,
                                 "Value": None},
            ftms.STATUS: {"Properties": props.notify, "Permissions": perms.readable, "Value": None},
        }
    }


class VirtualRower:
    """Advertises as 'RowBridge' and pushes Rower Data to the app that pairs with it."""

    def __init__(self) -> None:
        self._loop = asyncio.get_running_loop()
        self._server = _FtmsServer(name=ADVERTISED_NAME, loop=self._loop)
        self._server.read_request_func = self._on_read
        self._server.write_request_func = self._on_write

    async def start(self) -> None:
        await self._server.add_gatt(_gatt_tree())
        await self._server.start(prioritize_local_name=False)

    async def stop(self) -> None:
        await self._server.stop()

    async def has_app_connected(self) -> bool:
        return await self._server.is_connected()

    async def readvertise(self) -> None:
        """macOS stops advertising when any device connects to the Mac (an iPad on the same
        Apple ID does so for Continuity) but keeps reporting isAdvertising=True, and bless does
        not restart it. So restart unconditionally; the caller does this on a timer."""
        await self._server.restart_advertising()

    def publish(self, rower_data: bytes) -> None:
        self._notify(ftms.ROWER_DATA, rower_data)

    def _notify(self, char_uuid: str, value: bytes) -> None:
        self._server.get_characteristic(char_uuid).value = bytearray(value)
        self._server.update_value(ftms.SERVICE, char_uuid)

    def _on_read(self, characteristic: Any, **_kwargs: Any) -> bytearray:
        app_log.info("app read %s", _name_of(characteristic))
        if normalize_uuid_str(str(characteristic.uuid)) == ftms.FEATURE:
            return bytearray(ftms.FEATURE_VALUE)
        return characteristic.value

    def _on_write(self, characteristic: Any, value: Any, **_kwargs: Any) -> None:
        app_log.info("app wrote %s to %s", bytes(value).hex(" "), _name_of(characteristic))
        if normalize_uuid_str(str(characteristic.uuid)) != ftms.CONTROL_POINT:
            return
        response = ftms.control_point_response(bytes(value))
        if response is not None:
            # CoreBluetooth calls this from its own thread, before it acknowledges the write.
            # Send the indication afterwards, from the event loop.
            self._loop.call_soon_threadsafe(self._notify, ftms.CONTROL_POINT, response)
