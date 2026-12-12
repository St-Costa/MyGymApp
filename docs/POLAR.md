# Polar H10 subsystem

Phase 208 recovery changes: the HR watchdog also times out a subscription that
never delivered its first sample, using subscription start as its anchor. Raw ECG
restart retains the first contiguous segment because MYGMECG1 cannot represent
gaps; live streaming can resume, but full segmented raw recording requires server
support. Scale connection/discovery/subscription has a 30-second deadline and only
publishes CONNECTED after a successful CCCD acknowledgement.

MyGymApp integrates with a Polar H10 chest strap to record real-time heart rate, ECG, HRV, recovery, and training-load metrics. This document describes how the pieces fit together; the step-by-step development guide with formulas and references lives in [polar/implementation-guide.md](polar/implementation-guide.md).

## Components

```
data/polar/
├── PolarManager.kt         — BLE lifecycle + StateFlow facade for the whole subsystem
├── EcgRecorder.kt          — Writes raw ECG samples to disk
├── EcgAnalyzer.kt          — Post-session analysis of a recorded file (Pan-Tompkins + arrhythmia)
├── LiveEcgAnalyzer.kt      — Incremental analyzer that updates while streaming
├── UserProfile.kt          — Birth year / weight / sex / height (for Keytel, TRIMP, VO2max, HR zones)
├── HrZoneCalculator.kt     — Live %HRR (Karvonen) Z1-Z5 zone boundaries + max-HR estimate
├── HrZoneTracker.kt        — In-memory per-session time-in-zone accumulator
└── (CardioTrendLoader.kt lives under data/repository/)

ui/service/
└── PolarStreamingService.kt  — Foreground service (connectedDevice type)

ui/screen/heartrate/           — Heart rate screen (pairing + live metrics + trends)
ui/components/HeartRateBar.kt  — In-workout HR + TRIMP + zone chip (no calories, no recovery semaphore)
ui/components/HrZoneTraceChart.kt — Live ~90s %HRR trace over proportional zone bands
ui/components/LiveEcgCard.kt   — Live ECG waveform + beat counter
ui/components/CardioTrendSection.kt — 4-week cardio self-diagnosis card
```

## PolarManager: the facade

[PolarManager](../app/src/main/java/com/mygymapp/data/polar/PolarManager.kt) is the only thing the rest of the app touches. It owns the `PolarBleApi` instance, exposes a read-only view of every derived metric as a `StateFlow`, and encapsulates all the RxJava plumbing.

### Exposed state

