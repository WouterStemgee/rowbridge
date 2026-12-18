# Domyos rower protocol notes

What RowBridge knows about the Bluetooth protocol of the Decathlon Domyos 500B rower console
(advertised as `Domyos-ROW-xxxx`). The commands come from
[QZ (qdomyos-zwift)](https://github.com/cagnulein/qdomyos-zwift), `src/devices/domyosrower/domyosrower.cpp`;
the notes on bytes 4-5 and 24 and on the reconnect behaviour are our own findings on a 500B.
Corrections and captures from other Domyos models are welcome.

## Connection

| | UUID |
|---|---|
| Service (ISSC transparent UART) | `49535343-fe7d-4ae5-8fa9-9fafd205e455` |
| Write (commands) | `49535343-8841-43f4-a8d4-ecbe34729bb3` |
| Notify (status frames) | `49535343-1e4d-4bd9-ba61-23c647249616` |

- The console is powered by rowing. It only advertises while it is awake and its Bluetooth is on
  (pull the handle to open the menu, then press OK).
- It accepts one connection at a time.
- Every command ends with a checksum: the low byte of the sum of all bytes before it.
- Commands longer than 20 bytes are split over two writes. Send one write at a time and wait for the
  console's reply to commands that get one (see `DomyosProtocol.kt`).

## Start-up and polling

1. Subscribe to the notify characteristic.
2. Send QZ's `btinit_changyow` sequence with `startTape = false` (`INIT_WRITES`). This turns on the
   console's Bluetooth icon and leaves its display showing its own numbers.
3. Poll with `f0 ac 9c` every 300 ms. The console answers each poll with a status frame.

QZ also sends a "display update" command once a second. RowBridge does not: on the 500B it takes over
the console's screen and the console appeared to stop responding.

## Status frame (26 bytes, starts `f0 bc`)

| Bytes | Meaning |
|---|---|
| 0-1 | `f0 bc` |
| 2-3 | Stroke count (big endian) |
| 4-5 | Power in milliwatts (big endian). Equals the Concept2 formula `2.8 × (500 / pace)³` on the pace below, within about 1 % |
| 6-7 | Pace in seconds per 500 m (big endian); very large values mean no pace |
| 9 | Stroke rate (strokes per minute) |
| 10-11 | Energy (kcal, big endian) |
| 12-13 | Distance in units of 100 m (big endian) |
| 14 | Resistance level |
| 18 | Heart rate (0 if none) |
| 24 | `01` while the console runs a workout, `00` when it doesn't |
| 25 | Checksum |

Example, rowing at 26 spm and 3:53 /500m (27.4 W):

```
f0 bc 00 03 6a da 00 e9 00 1a 00 00 00 00 04 00 01 00 00 00 51 00 00 00 01 4d
```

## The power figure

The console's watts depend only on pace, which it derives from flywheel speed. They barely change
with the resistance knob and come out far lower than the rider's effort: around 25-30 W for a rider
whose heart rate puts her at about 110 W. RowBridge therefore multiplies the console's watts by a
factor per resistance level, either set by hand or calibrated from a heart rate strap
(see the README).

## Reconnecting

After a connection drops in the middle of a workout and a new one runs the start-up, the console keeps
sending frames but counts nothing: strokes stay 0 and byte 24 is `00`. Pressing QUIT on the console
fixes it, and so does sending QZ's start-up with `startTape = true` (`START_WORKOUT`): byte 24 goes back
to `01` within a second and strokes count again. RowBridge does this automatically whenever byte 24 is `00`.

`f0 c8 00 b8` ends the workout on the console (QZ's "stop tape").

## Setting the resistance (not yet confirmed on a 500B)

QZ's `forceResistance` sends 23 bytes, as a 20-byte write and a 3-byte write:

```
f0 ad ff ff ff ff ff ff ff ff LL ff ff ff ff ff ff 00 01 ff ff ff CS
```

`LL` is the level (QZ clamps it to 1-15) and `CS` the checksum. Status frame byte 14 shows whether the
console took the new level. RowBridge logs "Console is now at resistance level N" when it did, and
"Console did not change to resistance level N" after 5 seconds when it didn't.
