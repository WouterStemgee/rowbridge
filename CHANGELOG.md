# Changelog

## Unreleased

- New interface (Jetpack Compose, Material 3, light and dark): Row, Power and Help tabs, a live
  rower → phone → training app chain with the next step to take, large live numbers, calibration with
  a progress ring and a chart of the factor per resistance level, and a setup checklist that ticks
  itself off.
- App icon, and a live notification with a Stop button.
- Release builds are shrunk with R8 (about 2 MB).

## 0.1.0

First public release.

- Android app: bridges a Domyos 500B to apps that support Bluetooth FTMS rowers, tested with MyWhoosh.
- Reconnects to the rower and gets the console counting again after a drop; MyWhoosh reconnects
  by itself after a restart of the bridge.
- Power factor per resistance level, set by hand or calibrated from a heart rate strap.
- macOS Python prototype and the `rower_probe.py` tool.
