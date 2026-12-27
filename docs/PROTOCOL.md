# Suzuki Ride Connect: BLE protocol, phone → cluster (TX) and incoming frames

Source: static analysis of a jadx decompile of Suzuki Ride Connect v7.6 (`suzuki.com.suzuki`). The decompiled
code is not included in this repository. File references below point into that decompile; obfuscated names are given
as-is and line numbers refer to the jadx output.

Confidence tags: **[C]** confirmed from code, **[I]** inferred (strong evidence), **[?]** uncertain.

---

## 0. Common framing (all TX packets)

| Item | Value |
|---|---|
| Transport | GATT write to `services[3].characteristics[0]` (notify is `services[3].characteristics[1]`) [C] `services/MyBleService.java:136-159`, `:63-75` |
| Write call | `com.clj.fastble.a.a.m(dev, svc, chr, bytes, split=false, 150ms, cb)`. This FastBle is modified, so `m()` never splits: it is a single `writeCharacteristic` of 30 bytes (`com/clj/fastble/b.java:306-346`) [C] |
| MTU | The app requests MTU 250 right after connecting (`services/d.java:73` → `com/clj/fastble/b.java:275-296`). **You need MTU ≥ 33 to send a 30-byte frame in one write.** [C] |
| Write type | Default for the characteristic. The app only checks the property mask `& 0x0C` (WRITE or WRITE_NO_RESPONSE) [C] |
| Length | **30 bytes, always** (unless one of the bugs in §9 hits) |
| Byte 0 | `0xA5`. The app builds an ASCII template starting with `'?'`, then overwrites `[0] = -91` (0xA5) [C] |
| Byte 1 | Packet type, an ASCII digit: `'1'`..`'6'` (0x31..0x36). The cluster's own status frame uses `'7'` (0x37) [C] |
| Byte 28 | Checksum = `(byte) Σ bytes[1..27]`. When `K.g` is true it is `(byte)(255 - Σ)`, i.e. `~Σ` (bitwise NOT of the low 8 bits) [C] `application/SuzukiApplication.java:43-49` |
| Byte 29 | `0x7F` terminator [C] |
| Text encoding | `String.getBytes("UTF-8")` on a template. Non-ASCII characters are replaced with spaces beforehand (contact names), but UTF-8 expansion is still possible (see bugs). Padding is `0x00`. Unused or "not applicable" bytes are `0xFF` [C] |
| Debug id | The 2nd argument to `MyBleService.f(bytes, id)` is only used for logging. Values: 2, 3, 6, 22, 31, 33, 34, 36, 61 [C] |

### When `K.g` (inverted checksum) is set
`K.g` (`com.google.android.gms.measurement.internal.K.g`) depends on the cluster's advertised BLE name `K.t`
(`activity/DeviceListingScanActivity.java:47-115`, `services/d.java` NavigationDeviceListing branch):

| Name chars [1..4] | Model shown | K.g |
|---|---|---|
| `AS01`, `AS02` | Access 125 | **true** |
| `AS11`, `AS12` | Burgman Street | **true** |
| `AS21` | Access | **true** |
| `CE..` | e-ACCESS | false |
| `CS0.` | Access-TFT Edition | false |
| `CS1.` | (TFT variant) | false (assumed, not traced in full) [?] |
| `BS4.` | Access | false |
| `BS21`/`BS22` Avenis, `BS31`/`BS32` Burgman Street EX, `BS11`/`BS12` Burgman Street, `BS51`... | | false |

So the rule is not "char[1]=='A'". It is "starts with `AS` plus one of the listed digit pairs" [C]. An unlisted
`A...` name leaves `K.g` at its previous value [C]. The same checksum function validates incoming frames.

Reference implementation:
```python
def cksum(b, inverted):          # b = 30-byte bytearray
    s = sum(b[1:28]) & 0xFF
    return (~s) & 0xFF if inverted else s
```

---

## 1. Packet summary table

