# RowBridge

[![CI](https://github.com/WouterStemgee/rowbridge/actions/workflows/ci.yml/badge.svg)](https://github.com/WouterStemgee/rowbridge/actions/workflows/ci.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

Row in **MyWhoosh** on a **Decathlon Domyos 500B** rower.

The Domyos 500B only speaks Decathlon's own Bluetooth protocol. MyWhoosh finds it but shows 0 W
and no strokes. RowBridge is an Android app that reads the rower with Decathlon's protocol and
passes the data on as a standard Bluetooth fitness machine (FTMS) rower, which MyWhoosh understands.

```
Domyos 500B  --Domyos protocol-->  Android phone (RowBridge)  --FTMS rower-->  MyWhoosh (iPad, iPhone, Apple TV, ...)
```

Tested with a Domyos 500B, a Google Pixel 8 Pro (Android 17) and MyWhoosh on an iPad. Other apps
that support FTMS rowers (Kinomap, EXR, ...) should work the same way, but
have not been tested yet: reports are welcome.

<p align="center">
  <img src="docs/screenshots/row.png" width="300" alt="The Row screen: rower, phone and training app connection chain, a next-step hint, power, pace and other live numbers">
  &nbsp;&nbsp;
  <img src="docs/screenshots/help.png" width="300" alt="The Help screen: a setup checklist that ticks itself off, and troubleshooting">
</p>

> Not affiliated with or endorsed by Decathlon, Domyos, MyWhoosh or Wahoo. Product names are
> trademarks of their owners.

## What it does

- **Live rowing data** to MyWhoosh: stroke rate, strokes, distance, pace, power, calories and time.
- **Survives drops and restarts.** The rower falls asleep when you stop rowing and the phone
  reconnects when you row again. If the connection drops mid-workout, the console stops counting;
  RowBridge notices and gets it counting again. MyWhoosh reconnects by itself after a restart of
  the bridge, and keeps getting the session totals while the rower is asleep.
- **Realistic power.** The console's own watts are very low (see [below](#power)). RowBridge can
  calibrate them per resistance level from your heart rate strap, or you can set a factor by hand.
- **Tells you what to do next.** The Row screen shows the rower → phone → training app chain and the
  one step still missing, such as waking the rower or pairing your phone in the app.
- **Resistance from the phone (experimental).** Change the console's level with − and + on the Row
  screen. Training apps can send resistance and power targets: a resistance target sets the console's
  level, and a power target shows as a goal next to your power. Which targets MyWhoosh sends to a
  rower is still being tested; the Help tab shows the last command it sent.
- **Readable from the seat:** large power and pace, plus stroke rate, time, distance, strokes,
  calories and heart rate. Light and dark mode.
- **Runs with the screen off** as a foreground service, with a live notification and a Stop button.
- **Leaves the console alone:** its display keeps showing its own numbers. Starting and stopping a
  workout on the console from the app is optional.

## Requirements

- A Domyos 500B rower. Other Domyos rowers that advertise as `Domyos-ROW-xxxx` may work too.
- An Android phone with Android 13 or later and Bluetooth LE advertising (almost all recent phones).
- MyWhoosh (or another FTMS app) on a **different** device than the phone running RowBridge.

## Install

Download `rowbridge-<version>.apk` from the [latest release](https://github.com/WouterStemgee/rowbridge/releases/latest)
and open it on the phone (allow installing from your browser or file manager when Android asks).
Or [build it yourself](#development).

RowBridge is not on the Play Store, so Android may warn about installing it. Android only updates
an app signed with the same key: if you installed a build you made yourself, uninstall it first.

Releases are signed with the RowBridge release key. To check a download:
`apksigner verify --print-certs rowbridge-<version>.apk` should show the SHA-256 digest
`c29902674c8ff109ea8ef73d5b11e7e74fc71f7e6fd51d16eef04083c6b331ea`.

## Use

1. Start rowing and turn the console's Bluetooth on: pull the handle to open the menu, then press OK.
2. Close other apps that connect to the rower (Decathlon, Kinomap, QZ): the console accepts only one.
3. Open RowBridge and allow Bluetooth (and notifications) when asked. The bridge starts by itself and
   shows "Connected to the rower".
4. In MyWhoosh, start a rowing session and pair the rower with **your phone's Bluetooth name**
   (for example "Pixel 8 Pro"), not the Domyos one. Accept the "Pair" request on the tablet: it lets
   MyWhoosh reconnect by itself later.
5. Pair your heart rate strap or watch in MyWhoosh directly, as usual.

Turn the switch at the top off when you're done, or tap **Stop** in the notification.
**New session** resets the totals.

## Power

The console works out watts from flywheel speed only, with the Concept2 formula. They hardly change
with the resistance knob and come out far below the rider's real effort: 25-30 W where the rider's
heart rate says about 110 W. RowBridge multiplies them by a **power factor**:

- **Calibrate with heart rate** (recommended). Enter age, weight and sex in the app (stored only on the
  phone) on the **Power** tab, wear a Bluetooth heart rate strap, tap **Start calibration**, and row steadily at a
  moderate effort for about 3 minutes. RowBridge waits 2 minutes for your heart rate to catch up with
  the effort, then compares a minute of steady heart rate with the console's watts and saves a factor
  for that resistance level. Change the resistance to calibrate another level; levels in between are
  interpolated, other levels use the nearest calibrated one.
- **Set a factor by hand** on the Power tab while there is no calibration.

How the estimate works: the Keytel et al. (2005) formula turns heart rate, age, weight and sex into
energy use, and about 20 % of that energy ends up as power on the handle (the gross efficiency of
ergometer rowing). It is a personal best guess, typically within about 20 %, not a power meter. For
real accuracy, compare against a calibrated ergometer such as a Concept2 and set the factor by hand.

Straps that accept several connections (Wahoo TICKR, Polar H10, Garmin HRM-Pro, ...) can stay paired
with MyWhoosh during the calibration. If yours allows only one, disconnect it in MyWhoosh while you
calibrate.

## Troubleshooting

| What you see | What to do |
|---|---|
| "Looking for the rower" | Row a few strokes and turn the console's Bluetooth on (pull the handle, OK). Close other apps connected to it. |
| MyWhoosh shows the Domyos rower but 0 W | You paired the rower itself. Pair your phone's Bluetooth name instead. |
| MyWhoosh doesn't list the phone | Keep RowBridge open, toggle Bluetooth on the tablet, or forget the phone in the tablet's Bluetooth settings and pair again. |
| The console counts 0 strokes | Wait a few seconds: RowBridge restarts the console's workout itself. Otherwise tap **Start workout** under Help → Console. |
| Power looks too low or too high | Calibrate with heart rate, or adjust the power factor. |

The app logs to Android's log under the tag `RowBridge`, including the console's raw frames:
`adb logcat -s RowBridge`. Please attach that output to bug reports (it contains no personal data,
but check it before you post it).

## Mac prototype

The first version of the bridge was a Python program for macOS (`src/rowerbridge`, run with
`uv run rower-bridge`). It works with MyWhoosh on a device that is not signed in to the same Apple
account as the Mac; with the same account, iPadOS caches the Mac's Bluetooth services and no data
arrives. It lacks the Android app's recovery and calibration features.

- `uv run rower_probe.py`: scans for a rower and shows which protocol it speaks and what it sends.
  Useful to check whether another rower model is supported.
- `uv run python scripts/check_virtual_rower.py`: checks the Mac can act as a virtual rower.

## Development

Android app (in `android/`), with JDK 17 or later and the Android SDK:

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Python prototype and tools, with [uv](https://docs.astral.sh/uv/) on macOS:

```bash
uv run pytest
```

The protocol and its quirks are described in [docs/protocol.md](docs/protocol.md). See
[CONTRIBUTING.md](CONTRIBUTING.md) to contribute.

## Credits

The Domyos protocol comes from [QZ (qdomyos-zwift)](https://github.com/cagnulein/qdomyos-zwift) by
Roberto Viola and contributors, which supports many more machines. If you want a ready-made app for
many devices, use QZ.

## License

[GPL-3.0](LICENSE), because the protocol code is derived from QZ, which is GPL-3.0.
