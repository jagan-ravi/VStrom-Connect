# RideLink: open-source Suzuki Ride Connect alternative

RideLink is a small, free Android app that connects to the Bluetooth instrument cluster on Suzuki two-wheelers
sold in India. It replaces the official **Suzuki Ride Connect** app: it shows the same bike data, sends the
same phone alerts to the cluster, and adds ride graphs and trip history. The download is 2.4 MB; the
official app is 215 MB.

**Bikes:** Access 125, Access (TFT), e-ACCESS, Burgman Street / EX / TFT, Avenis, Gixxer / Gixxer SF,
Gixxer 250 / SF 250, V-Strom SX. These are the models that have a Ride Connect cluster.

> RideLink is an independent project. It is not affiliated with or endorsed by Suzuki Motor Corporation or
> Suzuki Motorcycle India. "Suzuki", "Ride Connect" and the model names are their owners' trademarks; they are
> used here only to say which vehicles the app works with.

## Download

Download the latest `RideLink-x.y.z.apk` from **[Releases](../../releases/latest)**, open it on your phone,
and allow installation from that source. Android 10 or newer is required.

## Setup

1. Force-stop the official Ride Connect app. The cluster accepts only one phone at a time.
2. Open RideLink and allow the permissions it asks for. Phone and contacts are optional; they give caller
   names on the cluster.
3. Go to **Garage → Grant access** and allow notification access. SMS, WhatsApp and navigation need it.
4. Turn the ignition on, then go to **Ride → Choose** and pick your cluster. Its name is 12 characters and
   starts with `SA`, `SB` or `SC`.

After that, RideLink reconnects on its own whenever you turn the ignition on.

## Features

- **Live dashboard:** speed, odometer, Trip A/B, fuel bars (battery % on e-ACCESS).
- **Ride graphs:**
  - Per ride: speed over time, time in each speed band, fuel level, distance.
  - Over time: distance per day, economy per ride, the hours you usually ride.
- **Trip history:** saved automatically when the bike disconnects, with CSV export.
- **Alerts on the cluster:** calls, missed calls, SMS, WhatsApp, rider name, phone battery, signal and clock.
- **Turn-by-turn on the cluster:** arrows, distance and ETA read from Google Maps' navigation notification.
  No map SDK is bundled.
- **Reminders and safety:** speed alert threshold, low fuel/battery voice alert, service reminder by
  odometer, last parked location.
- **Raw packet log:** for debugging and protocol research.

## Privacy

Everything stays on your phone. RideLink has no internet permission, no account and no analytics. Data is
kept in the app's private storage and deleted when you uninstall. It may be included in Android's standard
app backup if you have that turned on.

## Why it's more stable than the official app

| Official app | RideLink |
|---|---|
| Finds the Bluetooth characteristics by list position (`services[3]`), which breaks on some phones | Finds them by what they do (notify or write) |
| Sends from several threads at once with no queue, so writes get dropped | Sends everything through one ordered write queue |
| Reads received data back from a shared object later, so frames can be stale | Copies each received frame when it arrives |
| Long or non-English names produce 29- or 8-byte frames | Always sends exactly 30 ASCII bytes |
| Keeps state in static fields across screens | Keeps state in one store, with one foreground service and backoff reconnect |

## Status

This is an early release. It has connected to a real cluster, but not every model and feature has been
checked on real hardware yet. If something doesn't match your cluster, open an issue. Include your bike
model and a log from **Log → Share log**.

These parts are still unverified:
- byte 23 of the cluster frame, whose meaning is unknown;
- the fuel-consumption scaling on each model;
- parsing Google Maps notifications in languages other than English.

## Build from source

The project uses JDK 21, Android SDK 37, Gradle 9.8 (wrapper included), AGP 9.4 and Kotlin 2.4.

```bash
./gradlew testDebugUnitTest assembleRelease
```

Release builds are signed with the key in `~/.android/ridelink-release.properties` if that file exists, and
with the debug key otherwise.

## Protocol

The Bluetooth protocol was worked out from the official app by static analysis. It is documented in
[docs/PROTOCOL.md](docs/PROTOCOL.md):
- all six phone → cluster frames;
- the cluster → phone status frame;
- the checksum rules;
- the navigation icon table.

The protocol code is in
[`Protocol.kt`](app/src/main/java/com/ridelink/protocol/Protocol.kt).

## License

[MIT](LICENSE)