| Type byte [1] | Name | Len | Debug id | Builder (file:line) | Trigger / rate |
|---|---|---|---|---|---|
| `'1'` 0x31 | Turn-by-turn navigation | 30 | 31 | `application/fragment/B0.java:968` `D(...)` | Every 200 ms while navigating (1 copy). Alerts: 3 copies, 200 ms apart, every 1 s. Exit: 10 copies |
| `'2'` 0x32 | Incoming / ongoing call (phone or WhatsApp) | 30 | 2 / 61 | `broadcaster/CallReceiverBroadcast.java:50` `d()`; `services/NotificationService.java:2251` `r()` | On RINGING / OFFHOOK, or a WhatsApp call notification. Sent 3x, 200 ms apart |
| `'3'` 0x33 | Phone status (battery, signal, clock, speed alert, weather, flags) | 30 | 33 | `application/fragment/C0939z.java:80-245` | Periodic. `Timer.scheduleAtFixedRate(…,0,1000)` (`activity/r.java:106`) and the task sleeps 1 s, so about one every 1–2 s while connected |
| `'4'` 0x34 | Missed call (phone or WhatsApp) | 30 | 22 / 34 | `broadcaster/CallReceiverBroadcast.java:146` `e()`; `services/NotificationService.java:2198` `q()` | On a missed call, or when a missed-call notification is removed (count update/clear). Sent 3x, 200 ms apart |
| `'5'` 0x35 | SMS / WhatsApp / calendar message notification | 30 | 3 / 6 | `broadcaster/IncomingSms.java:82` `c()`; `services/NotificationService.java:2115` `p()` | On a new SMS (SMS broadcast), a notification posted, or a notification removed. Sent 3x, 200 ms apart |
| `'6'` 0x36 | Rider name / handshake | 30 | 36 | `application/fragment/C0939z.java:42-77`; `application/fragment/B0.java:1048` `E()` | First tick of the status timer (once per connect) and up to 5x (200 ms apart) when navigation starts |
| (`'3'`) | hard-coded test status | 30 | – | `services/g.java:17-38` via `services/work.java` | **Dead code.** The `work` Worker is never enqueued. It is still a useful sample (see §4) |

No other TX frame types exist. I checked every `MyBleService.f(` call, every direct `fastble.a.a.m(` call, and every
`"?<digit>"` template in the code base.

---

## 2. Type `'1'`: Navigation (turn-by-turn)

Builder: `B0.D(int maneuver, int repeat, String status, String active)` (`application/fragment/B0.java:968-1045`).
The ASCII template (`B0.java:1002`) is:

```
"?110" + p0(4) + m0(1) + n0(6) + "000" + q0(4) + o0(1) + status(1) + active(1) + "00000"
```

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | bin |
| 1 | 1 | `'1'` | ASCII |
| 2 | 1 | **Cluster maneuver/icon id** (table §2.2). Overridden by 46 when status ∉ {1,3,5} (see below) | **binary** |
| 3 | 1 | 0xFF | |
| 4–7 | 4 | Distance to next maneuver (p0) | ASCII, e.g. `0450` (450 m), `01.2` (1.2 km), `25.3`, `0123` (123 km). `"0000"` after destination reached |
| 8 | 1 | Unit of [4–7]: `'K'` km / `'M'` metres | ASCII |
| 9–14 | 6 | ETA, `hhmm` + `AM`/`PM`, e.g. `0230PM`. On e-ACCESS / Access-TFT / Burgman-TFT a leading `'0'` at [9] becomes `' '` (0x20) | ASCII |
| 15–17 | 3 | 0xFF 0xFF 0xFF | |
| 18–21 | 4 | Distance to go to destination (q0), same format as [4–7]. `"0000"` after arrival | ASCII |
| 22 | 1 | Unit of [18–21]: `'K'`/`'M'` | ASCII |
| 23 | 1 | Navigation status (table §2.1) | ASCII digit |
| 24 | 1 | `'1'` = navigation active, `'0'` = navigation ended/exit | ASCII |
| 25–27 | 3 | 0xFF | |
| 28 | 1 | checksum | |
| 29 | 1 | 0x7F | |

**Distance formatting** (`B0.java:466-505`, `:676-704`). The remaining distance is floored to 10 m, then formatted by
Mappls `e.b()` ("450 m" / "1.2 km"). The number is then forced to 4 characters:
<10 km → `0d.d`; 10–99.9 km → `dd.d`; ≥100 km → zero-padded integer `0ddd`; metres → zero-padded integer `0ddd`.

**ETA** (`B0.java:706-746`): `aVar.e` is reformatted to `hhmma` with spaces and `:` stripped and am/pm upper-cased,
then left-padded with `0` to 6 characters.

**Status-dependent icon substitution** (`B0.java:1004-1015`): if `status` is not `'1'`, `'3'` or `'5'`, byte [2] is
forced to **46** and the real maneuver is stashed (`n1`). It is restored when status returns to 1/3/5. [C] I infer that
46 is a "no GPS / searching" icon on the cluster. [?]

