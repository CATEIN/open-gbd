# Open GBD

An unofficial Android companion app for the Casio G-SHOCK **GBD-200**. It gives you control over how
the watch alerts you: each app's notifications can beep, vibrate, do both, or stay silent, with
Pebble-style settings per app.

It has only been tested on a GBD-200, with a Pixel 10. Other models may connect through the underlying
library, but the GBD-200 packets this app relies on may not apply to them.

## Features

**Notifications**
- Per-app rules: muted days, beep, vibrate, both or silent, the icon shown on the watch, and blocked words
- Per-app alerts by day and time, like beep and vibrate during work hours and only vibrate in the evening
- Per-app cooldown, so a busy chat alerts once and the rest of its messages arrive silently
- Quiet hours that either silence notifications or don't send them at all
- Skip while the phone's screen is on, skip ongoing notifications, drop duplicates, clear from the
  watch when dismissed on the phone, and mute new apps by default
- An activity log of every notification, showing why it was or wasn't sent

**Alarms**
- All four of the watch's alarms: time, off, on, or on with snooze
- Ring only on chosen days of the week, and beep, vibrate or both for each alarm
  ([how this works](#alarm-days-and-alerts))
- Phone backup: the phone rings a few minutes after a watch alarm, unless you've unlocked it since.
  The watch doesn't report when an alarm is stopped, so unlocking the phone is the sign you're up.

**Watch**
- Key vibration, operation sound, auto light, long backlight, 24-hour time, and power saving
- Time sync on connect, daily at a chosen time, or on demand, which measures Bluetooth delay itself,
  with an optional offset
- Phone finder: ring the phone, skip a track, play/pause, or do nothing
- Weather on demand: a Pebble Index 01 ring click (via the Pebble app's click webhook, sent to
  `http://127.0.0.1:8765/ring`) shows the current weather from Breezy Weather's data sharing
- Temperature, and the phone's time alongside for checking the sync

**For tinkerers**
- A debug console with live Bluetooth traffic and manual packet writes
- The protocol as worked out so far, in [docs/PROTOCOL.md](docs/PROTOCOL.md)

## Install

There are no prebuilt releases yet, so build it yourself:

1. Install [Android Studio](https://developer.android.com/studio) (it includes the JDK and SDK).
2. Open this folder and run the `app` configuration, or use the command line:

   ```
   ./gradlew installDebug
   ```

Android 8.0 or newer is required. Every successful CI run also has a debug APK attached as an artifact.

## Setup

1. If you use the official G-SHOCK app or another companion app, stop it or unpair the watch from it.
   Only one app should talk to the watch at a time.
2. Open **Open GBD**, grant the Bluetooth and notification permissions, and tap **Pair**.
3. Start a connection from the watch. The app should show *Connected*.
4. Grant notification access when asked, so notifications can be forwarded.
5. On the watch, set the **BEEP** and **VIBRATION** notification options to **USER**. The app chooses
   between them for each notification, and this setting is what lets it.

Turn off battery optimization for the app if your phone is aggressive about stopping background apps.

## Limitations

- **Battery level isn't shown.** The watch reports a coarse value whose scale isn't known yet. The raw
  value is in the debug console.
- **Ordinary button presses can't be detected.** The watch doesn't report them. Phone finder is the only
  button action the app can see.
- **The alert setting is shared.** The watch has one beep/vibrate setting that alarms and notifications
  both use. The app changes it just before a notification and restores it 2 seconds later, so an alarm
  that rings in that moment uses the notification's style.

## Alarm days and alerts

The GBD-200 has no day-of-week setting: an alarm that's on rings every day. So the phone does it,
turning the alarm on or off on the watch ahead of each ring.

The app decides from the *next ring*. After Friday's 07:00 alarm with Monday to Friday chosen, it turns
the alarm off. After Sunday's 07:00 passes, it turns it back on for Monday. So the watch only has to
connect at some point between two rings, not at a particular time. If it doesn't, the alarm keeps its
last state and can ring or stay silent on the wrong day, including if the app is uninstalled or the
phone is away.

Each change waits 40 minutes after the ring, so it can't cancel a snooze in progress. An alarm with every
day selected needs nothing from the phone. Changing an alarm's mode on the watch still works: the app
treats that as your new choice and keeps applying your chosen days.

Separate alerts work the same way. The watch has one alert setting for all its alarms, so the app sets it
for whichever alarm rings next, changing it about a minute after each ring. An alarm with snooze keeps it
for 40 minutes, unless another alarm is due first, in which case its remaining snoozes use that alarm's
alert. Without a connection between two rings, an alarm can use the previous one's alert.

## Project layout

| Path | What's there |
|---|---|
| `app/.../watch/Gbd200Protocol.kt` | GBD-200 packets. Pure and unit-tested |
| `app/.../watch/AlarmDays.kt` | Alarm day rules. Pure and unit-tested |
| `app/.../watch/WatchController.kt` | The connection, and everything sent to the watch |
| `app/.../notifications/` | Reading notifications and deciding what to do with them |
| `app/.../ui/` | Jetpack Compose screens |
| `gshockapi/` | Vendored copy of GShockAPI. Local changes are marked `OpenGBD:` |
| `tools/make_icon.py` | Generates the launcher icon |

## Contributing

Issues and pull requests are welcome. Run `./gradlew testDebugUnitTest assembleDebug` before sending a
change. For a bug, include your watch model, Android version, and the log from **Debug console → Copy
log**. That log contains your notifications' text, so check it before posting.

If you own another model, or have worked out the battery scale or another packet, a report is very
useful. Say whether you confirmed it on a real watch. The debug build also has an
[adb command receiver](app/src/debug/java/app/opengbd/DebugCommandReceiver.kt) for protocol experiments.

## Credits

- [GShockAPI](https://github.com/izivkov/GShockAPI) by Ivo Zivkov (MIT) is vendored in `gshockapi/` from
  commit `7039913`, and handles the Bluetooth connection. Its licence is in
  [gshockapi/LICENSE](gshockapi/LICENSE).
- [CasioGShockSmartSync](https://github.com/izivkov/CasioGShockSmartSync) and the
  [Pebble mobile app](https://github.com/coredevices/mobileapp) inspired features. No code from them
  is included.
- [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge)'s GBD-200 driver was used to
  cross-check how packets are laid out. No code from it is included.

## Licence and disclaimer

[MIT](LICENSE).

This is an independent project, not affiliated with or endorsed by Casio. CASIO and G-SHOCK are
trademarks of Casio Computer Co., Ltd. It's reverse-engineered and provided as is, so don't rely on it
for anything critical, including waking up on time.