| StateFlow | Type | Updated on | Consumed by |
|---|---|---|---|
| `connectionState` | `DISCONNECTED` / `CONNECTING` / `CONNECTED` | SDK callbacks | raw BLE state; prefer `linkStatus` in UI |
| `receivingData` | `Boolean` | HR sample (`true`) / data watchdog after `DATA_STALE_MS` 5s (`false`) | display hint only — never touches the connection |
| `linkStatus` | `PolarLinkStatus` = `CONNECTED` / `NO_SIGNAL` / `CONNECTING` / `STANDBY` / `DISCONNECTED` | `combine(connectionState, receivingData, hrStandby)` | every Polar-aware screen, via shared `PolarLinkStatusIcon`. `NO_SIGNAL` = link up but strap silent (taken off / powered off); Android still owns the real BLE teardown/reconnect. `STANDBY` = link up but streams intentionally paused to save battery (see "HR-stream standby" below) |
| `discoveredDevices` | `List<PolarDeviceInfo>` | During scan | Device picker |
| `isScanning` | `Boolean` | `startScan` / `stopScan` | Spinner |
| `heartRate` | `Int?` | Every HR sample | HeartRateBar, status-bar notification |
| `batteryLevel` | `Int?` | SDK callback | UI indicator |
| `batteryLife` | `BatteryLifeState?` | Seeded on battery callback; advanced by connected-time spans (disconnect flush + 5-min heartbeat) | Connection-screen "N h attive · N gg" next to the % ([BatteryLifeRepository](../app/src/main/java/com/mygymapp/data/polar/BatteryLifeRepository.kt)) |
| `rmssd` | `Double?` | During recovery tracking | HR bar secondary line |
| `sessionCalories` | `Double` | Every HR sample (Keytel) | Session summary + session save (not shown during exercise execution) |
| `sessionTrimp` | `Double` | Every HR sample (Banister) | HR bar + session save |
| `liveHrrLast` | `Int?` | 60s after each detected peak | HR bar HRR badge |
| `readinessResult` | `ReadinessResult` | 60s measurement + baseline | HR screen readiness card |
| `vo2max` | `Double?` | End of readiness (Uth) | HR screen + session save |
| `ecgWaveform` | `IntArray` (~520 samples) | Every ECG block (~100 ms) | LiveEcgCard canvas |
| `liveEcgSnapshot` | beats/regular%/PAC/pause/irregular | Every ECG block | LiveEcgCard counters |
| `liveCardiacDrift` | `Double` (BPM / min) | Every 30s of HR history | LiveEcgCard drift line |
| `currentHrZone` | `HrZone?` | Every HR sample (once resolved) | HeartRateBar zone chip |
| `currentHrZonePercent` | `Int` | Every HR sample | HeartRateBar zone chip ("Z3 · 74%") |
| `hrZoneMinutes` | `HrZoneMinutes` | Every HR sample | HeartRateBar time-in-zone bar |
| `hrZoneTracePercents` | `List<Int>` (~90s of %HRR) | Every HR sample | HrZoneTraceChart (routine + cardio screens) |

All flows are hot and survive the `HeartRateViewModel` lifecycle — they live on the `@Singleton` manager, not on the VM.

## Lifecycle flows

### HR-stream standby (battery saving)

Outside the two windows that actually need live data — the 60 s readiness measurement and
an active session — the strap used to keep pushing HR notifications (~1 Hz) for nothing
(ECG was already session-only). `PolarManager` now parks the HR stream automatically while
keeping the BLE link up:

- `enterHrStandby()` unsubscribes from HR notifications when CONNECTED and fully idle; it
  is called when readiness finishes (both the success and the not-enough-data paths), on
  both auto-readiness skip paths (already measured today / afternoon past the cutoff), and
  in `stopHrSeriesCapture()`. It never interrupts readiness or a session, and never touches
  the link itself.
- `ensureHrStreaming()` (re)subscribes on `startHrSeriesCapture()` and
  `startReadinessMeasurement()`; `resumeLiveHr()` is the manual entry point behind the HR
  screen's "Riattiva BPM live" button. Opening the HR screen does *not* resume by itself,
  or standby would never hold. A reconnect whose `FEATURE_HR` becomes ready while idle
  stays parked; with a session/readiness in progress it subscribes as before.
- The state surfaces as a new `PolarLinkStatus.STANDBY` (wins over the data flag, so idle
  never renders as the ⚠️ `NO_SIGNAL` fault) with its own icon/label; `HeartRateBar` and
  `LiveEcgCard` stay hidden in standby, and the foreground-service notification switches
  to "Standby · stream in pausa" without ever resurrecting a notification `forceStop()`
  just removed (guarded by an `isRunning` flag).
- Explicit live-data requests always resume first: session/readiness start, the HR
  screen's "Riattiva BPM live" button (`resumeLiveHr()`), and both Options debug actions
  (debug ECG recording, Polar self-test — the latter would otherwise collect zero samples
  and misreport a parked strap as silent).

### Scan → connect → session