### 2.1 Status byte [23] (`application/fragment/w0.java:131-147`, `B0.java:984-994`)
Priority order, first match wins:

| Value | Meaning | Source flag |
|---|---|---|
| `'0'` | No cellular signal (`D.e1`) or airplane mode on | `D.e1`, `Settings airplane_mode_on` |
| `'4'` | GPS lost (`B0.Z`, set by `B(false)` "gps_connection_lost") or GPS provider disabled | `B0.java:369-392`, `:988-990` |
| `'6'` | No internet (`v0 = !networkInfo.isConnected()`) | `application/fragment/z0.java:22` |
| `'2'` | Rerouting (route recalculated) | `B0.X`, set in `com/mappls/sdk/navigation/u.java:581`, `routing/i.java:782` |
| `'5'` | Destination reached (also zeroes p0/q0) | `B0.a0`, set in `com/mappls/sdk/navigation/routing/f.java:74` |
| `'3'` | Via-point (intermediate destination) reached | `B0.b0`, set in `routing/i.java:1840` |
| `'1'` | Normal navigation | default |

Note: the order in `w0` is e1 → v0 → Z → X → a0 → b0. `D()` then overrides airplane → `'0'` and GPS-off → `'4'`.

### 2.2 Maneuver id table (Mappls maneuver id → cluster icon byte [2]) (`B0.java:525-664`)

Mappls ids come from `translations/mappls-directions-en_short_instructions.json` in the APK (the `$NN` suffixes) and
from `play_billing/B0.h()` for roundabouts. For roundabout steps the app recomputes the id from the exit angle with
`com.vdurmont.emoji.b.p()`, giving 65..71.

| Mappls id | Meaning (Mappls) | Cluster byte |
|---|---|---|
| 0 | Turn left | 1 |
| 1 | Sharp left | 2 |
| 2 | Slight left / keep left (lanes) | 3 |
| 3 | Turn right | 4 |
| 4 | Sharp right | 5 |
| 5 | Slight right / keep right (lanes) | 6 |
| 6 | U-turn (right-hand-traffic variant of 41) | 7 |
| 7 | Straight | 8 |
| 8, 9, 10 | Destination (ahead / left / right) | 9 (also latches g0=9 when id==8) |
| 75 | Take right off-ramp | 10 |
| 11 | (not in en json) | 11 |
| 12 | (not in en json) | 12 |
| 13 | End of road: turn left | 13 |
| 14 | End of road: turn right | 14 |
| 53 | Head southeast | 15 |
| 54 | Head south | 16 |
| 55 | Head southwest | 17 |
| 56 | Head west | 18 |
| 57 | Head northwest | 19 |
| 65..71 | Roundabout, left-hand traffic, exit angle ≤45, ≤90, ≤135, ≤180, ≤225, ≤270, >270° | 20..26 |
| 19 | Fork: keep left | 27 |
| 20 | Fork: keep right | 28 |
| 17 | Fork: sharp left | 29 |
| 18 | Fork: sharp right | 30 |
| 15 | Continue slightly left | 31 |
| 16 | Continue slightly right | 32 |
| 21 | Continue / go straight | 33 |
| 22 | (unknown) | 34 |
| 23 | (unknown) | 35 |
| 24 | (unknown) | 36 |
| 25 | (unknown) | 37 |
| 73 | Take the (off) ramp | 38 |
| 41 | U-turn | 39 |
| 50 | Head north | 40 |
| 51 | Head northeast | 41 |
| 52 | Head east | 42 |
| 36 | Ferry | 43 |
| 74 | Take left off-ramp | 38 on e-ACCESS / Access-TFT / Burgman-TFT / Access / SBS51; else **44** |
| 72 | Enter roundabout / rotary | 45 |
| 26, 27, 28 | Merge left (normal / sharp / slight) | 31 |
| 30, 31 | Merge right (sharp / slight) | 32 |
| 58 | Roundabout, right-hand traffic, ≤45° | 44 on TFT/Access/SBS51 models; else **46** |
| 59..64 | Roundabout, right-hand traffic, ≤90 … >270° | 47..52 |
| others (29 merge right, 32 keep straight, 33 merge straight, 42/43/44 on-ramps, 35…) | | **unchanged** (previous icon is kept, a bug) |

