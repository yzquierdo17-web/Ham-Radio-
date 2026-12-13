# Relay: Baofeng UV-5R programmer for Android

Program a Baofeng UV-5R-family radio from your phone: read and write channels, find repeaters near you,
back up the radio, and move channel lists to and from CHIRP.

## Radios
Supported: the classic **UV-5R family** (UV-5R, UV-5RA, UV-5R+, UV-5RE, UV-82 and clones that CHIRP lists
as "Baofeng UV-5R"), using the clone protocol from CHIRP's `uv5r` driver.

Not yet supported: the newer **UV-5RH / 5RH Pro / UV-5RM / UV-17 Pro** family. These use a different,
scrambled protocol (CHIRP `baofeng_uv17Pro`). The `Uv5rProtocol` and `RadioTransport` split leaves room for a
second driver. If your radio doesn't answer the handshake, the app says so instead of guessing.

## Connecting
| Method | Status |
|---|---|
| USB-OTG + K-plug cable (FTDI / PL2303 / CH340 / CP210x) | Supported. Relay opens automatically when you plug in the cable. |
| BT-A1D / BT-1AD Bluetooth adapter | Experimental. Tries the common BLE-UART layouts (FFE0, FFF0, Nordic UART). |
| Built-in BLE (UV-5R Mini, UV-32, UV-28 Plus) | Experimental. Uses the same BLE transport, but these models probably also need a newer driver. |

## Features
- **Radio tab:** connect, Read radio, Write radio (writes only the main 0x0000–0x17FF block; calibration
  memory is never touched), save/load `.img` backups (compatible with CHIRP's UV-5R image prefix), CSV
  export/import (CHIRP format), and a log
- **Channels:** 128 slots (numbered 000–127 like the radio), with name, RX, duplex/offset/split, TX off, CTCSS/DCS (normal and inverted, all
  105 UV-5R codes), power, bandwidth, scan add and busy lockout
- **Repeaters:** uses GPS and the RepeaterBook API to list analog repeaters within a radius you choose.
  Tick some and tap *Add* to load them into free slots
- **Settings:** squelch, VOX, backlight, battery save, TOT, voice prompts, dual watch, beep, and the
  **scan list** (which channels the radio scans)

## Build
CI: push to GitHub and the included workflow (`.github/workflows/build.yml`) runs the unit tests and uploads
`relay-debug-apk` as a build artifact.

Locally: open the project in Android Studio, or run `./gradlew assembleDebug` (JDK 17).

## Safety
- Save a backup (`Save .img`) right after your first read.
- Transmitting needs a licence for the band (amateur Technician licence for ham frequencies in the US).
  GMRS and FRS have their own rules. A UV-5R isn't type-accepted for GMRS or FRS.

## Tests
`app/src/test` has codec tests (BCD, tones, channel and settings round-trips, CSV round-trip) and a simulated
UV-5R that checks the whole read → edit → write session byte by byte. It also checks that calibration
memory is left alone.