**Screen-off connection.** Android throttles/stops background BLE scans when the
screen turns off unless the app holds a foreground service. While the HeartRate
(connection) screen is composed, `HeartRateScreen` calls
`PolarManager.holdScanForeground()`: the scan-only mode of
`PolarStreamingService` ("Searching for Polar…") keeps the process foreground, so
a known strap that is switched on while the phone is locked is found and
connected without waking the screen. The service is handed over to the normal
HR/connecting state on `deviceConnected`, and `releaseScanForeground()` on
dispose stops it if no link is live/pending. While the screen is held open, an
involuntary out-of-session drop (strap switched off / out of range) restarts the
scan instead of waiting for the next unlock; a user-initiated disconnect does not.
The global auto-scan from
`AppNavigation`/`MainScreen` is unchanged and remains best-effort with the screen
off — the guarantee is scoped to the connection screen, where the user is
explicitly waiting for the strap. The readiness start/end beep is already global
(`PolarManager.signalReadiness()`), so it fires in this path too.

```
startScan()  ──► api.searchForDevice()  ──► _discoveredDevices updates
                                          │
user taps device                          │
     │                                    │
     ▼                                    │
connectToDevice(id)  ─► SDK callback deviceConnected()
                              │
                              ├─► reset sessionCalories / sessionTrimp
                              ├─► startReadinessMeasurement() (60s)
                              ├─► PolarStreamingService.start() (foreground)
                              └─► startHrStreaming(id)
```

### HRV readiness (60s after connect)

The automatic on-connect measurement is gated by `PolarManager.maybeStartAutoReadinessMeasurement()`:
it only starts before **10:00 local time**, and only if no readiness event has been persisted
yet **today** (`ReadinessRepository.getLatestForDate()`) — so disconnecting and reconnecting the
strap later the same day reuses today's earlier result (loaded back into `readinessResult`/
`vo2max`/`restingHr`) instead of re-measuring. Outside the time window with no prior measurement,
`readinessResult` is set to `NO_BASELINE` (`secondsRemaining = 0`) rather than left at its
`MEASURING` default, so the UI shows a definite "not measured today" state instead of a
countdown that never ticks. This gating only applies to the automatic first-connect trigger; a
mid-session reconnect never re-measures regardless of time (see `hrSeriesActive` check below).

1. RR intervals accumulate from each `PolarHrData` sample.
2. Min HR is tracked as the session resting HR estimate.
3. At 60s:
   - Artifacts (Δ > 20% from median) are filtered out.
   - LnRMSSD is computed over the remaining RR intervals.
   - The rolling **14-sample LnRMSSD baseline is read back from the persisted
     `readiness/*.md` files** (`ReadinessRepository.getLnRmssdHistory()`, trimmed by
     `HrvBaselineCalculator.lnRmssdBaseline()`) — *not* a `SharedPreferences` mirror.
     Since today's `.md` isn't written until step 6, the history == "prior measurements",
     matching the old load-before-save ordering.
   - Z-score vs baseline → one of `DELOAD_RECOMMENDED` / `LIGHT_DAY` / `NORMAL` / `GOOD` /
     `PEAK` (`HrvBaselineCalculator.classify()`, thresholds `< -1.5 / < -1.0 / < 1.0 / > 1.5`).
   - Fewer than 7 prior measurements ⇒ `NO_BASELINE` ("Collecting baseline data (n/7 days)").