Special values injected by alerts (`application/fragment/w0.java:88-113`, `B0.java:1146-1153`, `:1489-1555`,
`application/fragment/C0929r0.java:96-128`):

| Byte | Meaning |
|---|---|
| 46 | Substituted whenever nav status ∉ {1,3,5} [C]. Visual meaning [?] |
| 54 | Weather alert: fog |
| 55 | Weather alert: showers / light rain |
| 56 | Weather alert: thunderstorm |
| 57 | Weather alert: rain (also cloudy / mostly cloudy) |
| 58 | Weather alert: snow / ice |
| 59 | Weather alert: hail / sleet / freezing rain |
| 61 | Traffic alert flash icon |

Weather alerts (priority 1) alternate between the weather icon and the turn icon every 1 s, 10 times. Traffic alerts
(priority 2) alternate between the turn icon and 61, 19 times. Each step is `D(id, 3, …)`, i.e. 3 copies. Weather icons
are only used when the user enabled the option (`w.w()`), and only on e-ACCESS / TFT, or Access / SBS51 (rain only).

### 2.3 Timing
- Main loop `w0` default case: `D(e0, 1, H1, I1)` then `postDelayed(200 ms)`, so **one nav frame every 200 ms** [C].
- `D()` hands off to `androidx/work/impl/foreground/c.java:41-47`, which calls `MyBleService.f(bytes, 31)` `repeat`
  times, 200 ms apart.
- Before the first nav frame, `E()` sends the rider-name packet (`'6'`) up to 5 times. Nav frames start after 4 have
  been sent (`S0`) (`B0.java:978-983`, `:1077-1083`).
- On exit (`G1=true`, `I1="0"`): `D(e0, 10, H1, "0")`, i.e. 10 copies with [24]=`'0'` (`w0.java:57-68`;
  set in `com/google/android/material/snackbar/g.java:354`, `com/mappls/sdk/direction/ui/adapters/b.java:105`).
- Only sent when `HomeScreenActivity.l0 != null && D.T0`.

---

## 3. Type `'2'`: Call (incoming / in-call)

Builders: `CallReceiverBroadcast.d(name, state)` (`broadcaster/CallReceiverBroadcast.java:50-92`) for phone calls;
`NotificationService.r(name, state)` (`services/NotificationService.java:2251-2297`) for WhatsApp voice calls.

Template: `"?2" + name(padded with NUL to 21 chars, or cut to 20) + "N1"|"W1" + 5×NUL`.

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'2'` | |
| 2–21 | 20 | Caller: contact name, or the number with `+` removed. NUL padded | ASCII (non-ASCII → space, punctuation `!#&$%'(;)<=>?@`{|}~.^,` → space, max 19 chars for names) |
| 22 | 1 | Source: `'N'` (0x4E) phone call / `'W'` (0x57) WhatsApp call | ASCII |
| 23 | 1 | Call state: `'1'` incoming/ringing, `'2'` ongoing (off-hook / "Ongoing voice call") | ASCII |
| 24–27 | 4 | 0xFF | |
| 28 | 1 | checksum | |
| 29 | 1 | 0x7F | |

Triggers:
- Phone: `TelephonyManager` RINGING → `d(name,"1")`. OFFHOOK, when the previous state was not idle → `d(name,"2")`.
  Only when connected (`D.U0`) and call alerts are enabled (`w.t()`), and auto-reject (`w.l()`) is off. With
  auto-reject on, the app ends the call and sends the stored SMS reply instead, and no packet is sent.
  (`CallReceiverBroadcast.java:285-460`) [C, control flow mangled by jadx]
- WhatsApp: notification text `"Incoming voice call"` → `r(name,"1")`, `"Ongoing voice call"` → `r(name,"2")`
  (`NotificationService.java:895-933`).
- No "call ended" packet exists. On IDLE nothing is sent [I]. The cluster presumably times out or reacts to the next
  status frame.
- Sent 3 times (loop `i=2..4`) with `Thread.sleep(200)` before each.

---

## 4. Type `'3'`: Phone status (periodic heartbeat)

Builder: `C0939z.run()` (`application/fragment/C0939z.java:80-245`), a `TimerTask` started by `activity/r.java:106`
at a 1 s period. It only runs when `D.U0 && D.V0` (connected). There are two code paths, chosen by `K.g`.

Template: `"?3" + G(2) + P(3) + I(1) + O(6) + "0000000000000000"`

