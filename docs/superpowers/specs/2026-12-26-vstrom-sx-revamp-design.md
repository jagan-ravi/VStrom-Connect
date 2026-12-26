# RideLink for Suzuki V-Strom SX — Material 3 UI/UX Revamp & Feature Design

**Date:** 2026-12-26
**Scope:** Android app (`com.ridelink`), strictly focused on the **Suzuki V-Strom SX (`BM01`)**

## 1. Intent & Why

RideLink already handles BLE communication, raw packet logging, basic trip saving, and ride charts for the V-Strom SX. However, the current UI uses a flat dark-only palette, repeats a single bike icon for every tab, hides service reminders inside settings, shows Trip A and Trip B together without emphasizing estimated range or maintenance, discards trips under 1 km, cannot group multi-leg rides into named trips, and keeps all data local-only.

This revamp upgrades RideLink into a polished, Material 3-compliant riding & maintenance companion tailored to the V-Strom SX:
- Opens straight onto a **service-priority Dashboard** with bike health, fuel/range, and separate Trip A / Trip B cards.
- Tracks **real V-Strom SX service intervals** (including brake pads, chain lube, and part replacements) with proactive notifications showing what is pending next.
- Treats **every connect → disconnect** session as a trip leg and lets riders **combine legs into named trips**.
- Syncs data **offline-first to Firebase Firestore** (ready for `google-services.json`, working fully offline without it).

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- Full **Material 3** visual overhaul: Dynamic Color on Android 12+, full **Light & Dark** mode support, V-Strom SX amber/slate fallback palette, proper vector icons for all tabs and actions, M3 surface hierarchy (`surfaceContainerLowest`..`surfaceContainerHighest`), typography scale, ≥48dp touch targets, and edge-to-edge layout.
- **4-tab navigation**: **Dashboard** (launch), **Trips** (history, stats & combine), **Service** (schedule, parts, brake pads, chain lube), **Settings** (bike, alerts, cloud & packet log).
- **Dashboard as launch screen** displaying:
  - BLE connection status card (Connect / Choose / Stop) and active turn-by-turn navigation card when Google Maps is navigating.
  - Priority **Next Service Due** card/banner showing km/days remaining, urgency badge (`OK` / `Due soon` / `Overdue`), and the **pending items** due in that upcoming service.
  - Live speed (`km/h`), **ODO**, **Fuel** (`0–6` bars of the 12 L tank), and **Estimated Range** (based on actual average `km/l` from recorded trips, falling back to `34 km/l` real-world V-Strom SX baseline until enough fuel data exists, clearly labeled `est.`).
  - **Trip A** and **Trip B** as **two separate cards**.
  - **Battery Voltage / Health** and **Engine Temperature** cards displaying the latest **manual check log** reading + timestamp with a quick **Log** action (clearly labeled as manual entry).
  - **Part / Quick Maintenance highlights** (e.g., chain lube countdown, brake pad status).
