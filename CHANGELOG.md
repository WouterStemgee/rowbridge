# Changelog

## 0.2.0

- New interface (Jetpack Compose, Material 3, light and dark): Row, Power and Help tabs, a live
  rower → phone → training app chain with the next step to take, large live numbers, calibration with
  a progress ring and a chart of the factor per resistance level, and a setup checklist that ticks
  itself off.
- App icon, and a live notification with a Stop button.
- No longer crashes when Bluetooth is switched off while the bridge looks for the rower or the strap;
  it says so and tries again.
- Experimental: set the console's resistance from the Row screen (QZ's Domyos command, not yet
  confirmed on a 500B). The virtual rower now accepts FTMS resistance and power targets: a resistance
  target sets the console's level, a power target is shown as a goal. Every command a training app
  sends is logged raw, and the last one is shown on the Help tab.
- Release builds are shrunk with R8 (about 2 MB).
- Build: Android Gradle Plugin 9.5 (built-in Kotlin), Gradle 9.9, Kotlin 2.5, Compose BOM 2026.12,
  compiled against Android API 37.1.

Installs over 0.1.0 (same signing key); settings and calibration are kept.

## 0.1.0

First public release.

- Android app: bridges a Domyos 500B to apps that support Bluetooth FTMS rowers, tested with MyWhoosh.
- Reconnects to the rower and gets the console counting again after a drop; MyWhoosh reconnects
  by itself after a restart of the bridge.
- Power factor per resistance level, set by hand or calibrated from a heart rate strap.
- macOS Python prototype and the `rower_probe.py` tool.