4. The rolling 7-reading HRrest baseline is likewise derived from the `.md` history
   (`getRestingHrHistory()` + today's value, trimmed by `HrvBaselineCalculator.hrRestBaseline()`).
5. VO2max is estimated via the Uth-Sørensen-Overgaard formula using `HRmax` (Tanaka) and `min(HRrest)` over the last 7 readings (falls back to today's value when the baseline is shorter). Using the 7-reading minimum reduces day-to-day noise (caffeine, sleep, stress) vs. picking a single session's value.
6. The `ReadinessEvent` is persisted as `readiness/{id}.md` and enqueued for sync. This
   file **is** the baseline for the next measurement — there is no separate store to keep
   in sync, and it rides along in the backup tar and the sync pipeline like every other
   record (Phase 94; before that the baseline lived only in a wipeable
   `SharedPreferences("hrv_baseline")` and was lost on any partial restore / reinstall).

Formula details and references in [polar/implementation-guide.md](polar/implementation-guide.md).

### Daily step average (piggybacks on readiness)

`PolarManager.finishReadinessMeasurement()` also takes one best-effort reading of step data
from Health Connect (unrelated to the Polar strap — `data/steps/`, not `data/polar/`; not
the raw `TYPE_STEP_COUNTER` sensor either, see SYNC.md for why) and folds it into the same
`ReadinessEvent` as `stepsAvgPerDay`/`stepsDaysSpanned`, plus `stepsPreviousDay` —
yesterday's complete calendar-day total, which is what the readiness box actually shows. It's here rather than in its own
section because it rides on the readiness trigger for the same reason described in
SYNC.md: the morning readiness test is the app's one guaranteed daily touchpoint, so
there's no separate trigger worth building. Full field semantics and the sync wire format:
[SYNC.md § Daily step average](SYNC.md#daily-step-average).

### ECG streaming

ECG follows a separate stream (`FEATURE_POLAR_ONLINE_STREAMING`), requested on top of HR.

```
ActiveRoutineViewModel.init
    │
    └─► startEcgRecording(sessionId)
            │
           ├─ feature ready?  yes ─► startEcgStreamingInternal(deviceId, sessionId)
           │                          ├─ LiveEcgAnalyzer.reset()
           │                          ├─ EcgRecorder.start(sessionId, ts = wall-clock ns epoch —
           │                          │   never nanoTime; the server maps cardio blocks via ts)
            │                          ├─ request max settings (130 Hz on H10)
            │                          └─ subscribe → for each sample:
            │                                 recorder.write(µV)
            │                                 liveAnalyzer.onSample(µV)
            │                                 waveformBuffer += µV (cap 520)
            │                                 every ~100ms emit _ecgWaveform + _liveEcgSnapshot
            │
            └─ feature not ready?  queue in pendingEcgSessionId, start on SDK ready callback
```

Stream errors trigger an auto-restart via `ecgRestartHandler` with a ≤2 s back-off. The restart is skipped if the device has disconnected or the session is no longer active.

**Escalation to reconnect.** Plain restarts can't clear a sensor stuck in a stale PMD state — most notably `ERROR_ALREADY_IN_STATE`, where the H10 thinks it is still streaming after an Rx `dispose()` that never sent a STOP. Retrying `REQUEST_MEASUREMENT_START` then fails identically forever (observed 2026-07-08: a full session logged nothing but a ~2 s restart→`ALREADY_IN_STATE` loop and a 20-byte ECG file). So: `ALREADY_IN_STATE` escalates immediately, and any other error/silent-hang escalates after `ECG_MAX_RESTARTS` (3) consecutive restarts with no sample. `escalateEcgRecovery()` disposes the stream and calls `api.disconnectFromDevice()`; because the disconnect isn't user-initiated and a session is active, the involuntary-drop reconnect loop kicks in, `activeEcgSessionId` is mirrored into `pendingEcgSessionId`, and ECG restarts cleanly once `FEATURE_POLAR_ONLINE_STREAMING` is ready again. `ecgRestartAttempts` resets on any real sample and on a fresh `startEcgRecording()`.

### Post-session analysis

Deep ECG analysis (Pan-Tompkins QRS detection, RMSSD/SDNN/pNN50/Poincaré, arrhythmia
markers) no longer runs on the phone at all — it moved server-side (see
[SYNC.md](SYNC.md#fourth-record-type-raw-ecg)). `EcgAnalyzer`/`PolarManager.analyzeSessionEcg()`
still exist in the codebase (harmless, unused) but `ActiveRoutineViewModel` no longer calls
them. The phone only computes and shows two metrics that are cheap and don't require the
recorded waveform at all: **resting HR** and **VO2max**, both derived from live HR/readiness
tracking during the session (see "HRV readiness" above), not from the `.ecg` file. TRIMP and
kcal (Banister/Keytel) also keep being computed continuously during the session and shown,
unchanged. Cardiac drift and HRR (below) are cheap HR-series computations, not deep
waveform analysis, and also keep running locally.

On session completion (or abandon), `ActiveRoutineViewModel`:

1. Calls `PolarManager.stopEcgRecording()` → `EcgRecorder.close()`.
2. Saves `restingHr` (`PolarManager.sessionRestingHr()`), `hrr60s`
   (`PolarManager.averageHrr60s()`), and `cardiacDriftBpmMin`
   (`PolarManager.cardiacDriftBpmPerMinute()`) into the session's YAML frontmatter.
   `vo2max`/`sessionCalories`/`sessionTrimp` are saved earlier, in `finalizeSession()`.
3. Raw file handling depends on whether server sync is configured (see
   [SYNC.md](SYNC.md#fourth-record-type-raw-ecg)):
   - **Sync configured (end-of-session upload is forced)**: the raw `ecg/{sessionId}.ecg` file is queued in
     `EcgSyncLedgerRepository` and uploaded (gzip-compressed) to the server, which runs the
     deep analysis described above — more CPU than a phone, potentially ML/LLM-assisted
     interpretation, and comparison against the user's full history rather than one
     isolated session. Results live server-side only (`MyGymApp_server`); the phone never
     receives them back. The local file is deleted only once `EcgSyncWorker` confirms the
     upload succeeded. If the server stays unreachable for 30 days, the pending entry
     expires and the file is deleted anyway (`EcgSyncLedgerRepository.expireStale()`) to
     bound local storage growth — that session's raw waveform is then unrecoverable, with
     no local-analysis fallback of any kind (the deep metrics no longer exist on the phone
     at all).
   - **Sync not configured**: the raw waveform is deleted immediately — with no
     local analysis and no server to send it to, nothing on the phone would ever consume
     it.

### Cardio blocks

`ExerciseType.CARDIO` (`ui/screen/cardioexercise/CardioExerciseViewModel.kt`) lets a session
mark "this part is cardio" explicitly instead of the whole session being one undifferentiated
HR stream. A cardio exercise (e.g. "Corsa leggera", "Bici" — catalog entries like any other
`Exercise`, created via the normal exercise editor) has no pre-configured sets: instead,
`CardioExerciseScreen` shows "Inizia" / "Termina", and each press cycle appends
one `ExerciseSet.Cardio` block (`startedAt`/`endedAt`/`avgHr`/`maxHr`) to that exercise's
`sets` — see [STORAGE.md](STORAGE.md#workout-session-historyyyyymmyyyy-mm-dd_routineid_sessionidmd)
for the YAML shape. Several blocks are supported per session (different cardio types, or the
same one resumed later after e.g. stretching in between).

- **HR tracking**: `CardioExerciseViewModel` collects `PolarManager.heartRate` while a block
  is running and accumulates avg/max locally, in the ViewModel — not in `PolarManager` itself,
  since a block is a concept of the exercise/session, not of the Polar subsystem. No new
  `PolarManager` methods were needed for this: it reads `heartRate` the same way `HeartRateBar`
  already does.
- **Configured-duration countdown, not a count-up stopwatch**: `RoutineExercise
  .timePerSetSeconds` is repurposed for CARDIO as a single total block duration (set in
  `RoutineEditScreen`'s "Durata cardio" picker, minutes), fetched by `CardioExerciseViewModel`
  from the owning routine the same way `SupersetViewModel` fetches rep ranges (including the
  fixed-daily-routine special case). `startBlock()` counts *down* from that value once
  every second and **keeps going past zero into negative/overtime** rather than
  auto-stopping — the countdown is a pacing aid, not an enforced cutoff; only an explicit
  "Termina" tap ends the block (`stopBlock()`). If the routine exercise has no
  configured duration (`timePerSetSeconds == 0`), the countdown just starts at 0 and
  free-runs into overtime immediately — no separate count-up mode.
- **Duration is set per routine only**, in `RoutineEditScreen`'s "Durata cardio" picker —
  no catalog-level default on `Exercise` itself (tried and reverted; see CHANGELOG.md).
  Long-press either +/− button to step by 10 minutes at once (`ScrollPickerInput`'s
  `longPressRepeatStep`, same widget/behavior as the weight picker on strength sets).
- **Never left half-open**: an `ExerciseSet.Cardio` with a blank `endedAt` is never persisted
  against an exercise marked `completed`. `completeExercise()` force-closes a still-running
  block before saving. A block left running because the app died mid-session (not a clean
  "Termina") is instead closed silently the next time the screen opens
  (`CardioExerciseViewModel.init`), same "don't leave inconsistent state lying around" spirit
  as the ghost-session guard (see [CONVENTIONS.md](CONVENTIONS.md#ghost-session-prevention)).
- **Tonnage**: `excludeFromTonnage` is always `true` for CARDIO, regardless of section
  (warmup/daily/normal) — cardio work never contributes to tonnage math.
- **No superset**: a cardio exercise can never be linked into a superset —
  `RoutineEditScreen`'s "Superset" button never shows for one (superset pairing is
  strictly FORZA/STRETCH; `SupersetViewModel`/`SupersetScreen` only know how to interleave
  reps/weight or timeSeconds/done).
- **Schermo acceso durante il blocco**: `CardioExerciseScreen` imposta
  `view.keepScreenOn` finché `isBlockRunning` è vero (rilasciato in `onDispose`) —
  lo schermo non va in standby mentre il timer gira. Nessun permesso extra (niente
  WakeLock); fuori dal blocco il comportamento torna quello di sistema.
- **History**: `CardioExerciseScreen` shows a small panel of past sessions for the same
  `exerciseId`, reusing `WorkoutRepository.getSessionsForExercise()` unchanged (no new
  repository) — aggregated inline (summed block duration, averaged `avgHr`, maxed `maxHr`
  across blocks), the same "repository exposes raw data, ViewModel aggregates inline" pattern
  used throughout the app.
- **ECG correlation, no binary format change**: the raw `.ecg` file stays one continuous
  stream per session, exactly as before — `EcgRecorder`/`startEcgRecording`/
  `stopEcgRecording` are untouched. The sync server instead derives cardio-block sample
  ranges after the fact, by combining the block's absolute `startedAt`/`endedAt` (from the
  synced session YAML, `/v1/sessions`) with the `.ecg` file's own `startTimestamp`+
  `sampleRate` header (from `/v1/ecg`) for the same `sessionId` — see
  [SYNC.md](SYNC.md#fourth-record-type-raw-ecg).

### HRR (heart rate recovery)

PolarManager watches a rolling window for automatic peak detection:

1. Rolling 8-sample HR window detects a rising → falling transition.
2. Peaks qualify only if at least `PEAK_MIN_RISE_BPM` (15) above the current resting HR; separately, an HRR-specific peak must clear the stricter `HRR_PEAK_MIN_RISE_BPM` (25) and `HRR_PEAK_MIN_HRMAX_FRACTION` (60% of HRmax) thresholds, debounced `HRR_QUEUE_DEBOUNCE_MS` (90 s) apart, before it's queued for HRR at all.
3. Qualified peaks are queued as `(peakHr, timestamp)`.
4. 60 s after each peak: before accepting it, `isMonotonicRecovery()` walks the raw `hrSeries` samples between peak and peak+60s tracking a running minimum; if HR ever rebounds more than `HRR_REBOUND_TOLERANCE_BPM` (8 — the on-device raw-sample equivalent of the server's 5 bpm, tuned looser because `hrSeries` is unsmoothed) above that running minimum, the user likely resumed activity (another exercise, walking, talking) rather than actually resting, and the delta is discarded instead of averaged in. Mirrors `_hr_recovery_at`'s rebound check in `MyGymApp_server/app/ecg_analysis.py`. The pure walk lives in `isMonotonicHrRecovery()` (`data/polar/HrRecoveryMonotonicity.kt`), split out for unit testing.
5. Otherwise, `delta = peakHr − currentHr` is appended to `hrrDeltas` and emitted via `_liveHrrLast`. Discarded deltas increment `hrrDeltasDiscarded`, exposed via `PolarManager.hrrDiscardedCount()` and logged (tag `PolarManager`/`ActiveRoutineVM`) at session end so it's visible how often a session's "recovery" windows weren't actually passive rest.
6. Session average (`averageHrr60s()`, over only the accepted deltas) is saved as `hrr60s` in the session file.

The trigger/settlement/exit rules around this walk are the pure `peakTrigger` / `settleHrrPeak` / `hasRecovered` / `clampSampleMinutes` in `data/polar/HrrDecisions.kt` (ISM-11, tested in `HrrDecisionsTest`) — `PolarManager` only executes them; thresholds stay its constants and are passed in.

### Cardiac drift

`startHrSeriesCapture()` is called by `ActiveRoutineViewModel.init` and appends every HR sample as `(elapsedMs, hr)` into an `ArrayDeque` capped at `HR_SERIES_MAX_ENTRIES = 28 800` (~8 h at 1 Hz). The cap is a safety net against lifecycle bugs that would otherwise let the series grow unbounded — real sessions are orders of magnitude shorter. Every 30 s, a linear regression on the series gives BPM/minute (positive = drift up, a proxy for dehydration / early fatigue). Requires ≥5 min and ≥60 samples before the regression runs.

### Live HR-zone widget

Pure on-device, real-time counterpart to the sync server's retrospective
`compute_hr_zone_minutes` (see [SYNC.md](SYNC.md) and the server repo's
`app/ecg_analysis.py`/`ECG_ADVANCED_ANALYSIS.md` §6) — no server round-trip, computed
entirely from data already local: birth year, resting HR from readiness, and the
live BPM stream.

- **Zone math**: `HrZoneCalculator` — %HRR (Karvonen), same formula the server uses.
  `max_hr` = unweighted mean of Fox/Tanaka/Gulati age-based formulas, computed from
  `UserProfile.effectiveAge` — recomputed from `UserProfile.birthYear` each time (falls back
  to a fixed default age until birth year is set — there is no separate manually-entered age
  field) — never derived from the phone's own peak-HR data (see the design doc for why:
  a resistance-training peak isn't a controlled maximal test). `resting_hr` = today's
  readiness measurement if one exists, else a 7-day trailing average
  (`ReadinessRepository.getRecentAverageRestingHr()`), else `null` — with no resting HR
  at all, `HrZoneCalculator` falls back to plain %HRmax rather than blocking the widget.
- **Accumulation**: `HrZoneTracker`, one instance per `PolarManager`, reset in
  `startHrSeriesCapture()` alongside the other per-session counters. On every HR sample,
  attributes the elapsed time since the previous tick to the *previous* tick's zone (same
  coarse-but-standard approach as the server's retrospective version). In-memory only —
  not persisted; the server-side ECG-derived analysis after sync remains the durable
  historical record.
- **Resolution timing**: `resolveHrZoneCalculator()` runs on `readinessScope` (fire-and-
  forget, same scope used for readiness persistence) when a session starts, since reading
  readiness history is suspendable IO. `currentHrZone` stays `null` until it completes —
  typically sub-second.
- **UI**: `HeartRateBar` shows a small colored zone chip ("Z3 · 74%") plus a thin stacked
  bar of per-zone minutes so far, using the same zone palette as the server dashboard's
  "Time in HR zone" chart (see `hrZoneColor` in `HeartRateBar.kt`). Auto-hides along with
  the rest of the bar when Polar isn't connected.

### Calories & TRIMP

Accumulated on every HR sample:

- **Keytel** for calorie estimation — gender-specific formula using HR, weight, and `UserProfile.effectiveAge` (derived from birth year); integrated over time since the previous sample.
- **Banister TRIMP** — `duration × HRR_fraction × exp(k × HRR_fraction)`, with `k` gender-adjusted.

Both reset to 0 at session start (`startHrSeriesCapture()`) — not on connect, so a mid-session BLE reconnect doesn't wipe accumulated calories/TRIMP; a fresh (pre-session) connect also resets them as a convenience. Saved in the session on completion.

## Configuration & persistence

- **User profile** (`gymdata/exercises/_settings.md`, Phase 118 — the old `SharedPreferences("user_profile")` was wiped by a baseline-profile run and is only a one-time migration source now): `birthYear` (absent if unset — the sole source of age via `UserProfile.effectiveAge`, no separate age field), `weightKg`, `isMale`, `heightCm`. Set `birthYear` before Keytel / TRIMP / VO2max / BIA body-fat % give sensible numbers — until then `effectiveAge` falls back to a fixed default (30) so formulas never crash, they just use a placeholder. See [UserProfile.kt](../app/src/main/java/com/mygymapp/data/polar/UserProfile.kt). `weightKg` is written only by the VitaFit scale integration (`BleScaleManager.maybeSaveWeighIn()`) — no manual entry exists. `UserProfileRepository.get()` serves an in-memory cache (`refresh()` after a server restore), so Keytel calories always reflect the most recent scale weigh-in regardless of which screen is open when it happens.
- **HRV baseline**: *no dedicated store* (Phase 94). Derived on demand from the persisted
  `readiness/*.md` files — last 14 `lnRmssd` values for the z-score, last 7 `restingHr` for
  the VO2max window. See `HrvBaselineCalculator`. A leftover `hrv_baseline.xml` from an old
  install is ignored.
- **ECG files** are ephemeral — see [STORAGE.md](STORAGE.md#raw-ecg-ecgsessionidecg).

## Permissions & services

Manifest ([AndroidManifest.xml](../app/src/main/AndroidManifest.xml)):

- `BLUETOOTH_SCAN` with `neverForLocation` + `BLUETOOTH_CONNECT` — runtime permissions on API ≥ 31.
- Legacy `BLUETOOTH` / `BLUETOOTH_ADMIN` / `ACCESS_FINE_LOCATION` with `maxSdkVersion="30"` for Android 8–11.
- `FOREGROUND_SERVICE_CONNECTED_DEVICE` — required on API ≥ 34 for `PolarStreamingService`.

[PolarStreamingService](../app/src/main/java/com/mygymapp/ui/service/PolarStreamingService.kt) keeps a persistent notification alive while a device is connected, so the BLE connection and HR logging survive screen-off. Notification text is updated by broadcasting an intent — no Binder — throttled to at most every ~5 s (or a ≥5 BPM jump) via `HrNotificationThrottle`, and every entry point is background-start-safe (Phase 142).

## UI integration

- **HeartRateScreen** wires ~9 PolarManager flows into a single UI state via `combine(...)` in `HeartRateViewModel`. It handles pairing, readiness display, VO2max, cardio-trend cards (from [CardioMetricsTrendLoader](../app/src/main/java/com/mygymapp/data/repository/CardioMetricsTrendLoader.kt): Resting HR, HRR 60s, VO2max line charts — the deeper RMSSD/SDNN/Poincaré/AFib analysis is server-side only) and self-diagnosis.
- **HeartRateBar** is rendered at the top of every exercise screen. It auto-hides when the device isn't connected. Also shows the live HR-zone chip + time-in-zone bar (see above).
- **LiveEcgCard** is shown only during an active session (on HeartRateScreen only if a session is running). The waveform is a custom Canvas fed by `ecgWaveform`.

## Testing

Manual checklist: [polar/testing-checklist.md](polar/testing-checklist.md).

## Further reading

- [polar/implementation-guide.md](polar/implementation-guide.md) — research notes + formulas (~2000 lines)
- [polar/testing-checklist.md](polar/testing-checklist.md) — session checklist