Inputs:
- `G` = battery: digit `'0'..'3'` (bars: <25, 25–49, 50–74, ≥75 %) + `'Y'` charging / `'N'` not charging
  (`androidx/appcompat/app/z.java:126-190`, the BATTERY_CHANGED receiver). Default `"1N"`.
- `H` = battery percent as `"0x%02X"` (used only by the non-K.g path).
- `P` = `String.format("%03d", vehicle_data.speed)`. This is the user's **speed-alert threshold** (seek bar 10..299,
  `application/fragment/R0.java`, `T0.java:546`), not live speed.
- `I` = cellular signal `'0'..'3'` (`application/fragment/C.java:20-86`). For NR: RSRP >-90 → 3, >-105 → 2,
  >-120 → 1, else 0. Otherwise from `SignalStrength.getLevel()`. Forced to `'0'` with no SIM or in airplane mode.
- `O` = phone clock, `SimpleDateFormat("hhmmss")`, a **12-hour** clock with no AM/PM (`D.java:1871`).

### 4.1 Path A: `K.g == true` (AS-series clusters) (`C0939z.java:89-145`)

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'3'` | |
| 2 | 1 | Battery bars `'0'..'3'` | ASCII |
| 3 | 1 | Charging `'Y'`/`'N'` | ASCII |
| 4–6 | 3 | Speed-alert threshold km/h `"%03d"`. 0xFF×3 if 0 (disabled) | ASCII |
| 7 | 1 | Signal `'0'..'3'` | ASCII |
| 8–13 | 6 | Time `hhmmss` (0xFF×6 if `"000000"`, which never happens with `hh`) | ASCII |
| 14 | 1 | Message-clear flag `HomeScreenActivity.i0`: `'Y'` = all SMS/WhatsApp cleared, `'N'` otherwise | ASCII |
| 15 | 1 | Missed-call-clear flag: `'Y'` once after missed calls are cleared (`pojo.e.u0`, then reset), else `'N'` | ASCII |
| 16–27 | 12 | 0xFF | |
| 28 | 1 | checksum (inverted, since K.g) | |
| 29 | 1 | 0x7F | |

### 4.2 Path B: `K.g == false` (all other clusters) (`C0939z.java:146-243`). Built as an int[], checksum computed inline

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'3'` | |
| 2 | 1 | Battery bars `'0'..'3'`. **On e-ACCESS / Access-TFT / Burgman Street-TFT: battery percent 0–100 as binary** | ASCII / bin |
| 3 | 1 | Charging `'Y'`/`'N'` | ASCII |
| 4–6 | 3 | Speed-alert threshold `"%03d"`, 0xFF×3 if 0 | ASCII |
| 7 | 1 | Signal `'1'..'3'`, but **0x00 (binary) when no signal** instead of `'0'` | ASCII / bin |
| 8–13 | 6 | Time `hhmmss` (12 h) | ASCII |
| 14 | 1 | `i0` message-clear flag `'Y'`/`'N'` | ASCII |
| 15 | 1 | `j0` missed-call-clear flag `'Y'`/`'N'`. This path uses `j0`, which stays `'Y'` until the next missed call; path A uses one-shot `u0` | ASCII |
| 16–20 | 5 | 0xFF | |
| 21 | 1 | Weather condition code (`D.r()`, `D.java:2317-2364`): 0 unknown, 1 sunny/clear, 2 cloudy, 3 fog, 4 showers/light rain, 5 thunderstorm, 6 rain, 7 snow/ice, 8 hail/sleet/freezing rain, 9 hot, 10 cold, 11 windy. Default 1 | binary |
| 22 | 1 | Temperature = `115 + ceil(°C·9/5 + 32)`, i.e. °F + 115 (`D.q()`, `D.java:2308-2315`). Default 0 before weather is fetched | binary |
| 23 | 1 | Constant `0x01` (meaning unknown; probably "weather valid") [?] | binary |
| 24–27 | 4 | 0xFF | |
| 28 | 1 | `Σ[1..27] % 256` (the `255-` branch is unreachable here) | |
| 29 | 1 | 0x7F | |

Flag lifecycle (`i0`, `j0`):
- `i0 = 'N'` when an SMS or notification packet is sent (`IncomingSms.java:106`, `NotificationService.java:2183`).
  `i0 = 'Y'` when SMS and WhatsApp counts both reach 0 after notifications are removed (`services/f.java:86`).
  `D.s()` (`D.java:2367-2376`) resets `i0` to `'N'` after about 3 status frames.
