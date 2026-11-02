# Open GBD

An Android companion app for the Casio G-SHOCK **GBD-200**. It focuses on control of
notifications and vibration, with Pebble-style settings for each app.

## What it does

- **Watch settings**: key vibration, operation sound, auto light, long backlight, 24-hour time,
  power saving. Settings are read from the watch and written back with only the changed bits, so
  bytes we don't understand are kept as they are.
- **Notification forwarding** with settings for each app:
  - mute: never / always / weekdays / weekends
  - on arrival: vibrate, silent (shown on the watch with no buzz), or the global default
  - the watch icon (category), or automatic
  - blocked words
- **Global rules**: quiet hours (silence or drop), skip while the phone screen is on, skip ongoing
  notifications, drop duplicates, clear from the watch when dismissed on the phone, mute new apps.
- **Activity log**: every notification the app saw, and why it was or wasn't sent.
- **Debug console**: raw BLE traffic in both directions, manual GET/SET/NOTIFY writes, and a copy
  button for the log.
- Time sync on connect, and battery level.

## How it works

`gshockapi/` is a vendored copy of [izivkov/GShockAPI](https://github.com/izivkov/GShockAPI)
(MIT, commit `7039913`). It handles the connection, time, and battery. Local changes are marked
`OpenGBD:`:

- `WatchInfo.kt`: the GBD-200 gets its own `GBD_200` model (it used to share `GBD`).
- `ble/RawTraffic.kt` plus two hooks in `IGShockManager.kt`: a flow of every frame sent and
  received.

`app/src/main/java/app/opengbd/watch/Gbd200Protocol.kt` holds the GBD-200 bytes that upstream
doesn't cover:

| What | Where | Verified on a GBD-200 |
|---|---|---|
| Key vibration | `0x13` settings packet, byte 10 (`1` on / `0` off) | read |
| Alert on arrival | notification header byte 5, bit 0 (`1` alert / `0` silent, still listed) | yes |
| Remove from watch | header byte 4 = `0x02`, with the same 32-bit message id | |
| Icon | header byte 6 (0 other, 1 call, 4 message, 5 calendar, 6 email, …) | |
| Beep / vibrate | `0x42`: byte 1 modes (bits 0-1 beep, 2-3 vibration; `01` = USER), bytes 2-3 beep mask, bytes 4-5 vibration mask (u16 LE, `0x1FFF` = all) | yes |
| Alarms alert style | follow the same `0x42` masks as notifications | yes |
| Alarms | `0x15` alarm 1, `0x16` alarms 2-4; 4 bytes each: flags (`00` off, `40` on, `50` snooze), ?, hour, minute | yes |
| Time | `0x09` only, Sunday = 0, fraction 0, reason 1. The library's DST/world-city steps get `FF 81 1E` and never send the time | yes |
| Phone finder | watch sends `0A 02` (start) / `0A 00` (stop) on `26eb002d` | yes |
| Battery, temperature | `0x28` byte 1 = coarse level (`06` at both 2.897 V and 2.997 V; scale unknown), byte 2 = whole °C | temperature |

Ordinary button presses (e.g. top-left) send nothing. `3D 11` / `3D 01` arrive when the watch leaves / returns to its main screen.

Per-app beep or vibrate works by rewriting `0x42` with all bits set for that app's choice just
before the notification, then restoring the alarm choice 2 s later. The mask bits don't map to
category numbers (category 4 is bit 1), so the app doesn't rely on them.

Upstream always sends `id = 0` and `alert = 1`, and only knows the DW-H5600's vibration byte. That
is why vibration couldn't be controlled for the GBD-200 before. The byte layout was cross-checked
against Gadgetbridge's GBD-200 driver. No Gadgetbridge code is included, because it is AGPL.

## Build

Open the folder in Android Studio, or run:

```
./gradlew assembleDebug testDebugUnitTest
```

## First-run test plan

1. Force-stop the official G-SHOCK app, or unpair the watch from it.
2. Install, open **Open GBD**, grant Bluetooth and notification permissions, and tap **Pair**.
3. Start a connection from the watch. The app should show *Connected* and a battery level.
4. **Watch → Watch settings**: toggle **Key vibration**, then press a watch button to check.
5. **Watch → Debug console → Test: vibrate / Test: silent**: one should buzz, the other shouldn't.
6. Send yourself a message. Check the **Activity** tab, then set that app to *Silent* and try again.

If anything fails, copy the log from the Debug console (**Copy log**) and include it in the report.

## If we need to sniff the official app

1. Phone **Developer options → Enable Bluetooth HCI snoop log**, then toggle Bluetooth off and on.
2. Use the official app to change one setting at a time, and note the time of each change.
3. Run `adb bugreport bugreport.zip`. The log is at `FS/data/misc/bluetooth/logs/btsnoop_hci.log`
   inside the zip. Open it in Wireshark with the filter `btatt`.
4. Writes to handle `26eb002d` that start with `13` are basic settings. Writes to `26eb0030` are
   notifications, XOR-ed with `0xFF`.
