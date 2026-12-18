# Contributing

Thanks for helping. Bug reports, captures from other rowers and code are all welcome.

## Reporting a problem

Open an issue with:

- your rower model and console firmware if you know it, your phone and Android version, and the app
  you row in (MyWhoosh, Kinomap, ...);
- what you did and what you saw;
- the log: `adb logcat -s RowBridge -v time` while it happens. It includes the console's raw frames,
  which are what we need to understand a new model. Logs contain no personal data, but check before
  you post.

## Supporting another rower

Run `uv run rower_probe.py --raw` on a Mac (or capture the Android log) while rowing, and note what
the console's display shows at the same time. Add what you find to [docs/protocol.md](docs/protocol.md).

## Code

- The Android app is Kotlin with Jetpack Compose and Material 3 for the screens and no other libraries;
  please keep it that way. Bluetooth and protocol code stays free of Android UI code, and pure logic
  (protocol, encoding, calculations, setup guidance) lives in plain functions with JVM tests.
- Bluetooth runs on one handler thread per link; keep callbacks short and post work to that handler.
- Add a JVM unit test for protocol, encoding and calculation changes (`android/app/src/test`), and
  run `./gradlew testDebugUnitTest assembleDebug` in `android/` before opening a pull request.
  For the Python code, run `uv run pytest`.
- Test changes to the Bluetooth behaviour on a real rower if you can, and say in the pull request what
  you tested on.

By contributing you agree that your contributions are licensed under the [GPL-3.0](LICENSE).
Please follow the [code of conduct](CODE_OF_CONDUCT.md).