- `j0 = 'N'` on a missed call (`CallReceiverBroadcast.java:152`, `NotificationService.java:2233`).
  `j0 = 'Y'` and `u0 = true` when the call log has no unread missed calls (`activity/C0861v0.java:44-65`, a 1 s
  timer), or when a missed-call notification is removed (`NotificationService.java:244`).

Sample from the dead-code test packet (`services/g.java:19`): `"?31Y00021118370000000000000000"`, i.e. battery 1 bar,
charging, speed field FF, signal 2, time 11:18:37, [14]=i0, [15]=j0, [16..27]=FF.

---

## 5. Type `'4'`: Missed call

Builders: `CallReceiverBroadcast.e(count, name)` (`broadcaster/CallReceiverBroadcast.java:146-195`, phone) and
`NotificationService.q(name)` (`services/NotificationService.java:2198-2249`, WhatsApp; rate-limited to 1 per s).

Template: `"?4" + ("Y1"+name padded with NUL to 23 chars, or cut to 22) + 5×NUL`.

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'4'` | |
| 2 | 1 | 0xFF | |
| 3 | 1 | Missed-call count (`K.j` for phone, `K.k` for WhatsApp). **0 = clear** | binary |
| 4–23 | 20 | Caller name or number, NUL padded. Empty for a clear | ASCII |
| 24 | 1 | Source `'N'` phone / `'W'` WhatsApp | ASCII |
| 25–27 | 3 | 0xFF | |
| 28 | 1 | checksum | |
| 29 | 1 | 0x7F | |

Triggers:
- Phone: on RINGING → IDLE (missed) with call alerts on: `K.j++`, then `e(K.j, name)` (`CallReceiverBroadcast.java:520-556`).
- Missed-call notification removed (`NotificationService.f()`, `:239-277`): re-send with the recomputed count for the
  remaining callers, or `e(0,"")` to clear. For a WhatsApp missed call removed: `e(0,"")`.
- WhatsApp: a call notification that is not incoming/ongoing/group → `q(name)` with `K.k++`.
- Sent 3x, 200 ms apart. `e()` skips sending if `this.h` (auto-reject) is set.

---

## 6. Type `'5'`: Message notification (SMS / WhatsApp / calendar)

Builders: `IncomingSms.c(str)` (`broadcaster/IncomingSms.java:82-118`, SMS broadcast) and
`NotificationService.p(str, typeByte, kind, smsCount, waCount, removed)` (`services/NotificationService.java:2115-2196`).

Template: `"?5" + str(padded with NUL to 24 chars, or cut to 23) + typeChar + 3×NUL`. Here `str = "YY1" + senderName`.

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'5'` | |
| 2 | 1 | 0xFF | |
| 3 | 1 | `'Y'` (0x59) = new message posted, `'N'` (0x4E) = notification removed / count update (`p(..., removed=true)`). IncomingSms leaves the template's `'Y'` | ASCII |
| 4 | 1 | Unread count: SMS count `pojo.e.m0` or WhatsApp count `K.m`. For calendar: the SMS or WhatsApp count if either flag is set, else 0 | binary |
| 5–24 | 20 | Sender name, NUL padded. Empty for calendar | ASCII |
| 25 | 1 | Kind: `'N'` (0x4E) SMS, `'W'` (0x57) WhatsApp, `'X'` (0x58) calendar | ASCII |
| 26–27 | 2 | 0xFF | |
| 28 | 1 | checksum | |
| 29 | 1 | 0x7F | |

Notes:
- `IncomingSms` only sends for senders found in contacts (`androidx/work/impl/j.java:262-280`). Unknown numbers set
  `c="00"` and send nothing [C]. It also requires `D.U0` and SMS alerts on (`w.u()`).
- NotificationService handles WhatsApp (`com.whatsapp`, `com.whatsapp.w4b`), SMS apps and calendar. The calendar call
  is `p("X", 0x58, "calender", …)`; its trigger condition is mangled by jadx (calendar package plus a tachyon check) [?].
- Removing a message notification sends `p(..., removed=true)` with `[3]='N'` and the updated counts. When both counts
  reach 0, `i0='Y'` goes into the next status frame.
- Sent 3x, 200 ms apart.

---

## 7. Type `'6'`: Rider name / connection handshake