- **Service & Maintenance Tracker** built around Suzuki V-Strom SX 250 intervals ("whichever comes first": km or time):
  - Default schedule items (all intervals editable by the user):
    - **Periodic Service** — 1st at 1,000 km / 30 days, then every **5,000 km / 6 months**
    - **Engine Oil** (10W-40 JASO MA2) — 1st at 1,000 km, then every **5,000 km / 6 months**
    - **Oil Filter** — 1st at 1,000 km, then every **10,000 km / 12 months** (alternate oil changes)
    - **Air Filter** — clean every 5,000 km, replace every **12,000 km / 12 months**
    - **Spark Plug** — inspect every 5,000 km, replace every **12,000 km / 12 months**
    - **Brake Pads — Front** — inspect every 5,000 km, replace interval default **15,000 km** (editable, with wear status note)
    - **Brake Pads — Rear** — inspect every 5,000 km, replace interval default **15,000 km** (editable, with wear status note)
    - **Chain Lube & Clean** — every **500 km / 30 days** (one-tap "Mark Lubed" action)
    - **Custom / Part Replacement** — user can log arbitrary part replacements (name, odometer, date, cost, notes).
  - Auto-computed **Pending for Upcoming Service** list: groups workshop items (`PERIODIC`, `FLUID_FILTER`, `IGNITION`, `BRAKES`, `CUSTOM`) that are overdue, due soon, or due at/before the next periodic service milestone. Short-cycle consumables (`chain_lube` — 500 km / 30 days) are **excluded** from the workshop checklist and shown in their own dedicated quick-maintenance chip/card with a one-tap **"Mark Lubed"** action *(design call — prevents chain lube from permanently cluttering the 5,000 km workshop list)*.
  - **Unset baseline safety *(design call)*:** If a `ServiceItem` has no `lastDoneOdometerKm` / `lastDoneAt` yet (e.g., fresh install on an already-ridden V-Strom SX), it is treated as **Needs baseline** — no false `OVERDUE` notification storm fires. The Service tab offers a quick **"Set baseline"** action (pre-filled with current ODO + today's date, and migrates any existing `prefs.nextServiceKm` directly onto `periodic`).
  - **Service History Log**: timestamped records of completed services, part replacements, brake pad checks/changes, and chain lubes (editable/deletable).
  - **Proactive notifications** on dedicated notification channels:
    - Periodic / Part / Brake Pad alerts when **≤500 km** or **≤14 days** remaining, or **overdue**.
    - Chain lube alerts when **≤50 km** remaining or **overdue**.
    - Deduplicated so the same item does not spam on every 1 Hz frame (notifies once per threshold crossing: `due_soon` and `overdue`, resets when marked done).
- **Trips, Combining & Stats**:
  - Every BLE **connect → disconnect** session that receives at least one `0x37` cluster frame is saved as a trip **even if distance < 1 km** (records start/end time, start/end odometer, fractional `distanceKm: Double` from `tripAKm` delta when non-negative/non-reset else odometer delta, max/avg speed, fuel used, and 2s time-series samples) *(design call — captures sub-1 km trips accurately using `tripAKm`'s 0.1 km precision while ignoring failed handshakes with zero telemetry)*.
  - Users can **delete** individual trips (if a deleted trip belongs to a `CombinedTrip`, it is removed from that group; if 0 legs remain, the `CombinedTrip` is deleted too).
  - Users can **multi-select ungrouped trips** and **combine** them into a **named Combined Trip** (`CombinedTrip` with user-given name, notes, creation date, list of member trip IDs, and aggregated distance, duration, max/avg speed, fuel used, and economy). A trip belongs to at most one `CombinedTrip` at a time. In `Trips → History`, member legs collapse under their `CombinedTrip` card and remain viewable/manageable inside its detail view; users can uncombine/rename/delete a combined trip *(design call)*.
  - Ride & history charts (from existing `StatsScreen` / `Charts.kt`, restyled to Material 3 tokens using the active color scheme) live inside the **Trips** tab via a segmented toggle (`History` | `Stats`).
  - CSV export continues to work for trips.
- **Cloud Sync (Firebase Firestore, offline-first)**:
  - Local persistence remains the immediate source of truth so every action works offline with zero latency.
  - Clean `CloudSyncRepository` abstraction backed by **Firebase Auth** (Google Sign-In + Anonymous sign-in option) and **Cloud Firestore** with offline persistence enabled.
  - **Graceful unconfigured state:** The Gradle build and app MUST compile and run cleanly when `app/google-services.json` is absent. Applying the `com.google.gms.google-services` plugin is gated on the file's existence; runtime checks detect whether Firebase is initialized and display a clear "Cloud not configured — drop in `google-services.json`" status in **Settings → Cloud Sync**.
  - `firestore.rules` authored via the `firestore-rules-author` specialist subagent scoping every document strictly under `/users/{uid}/...`.

### Non-Goals
- Decoding engine temperature or battery voltage from the BLE frame right now (user will supply a real packet capture later; we keep raw packet bytes `23, 25, 26, 27` clearly visible in the packet inspector).
- Supporting non-V-Strom-SX Suzuki models (`Access`, `Burgman`, `Avenis`, `Gixxer`, `e-ACCESS`).
- Multi-bike garage management (single V-Strom SX bike profile).
- Live background cloud streaming at 1 Hz (sync occurs on trip end, manual log/service change, combine/rename/delete, and manual "Sync now").
- Replacing Google Maps notification parsing with a bundled map SDK.

### Anti-Goals
- Never fabricate or silently simulate battery voltage or engine temperature as live sensor data (manual logs must always be labeled with the date/odometer recorded and "Manual").
- Never crash, block UI, or fail Gradle builds if `google-services.json` is missing or the device is offline (e.g., on the highway).
- Never drop or lose a user's recorded trip legs when creating or deleting a combined trip.
- Never repeat the same placeholder icon across bottom navigation tabs.

## 3. Constraints & Existing Context

- **Toolchain:** JDK 21, Gradle 9.8.1, AGP 9.4.1, Kotlin 2.4.21, Compose BOM `2026.09.00`, `minSdk 29`, `targetSdk 36`, `compileSdk 37.2`.
- **Existing BLE protocol:** 30-byte fixed frames (`0xA5`, type `'1'`–`'7'`, payload, checksum, `0x7F`), non-inverted checksum (`BM01`). Do not break `ClusterLink`, `Scanner`, `Protocol`, or `PhoneNotificationListener` framing behavior.
- **Permissions:** Add `android.permission.INTERNET` (required for Firebase Firestore sync) and `ACCESS_NETWORK_STATE`. Keep existing BLE, location, notification, phone, call-log, and contacts permissions.
- **Dependency minimalism:** Prefer Compose Material 3 + `material-icons-extended` (or crisp bundled vector drawables to keep APK small — builder call; bundled vectors keep APK tiny!) and existing JSON file persistence (`trips.json`, `maintenance.json`, `health_logs.json`, `combined_trips.json`) over pulling in Room/Hilt unless strictly needed.
- **Demo data:** Keep `DemoData` strictly gated behind `BuildConfig.DEBUG` so debug builds still seed realistic trips, a couple of service records, and manual health check logs for testing UI without hardware.

## 4. Decided Choices (User Confirmed)

1. **Cloud sync:** Offline-first local storage + Firebase Firestore wired up with Google/anonymous auth (ready for `google-services.json`).
2. **Engine temp & battery voltage:** Keep **both** as **manual check logs** until a real V-Strom SX packet capture is shared.
3. **Theme:** Material 3 with Dynamic Color (Android 12+), full Light & Dark mode, and V-Strom SX amber/slate fallback palette.
4. **Navigation:** 4 bottom tabs: **Dashboard**, **Trips** (history, stats & combine), **Service** (schedule, parts, brake pads, chain lube), **Settings** (bike, alerts, cloud & packet log).
5. **Trips & combining:** Keep every connect/disconnect trip (even `<1 km`) with delete; combining groups selected legs under a named trip while preserving individual leg details underneath.

## 5. Architecture & Data Design

### 5.1 Material 3 Theme & Navigation (`com.ridelink.ui.theme`)
- `RideLinkTheme(darkTheme = isSystemInDarkTheme(), dynamicColor = true)`:
  - Android 12+ (`SDK_INT >= 31`): `dynamicDarkColorScheme` / `dynamicLightColorScheme`.
  - Fallback palette (V-Strom SX inspired): warm **Amber/Gold** primary (`#D98200` light / `#FFB951` dark), **Slate/Teal** secondary, warm neutral surfaces.
  - Explicit `Typography` scale and `Shapes` tokens.
  - `ChartColors` migrated from hard-coded hex constants to `MaterialTheme.colorScheme` so charts adapt seamlessly to Light, Dark, and Dynamic Color.
- `NavigationBar` with 4 destinations using distinct vector icons (`drawable/ic_nav_dashboard.xml`, `ic_nav_trips.xml`, `ic_nav_service.xml`, `ic_nav_settings.xml` + outlined/filled states or tinting):
  1. `Dashboard` (`DashboardScreen`)
  2. `Trips` (`TripsHubScreen`: segmented button `History` | `Stats`, FAB or top bar action for `Combine`)
  3. `Service` (`ServiceScreen`: upcoming summary, filter/section for `Due`, `All Items`, `History`, FAB to log custom part replacement or service)
  4. `Settings` (`SettingsScreen`: bike card, last parked, rider & alerts, forwarding toggles, notification access, Cloud Sync section, and **Packet Log** sub-screen/sheet)

### 5.2 Data Models (`com.ridelink.data`)
- **Trip** (updated):
  - `id: String` (stable UUID, used for delete, combine references, and Firestore doc ID)
  - `startedAt`, `endedAt`, `startOdometerKm`, `endOdometerKm`, `distanceKm: Double` (from `tripAKm` delta when available, else integer odo delta), `maxSpeedKmh`, `avgSpeedKmh`, `fuelUsed`, `notes: String = ""`, `isDemo: Boolean = false`, `updatedAt: Long`, `deleted: Boolean = false`
  - Existing `trips.json` entries missing `id` / `distanceKm` / `updatedAt` migrate transparently on load.
- **CombinedTrip**:
  - `id: String` (UUID)
  - `name: String`
  - `tripIds: List<String>` (references individual `Trip.id` legs, ordered by `startedAt`)
  - `notes: String = ""`
  - `createdAt: Long`, `updatedAt: Long`, `deleted: Boolean = false`
  - Aggregated stats (computed live from non-deleted member legs so deleting/renaming stays consistent): total distance, total riding duration, max speed, weighted average moving speed, total fuel used, economy (`km/l`).
- **ServiceItem** (the schedule template + state):
  - `id: String` (`periodic`, `engine_oil`, `oil_filter`, `air_filter`, `spark_plug`, `brake_pad_front`, `brake_pad_rear`, `chain_lube`, or custom UUID)
  - `name: String`
  - `category: ServiceCategory` (`PERIODIC`, `FLUID_FILTER`, `IGNITION`, `BRAKES`, `DRIVETRAIN`, `CUSTOM`)
  - `intervalKm: Int?`, `intervalDays: Int?` (whichever comes first)
  - `firstIntervalKm: Int?`, `firstIntervalDays: Int?` (used when baseline is set to odometer `0` / new bike)
  - `soonThresholdKm: Int`, `soonThresholdDays: Int` (e.g., 500 km / 14 days; 50 km / 3 days for chain lube)
  - `lastDoneOdometerKm: Int?`, `lastDoneAt: Long?`
  - `notes: String = ""` (e.g., `"10W-40 JASO MA2"`, `"Inspect every 5,000 km"`)
  - `updatedAt: Long`, `deleted: Boolean = false`
- **ServiceRecord** (history entry):
  - `id: String` (UUID)
  - `itemId: String` (links to `ServiceItem.id`)
  - `itemName: String`
  - `category: ServiceCategory`
  - `action: String` (`Replaced`, `Serviced`, `Lubed`, `Inspected`, `Cleaned`)
  - `odometerKm: Int`
  - `timestamp: Long`
  - `cost: Double?`
  - `notes: String = ""`
  - `isDemo: Boolean = false`, `updatedAt: Long`, `deleted: Boolean = false`
- **HealthCheckLog** (manual checks for Battery Voltage & Engine Temp):
  - `id: String` (UUID)
  - `type: HealthMetric` (`BATTERY_VOLTAGE`, `ENGINE_TEMP`)
  - `value: Double` (`V` or `°C`)
  - `odometerKm: Int`
  - `timestamp: Long`
  - `notes: String = ""`
  - `isDemo: Boolean = false`, `updatedAt: Long`, `deleted: Boolean = false`
- **Tombstone sync invariant *(design call)*:** All 5 synced collections (`trips`, `combinedTrips`, `serviceItems`, `serviceRecords`, `healthLogs`) carry `updatedAt: Long` + `deleted: Boolean = false`. UI queries, stats, and `ServiceEvaluator` always filter `!deleted`; offline deletions never get resurrected by pull sync.
- **Range calculation** (`DashboardStats`):
  - `TANK_LITRES = 12.0`
  - `DEFAULT_MILEAGE_KMPL = 34.0` (V-Strom SX real-world baseline)
  - Remaining litres estimate from 6-bar fuel gauge: `fuelBars / 6.0 * 12.0` (when disconnected, uses last known fuel bars persisted in `Prefs`!).
  - Average mileage: calculated from saved trips that have `distanceKm > 0 && fuelUsed > 0.01`, falling back to `34.0 km/l` (flagging `isEstimatedBaseline = true` so the UI shows e.g. `~272 km (34 km/l est.)`).

### 5.3 Service Status & Notifications (`ServiceScheduler`)
- Pure Kotlin helper `ServiceEvaluator` computes for each `ServiceItem`:
  - `nextDueKm`, `nextDueAt`, `kmRemaining`, `daysRemaining`
  - `urgency`: `OK`, `DUE_SOON`, `OVERDUE`
  - `isPendingForUpcomingService`: true if overdue, due soon, or due at/before the next periodic service milestone.
- `RideService` checks `ServiceEvaluator` whenever odometer updates (and on service start) using two notification channels:
  - `service_alerts` (high priority): periodic service, oil, filters, spark plug, brake pads.
  - `maintenance_alerts` (default priority): chain lube reminders.
- Dedup state stored in `Prefs` (`notified_<itemId>_<level>`) and cleared automatically when that item is marked done.

### 5.4 Cloud Sync Architecture (`com.ridelink.cloud`)
- **Gradle gating (`app/build.gradle.kts`):**
  - Check `file("google-services.json").exists()` before applying `com.google.gms.google-services`.
  - Include `firebase-bom`, `firebase-firestore`, `firebase-auth` dependencies so the sync layer compiles cleanly regardless.
- **Firestore data layout** (per-user isolated):
  - `/users/{uid}/meta/profile` — rider name, last odometer, speed alert, last fuel bars, parked location, updatedAt
  - `/users/{uid}/trips/{tripId}` — trip summary (samples CSV stays local on device to keep Firestore docs small and fast, avoiding bloat; optional upload of compact summary)
  - `/users/{uid}/combinedTrips/{combinedId}` — combined trip metadata & leg IDs
  - `/users/{uid}/serviceItems/{itemId}` — custom/edited intervals & last-done state
  - `/users/{uid}/serviceRecords/{recordId}` — full service & part replacement history
  - `/users/{uid}/healthLogs/{logId}` — manual battery voltage & engine temp logs
- **Sync behavior:**
  - `FirebaseSyncManager` checks `FirebaseApp.getApps(context).isNotEmpty()`. When unconfigured, all calls are safe no-ops and UI reports `Cloud status: Not configured (add google-services.json)`.
  - When configured: supports **Continue as Guest (Anonymous)** or **Sign in with Google** (via Credential Manager / Google ID token flow), **Sync now**, **Last synced** timestamp, and automatic push/pull on key mutations.
  - **Auth transitions & demo safety *(design call)*:** Upgrading Guest → Google uses `linkWithCredential` to preserve the same UID and data (if that Google account already exists on another UID, switches UID and merges local records). First sign-in merges local and cloud docs per-record using `updatedAt` last-write-wins. Records flagged `isDemo = true` (debug builds only) are **never** uploaded to Firestore.
  - Conflict resolution: last-write-wins using `updatedAt` epoch millis with `deleted` tombstones.
- **Security rules (`firestore.rules`):** Delegated to `firestore-rules-author` subagent once approved for implementation.

### 5.5 Packet Inspector Enhancements (for future engine temp verification)
- In the **Packet Log** screen (inside Settings), highlight raw bytes `[23]`, `[25]`, `[26]`, `[27]` in decimal + hex for incoming `0x37` cluster frames so the user can easily spot which byte tracks engine temp on their V-Strom SX when they capture packets later.

## 6. Left to the Builder

- Exact icon paths (compact bundled Material vector drawables vs `material-icons-extended` — prefer bundled drawables to keep the APK lightweight, matching RideLink's "small APK" ethos).
- Exact spacing, card corner radii, and animation transitions within Material 3 guidelines.
- Whether to use `StateFlow` inside singleton stores (`TripRepository`, `MaintenanceStore`, `HealthLogStore`) matching the existing `RideStore` pattern (recommended — keeps architecture simple and consistent with the codebase).
- Unit test coverage for `ServiceEvaluator`, `CombinedTrip` aggregation, range estimation, JSON migration of legacy `trips.json`, and existing `ProtocolTest`.
- Exact Credential Manager / Google Sign-In helper wiring (keeping anonymous sign-in working smoothly out of the box when `google-services.json` is dropped in).
