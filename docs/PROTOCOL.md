# GBD-200 protocol notes

What's known about the packets this app uses, beyond what upstream
[GShockAPI](https://github.com/izivkov/GShockAPI) covers. The code is in
[`Gbd200Protocol.kt`](../app/src/main/java/app/opengbd/watch/Gbd200Protocol.kt).

Characteristics: `26eb002c` for read requests, `26eb002d` for settings and replies, `26eb0030` for
notifications.

| What | Where | Tested on a GBD-200 |
|---|---|---|
| Key vibration | `0x13` settings packet, byte 10 (`1` on, `0` off) | read |
| Other settings | `0x13` byte 1: bit 0 24-hour, bit 1 sound off, bit 2 auto light off, bit 4 power saving off. Byte 2: bit 0 long backlight | yes |
| Notification | `[id LE32][byte 4][byte 5][byte 6][15-byte timestamp]`, then four LE16-length-prefixed UTF-8 fields (sender, title, subtitle, message). The whole packet is XOR-ed with `0xFF` | yes |
| Alert on arrival | Notification byte 5, bit 0 (`1` alert, `0` silent but still listed) | yes |
| Remove from watch | Notification byte 4 = `0x02`, with the same id | no |
| Icon | Notification byte 6 (0 other, 1 call, 4 message, 5 calendar, 6 email, …) | no |
| Beep / vibrate | `0x42`: byte 1 modes (bits 0-1 beep, bits 2-3 vibration; `01` = USER), bytes 2-3 beep mask, bytes 4-5 vibration mask (LE16, `0x1FFF` = all) | yes |
| Alarm alert style | Alarms follow the same `0x42` masks as notifications | yes |
| Alarms | `0x15` alarm 1, `0x16` alarms 2-4 (four slots, three used). 4 bytes each: flags (`00` off, `40` on, `50` snooze), unknown, hour, minute. No day-of-week field is known | yes |
| Time | `09 [year LE16] month day hour minute second [day of week, Sunday = 0] [fraction, 1/256 s] 01`. Taken as the time on arrival. Not readable: `GET 09` gets no reply | yes |
| Phone finder | Watch sends `0A 02` (start) or `0A 00` (stop) on `26eb002d`. If it wasn't connected, the press arrives as the connection's reason instead | yes |
| Watch condition | `0x28`: byte 1 coarse battery level (`06` at both 2.897 V and 2.997 V, scale unknown), byte 2 whole °C | temperature only |
| Screen changes | Watch sends `3D 11` / `3D 01` when leaving / returning to its main screen. Ordinary button presses send nothing | yes |

## Behaviour worth knowing

- **A notification popup lasts about 20 seconds.** A new notification during a popup doesn't alert, so
  leave gaps and clear the screen when testing alerts.
- **Per-notification alert style.** Mask bits don't map to category numbers (category 4 is bit 1), so the
  app sets every bit the same way in `0x42`, waits 150 ms, sends the notification, and restores the alarm
  choice 2 seconds later.
- **Time sync.** GShockAPI's sync runs DST and world-city steps first. The GBD-200 answers those with
  `FF 81 1E` and the time never gets sent, so this app sends only `0x09`. Compared by eye against a beep
  on the phone's seconds: sent half a second late with fraction 0, the watch ran half a second behind; with
  fraction 128, it lined up. Write acknowledgements usually take 100 to 270 ms, but the link can idle where
  they take 800 to 1600 ms in steps of about 400 ms, so the app asks for a fast link before sending.
- **Time packets show the watch's tick.** A `0x09` write isn't acknowledged until just after the watch's next
  tick under the new time. Shifting the time by 300 or 700 ms moved the acknowledgements by the same amount,
  so they stay about 50 ms after the tick. The first in a burst is often late. The app uses this to measure
  and correct its sync.
- **Why upstream can't control vibration here.** Upstream always sends id `0` and alert `1`, and only knows
  the DW-H5600's vibration byte.

## Capturing the official app's traffic

1. On the phone, **Developer options → Enable Bluetooth HCI snoop log**, then toggle Bluetooth off and on.
2. Change one setting at a time in the official app, noting the time of each change.
3. Run `adb bugreport bugreport.zip`. The log is at `FS/data/misc/bluetooth/logs/btsnoop_hci.log` in the
   zip. Open it in Wireshark with the filter `btatt`.
4. Writes to `26eb002d` starting with `13` are basic settings. Writes to `26eb0030` are notifications,
   XOR-ed with `0xFF`.