Builders: `C0939z.run()` first tick (`application/fragment/C0939z.java:42-77`) and `B0.E()`
(`application/fragment/B0.java:1048-1085`). Both are identical.

Template: `"?6" + name(padded with NUL to 23 chars) + 5×NUL`. The name is `user_data.name` from SharedPreferences.

| Off | Len | Meaning | Encoding |
|---|---|---|---|
| 0 | 1 | 0xA5 | |
| 1 | 1 | `'6'` | |
| 2–21 | 20 | Rider name, NUL padded (effectively max 20 chars) | ASCII/UTF-8 |
| 22–26 | 5 | 0xFF | |
| 27 | 1 | `'F'` (0x46) = **first connection to this cluster** (it differs from the stored `prev_cluster`), `'R'` (0x52) = **reconnect** to the same cluster (`K.s`, `services/d.java:60-64`, `activity/C0853r0.java:113-115`) | ASCII |
| 28 | 1 | checksum | |
| 29 | 1 | 0x7F | |

Timing: once at the start of each status-timer run (first tick, `a<=1`); the status frames follow. Also up to 5x at
navigation start.

---

## 8. Incoming frames (cluster → phone)

Path: notify char → `com/clj/fastble/bluetooth/a.java:26-48` → handler `androidx/localbroadcastmanager/content/a.java:330-341`.
The handler posts EventBus `pojo.C0942c{a = new String(value), b = notifyBytes}`.

**Only one incoming frame type is parsed anywhere:** `[0]=0xA5, [1]='7', [29]=0x7F`, with a valid checksum.
Handlers: `HomeScreenActivity.java:265-560`, `application/fragment/D.java:1565-1610` (also requires
`c0942c.a.length()==30`), `NavigationActivity.java:185-240`, `RouteActivity.java:281-310`,
`RiderProfileActivity.java:184-191`, `CreateProfileActivity.java:395-402` (parses but discards). No handler tests
any other `bArr[1]` value or any other length.

### 0x37 status frame layout

| Off | Len | Meaning | Encoding | Evidence |
|---|---|---|---|---|
| 0 | 1 | 0xA5 | | all |
| 1 | 1 | `'7'` | | all |
| 2–4 | 3 | Current vehicle speed, km/h | ASCII digits | `NavigationActivity:194` "Top_speed", `D:1579` |
| 5–10 | 6 | Odometer, km | ASCII digits, leading zeros stripped | `HomeScreen:274`, `D:1572`, saved as `odometer_value` |
| 11–16 | 6 | Trip A, `ddddd.d` (insert `.` before the last digit) | ASCII | `D:1581`, `D.H()`, `RouteActivity:287` "TripA" |
| 17–22 | 6 | Trip B, same format | ASCII | `D:1582` |
| 23 | 1 | **Not parsed by the app** (`0x59` / `'Y'` constant on V-Strom SX capture `stromrider-log-20261227-1208.txt`) | ASCII / ? | [?] |
| 24 | 1 | Fuel level bars `'0'..'6'` (`'1'`→1 … `'6'`→6, anything else 0). Also `byte-64` is computed as a % (EV battery SoC on e-ACCESS, i.e. 0x40 + SoC) [I] | ASCII / bin | `HomeScreen:282-301`, `D:1585-1606` |
| 25 | 1 | **Hardware-verified on V-Strom SX (62 frames):** Engine temperature in `°C` (unsigned, observed `29°C` cold start → `64°C` → `60°C` idle → `66°C` riding). Also matches `mrwick1/suzuki-connect-re` (Gixxer SF 150) | uint8 | **[C] live log** |
| 26–27 | 2 | `0xFF 0xFF` across all 62 V-Strom SX frames (no fuel consumption delta reported in 0.4 km capture). Original APK treats `[25..27]` as a 24-bit consumption counter, which falsely feeds temperature into fuel used | binary / unused | [?] |
| 28 | 1 | checksum (same rule incl. `K.g`) | | |
| 29 | 1 | 0x7F | | |

Interpretation of bytes 25–27 (`HomeScreenActivity.java:500-515`, `NavigationActivity.java:203-219`):
- Access-TFT / Burgman Street-TFT: `v / 10 / 2048`
- EV ("Energy Consumption" label, e-ACCESS): `v / 10000`
- Fuel models: `((v >> 11) + (v & 0x7FF) / 2048) / 10`, i.e. a 13.11 fixed-point value ÷10.
The app accumulates this per frame and divides distance (odometer delta) by it to get km/l or km/kWh, so it is
probably the fuel or energy used since the previous frame [I].
`RouteActivity.java:293` uses `substring(13,23)` (10 bits) instead of `(13,24)`, which is a bug, and does not use the
result anyway.

Low fuel: `V==0` (`[24]` not in `'1'..'6'`) triggers a "Low Fuel Level" TTS alert on non-e-ACCESS models
(`HomeScreen:305-330`).

---

## 9. Bugs and quirks in the original code (worth knowing when emulating)

1. **Rider name > 22 chars yields an 8-byte frame.** `"?6"+6×NUL` is 8 bytes. `bytes[22]=…` then throws
   ArrayIndexOutOfBoundsException, which is swallowed, and the half-built 8-byte array `A5 36 00 00 00 00 00 00` is
   still sent (`C0939z.java:54`, `B0.java:1059`).
2. **Every "too long" truncation branch builds a 29-byte array.** The padding loops produce 30 bytes, but the
   `substring` branches do not:
   - call `'2'` (`d()`/`r()`, name >20): 2+20+2+5 = 29
   - missed call `'4'` (`e()`/`q()`, `"Y1"+name` >22): 2+22+5 = 29
   - message `'5'` (`IncomingSms.c()`/`p()`, `"YY1"+name` >23): 2+23+1+3 = 29

   Writing `bytes[29]=127` then throws, the exception is swallowed, and a **29-byte frame with checksum at [28] and
   no 0x7F terminator** is sent. Contact names are cut to 19 chars first, so in practice this hits long raw numbers
   (>20 digits) or the non-ASCII name path (`_COROUTINE.a.p()`).
3. **UTF-8 length drift.** Templates go through `getBytes("UTF-8")`. Any surviving non-ASCII character (e.g. in the
   rider name, which is not sanitised) lengthens the array, shifts all fixed offsets, and the frame is no longer 30
   bytes.
4. **Status clock is 12-hour** (`"hhmmss"`) with no AM/PM. The `"000000"` → FF branch is unreachable.
5. **ETA overflow.** `this.n0.substring(0, 6);` discards its result (`B0.java:724`, `:747`), so an ETA string longer
   than 6 chars (locale-specific am/pm text) makes the nav frame longer than 30 bytes.
6. **Unmapped Mappls maneuver ids** (29, 32, 33, 42–44, 35, …) leave `e0` at the previous value, so the cluster keeps
   showing the old arrow.
7. `CallReceiverBroadcast.d()` uses `str2 != "2"` (reference comparison). It only works because both are interned
   literals.
8. Status path B sends signal "none" as binary 0x00 but other levels as ASCII `'1'..'3'`. Path B byte [2] is binary
   battery % only on TFT/e-ACCESS models.
9. The navigation main loop sends a frame every 200 ms (5 Hz) on top of the about 1 Hz status frames, and every
   alert/call/SMS frame is tripled. Writes come from several threads (Timer, Handler, broadcast receivers) with no
   app-level queue. Android allows only one outstanding GATT write, so overlapping writes probably fail
   (`writeCharacteristic` returns false) and are only logged [I].
10. `services/work` + `services/g` (hard-coded status heartbeat) is dead code. It is never enqueued.
11. `RouteActivity` decodes the consumption bytes with the wrong bit range (10 bits instead of 11).
12. The incoming-frame `String` built with the platform charset is used for the `length()==30` check in `D`. Bytes
    ≥0x80 become U+FFFD, which still gives 30 chars on Android, but this is fragile.

---

## 10. Minimal emulation checklist (for the replacement app)

1. Connect, `requestMtu(≥33)` (the app uses 250), enable notify on `svc[3].char[1]`, and write to `svc[3].char[0]`.
2. Pick the checksum polarity from the cluster name (`?AS..` → inverted, see §0).
3. Send `'6'` (rider name, `[27]='F'` on first pairing, `'R'` on reconnect).
4. Send `'3'` status about once per second (battery, signal, 12 h time, speed alert, flags; weather/temperature on
   non-AS clusters).
5. Event frames `'2'`, `'4'`, `'5'` (tripled, 200 ms apart) for calls, missed calls and messages.
6. While navigating, send `'1'` at 5 Hz with the icon from §2.2. End with 10 frames carrying `[24]='0'`.
7. Parse the incoming `'7'` frame for speed, odometer, trip A/B, fuel bars and consumption.
