# Architecture

High-level map of the codebase. For per-file details read the source — this document exists to tell you **where to look**.

## Stack

| Layer | Technology |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose + Material3 (dark only) |
| DI | Hilt |
| Navigation | Compose Navigation (single Activity) |
| YAML | snakeyaml-engine |
| Images | Coil |
| Charts | Custom Canvas |
| BLE / heart rate | Polar BLE SDK + RxJava 3 |
| Min SDK | 26 (Android 8.0) · Target 36 |

## Package layout

Phase 208: `SaveOnce` (`data/util/`) coordinates editor saves and navigation;
`SyncUploadFiles` and conditional ledger outcomes (`data/sync/`) bind requests to
their content versions; `RestoreBatch` validates manifest fallback responses.
`WorkoutRepository.updateSession` owns atomic session mutations, while
`saveExerciseSlots` merges a screen's slots into the current session. Restore reloads
both catalog singletons and rebuilds history indices before notifying consumers.

```
com.mygymapp/
├── MyGymApp.kt              — Application + Hilt entry + Coil ImageLoaderFactory
├── MainActivity.kt          — Single activity (POST_NOTIFICATIONS runtime request)
├── PermissionsRationaleActivity.kt — Standalone rationale screen for the BLE/notification permission flow
├── data/
│   ├── DataChangedSignal.kt — App-wide SharedFlow event bus (exercises/routines changed)
│   ├── model/               — Exercise, Routine, WorkoutSession, ExerciseSet (sealed)
│   ├── parser/              — MarkdownParser, ExerciseParser, RoutineParser, WorkoutParser
│   ├── polar/               — Polar H10 subsystem (see docs/POLAR.md)
│   ├── scale/                — VitaFit VT701 BLE scale: BleScaleManager, BodyCompositionCalculator (see docs/vitafit-cloud-api.md)
│   ├── steps/                — Step-count tracking (Health Connect / sensor-backed)
│   ├── sync/                 — Self-hosted server sync (see docs/SYNC.md)
│   ├── repository/          — File-based CRUD with in-memory cache
│   └── util/                — StringUtils (slugify), AppLogger
├── di/                      — Hilt modules (thin; most bindings via @Inject constructor)
└── ui/
    ├── components/          — Reusable composables
    ├── navigation/          — Screen sealed class + AppNavigation NavHost
    ├── screen/              — One package per screen (Screen composable + ViewModel)
    ├── service/              — StopwatchService, PolarStreamingService (foreground)
    ├── theme/               — Dark Material3 (Color, Type, Theme) + `ExerciseType.accentColor()`
    └── util/                — Cross-screen helpers (e.g. `groupSupersets`)
```

## Screens & routes

Defined in [Screen.kt](../app/src/main/java/com/mygymapp/ui/navigation/Screen.kt), wired in [AppNavigation.kt](../app/src/main/java/com/mygymapp/ui/navigation/AppNavigation.kt).

| Screen | Route | Purpose |
|---|---|---|
| Main | `main` | Gitgraph dashboard (last 28 days) + current-week schedule row (tap a cell to start that routine) + nav buttons |
| ExerciseList | `exercises` | Grouped by bodypart; also picker mode |
| ExerciseEdit | `exercises/edit?id={id}` | Create/edit exercise |
| RoutineList | `routines` | List with enable/disable toggle |
| RoutineEdit | `routines/edit?id={id}` | Create/edit routine with superset chaining |
| ActiveRoutine | `workout/{routineId}` | Live workout; routes to exercise screens |
| StrengthExercise | `workout/{sessionId}/strength/{exerciseId}` | Sets with scroll picker |
| StretchExercise | `workout/{sessionId}/stretch/{exerciseId}` | Sets with stopwatch |
| Superset | `workout/{sessionId}/superset/{exerciseIds}` | Interleaved sets for a 2–3 exercise chain (`exerciseIds` comma-separated) |
| ExercisePicker | `exercises/pick` | ExerciseList in picker mode (hidden) |
| SessionProgress | `session/{sessionId}/{date}` | Post-workout charts + ECG/cardio analysis |
| HeartRate | `heartrate` | Polar pairing, live ECG, readiness, cardio trends |

### Navigation graph

```
Main ─┬─→ ActiveRoutine ─┬─→ StrengthExercise
      │                  ├─→ StretchExercise
      │                  └─→ Superset
      │                  (started by tapping a Main schedule-row cell — there is no
      │                   separate week screen; the old `weekview` route is gone)
      ├─→ ExerciseList ──→ ExerciseEdit
      ├─→ RoutineList  ──→ RoutineEdit ──→ ExercisePicker ─(result)→ RoutineEdit
      ├─→ HeartRate
      └─→ SessionProgress   (reachable from Main gitgraph tap)
```

Exercise completion uses a `savedStateHandle` callback pattern: StrengthExercise/StretchExercise/Superset set `completedExerciseId` / `completedSupersetIds` on the previous back stack entry, which `AppNavigation` reads to fire `markExerciseCompleted`. See [CONVENTIONS.md](CONVENTIONS.md#completionsaved-pattern).

## ViewModels

Every screen has one ViewModel (same package). A few non-obvious collaborators:

| ViewModel | Key dependencies | Notes |
|---|---|---|
| `MainViewModel` | `HomeStateLoader`, WorkoutRepository, DataChangedSignal | Thin: exposes `HomeStateLoader.state` (+ debug-seed flag), runs boot maintenance. The home state (gitgraph rows + schedule row) is built by the `@Singleton` `HomeStateLoader`, kicked from `MyGymApp.onCreate` so it overlaps Activity/Compose creation; emits in two phases (history rows first, current-week outcomes ~a beat later) only on the first cold load. History rows come from the `_gitgraph.yaml` cache (see [STORAGE.md](STORAGE.md#home-gitgraph-cache-history_gitgraphyaml)). |
| `ActiveRoutineViewModel` | WorkoutRepository, RoutineRepository, ExerciseRepository, PolarManager, PowerliftingScheduleRepository, session/ECG sync ledgers | Starts/stops ECG recording + HR series capture; registers + enqueues the session |
| `SessionProgressViewModel` | WorkoutRepository, PolarManager, HealthConnectStepsReader, session sync ledger, BackupVerifier | Post-workout charts and backup round-trip report |
| `HeartRateViewModel` | PolarManager, UserProfileRepository, CardioTrendLoader | Combines ~9 PolarManager StateFlows for the Heart Rate screen |
| `HeartRateBarViewModel` | PolarManager | Lightweight VM for the in-workout HR/recovery bar |

The `ExerciseEditViewModel` and `RoutineEditViewModel` auto-save in `onCleared()` via a private `clearScope` — see [CONVENTIONS.md](CONVENTIONS.md#onclearedsave).

## Reusable components (`ui/components/`)

| Component | Role |
|---|---|
| `ScrollPickerInput` | Vertical-swipe number input for reps/weight (no keyboard) |
| `AutoSaveTextField` | 500ms-debounced text field with on-dispose flush |
| `MediaPreview` | Image (Coil, Google Drive URL rewrite) + YouTube (Chrome Custom Tabs) |
| `BodyPartAutocomplete` | Filtered dropdown over existing bodyparts |
| `ExerciseCard` | Card with FORZA orange / STRETCH blue border |
| `TonnageLineChart` | Pure-Canvas line chart for tonnage progression |
| `GitgraphView` | 4×7 grid of day statuses with tonnage % overlay |
| `HeartRateBar` | In-workout HR + TRIMP + zone chip (hidden if disconnected; no calories, no recovery semaphore) |
| `HrZoneTraceChart` | Live ~90s %HRR trace over proportional Z1-Z5 bands (routine + cardio screens) |
| `LiveEcgCard` | Live ECG waveform + beat counter + arrhythmia flags |
| `CardioTrendSection` | 4-week cardio sparklines + self-diagnosis (HeartRateScreen) |
| `SupersetContainer` | Primary-bordered wrapper for a 2–3 exercise chain in the routine editor |
| `CommonComposables` | `FullscreenLoading`, `EmptyStateBox`, `DeleteConfirmationDialog`, `RoundStepButton` |

Shared utilities in `ui/util/`:

| Helper | Role |
|---|---|
| `groupSupersets` (in [SupersetGrouping.kt](../app/src/main/java/com/mygymapp/ui/util/SupersetGrouping.kt)) | Generic inline function that walks a list left-to-right, folding maximal runs of consecutive elements (predicate true on all but the last) into one group, capped at `MAX_SUPERSET_SIZE` (3). Used by both `RoutineEditViewModel.buildExerciseSegments` and `ActiveRoutineScreen.buildExerciseGroups` (which produce different sealed classes from the same grouping logic). |

Shared theme extensions (`theme/`):

| Helper | Role |
|---|---|
| `ExerciseType.accentColor()` | Returns `ForzaColor` / `StretchColor` for a given type — replaces hand-written `when` blocks in `ExerciseCard` and `ActiveRoutineScreen`. |

## Repositories

| Repository | Scope | Notes |
|---|---|---|
| `FileManager` | Directory layout | Owns `filesDir/gymdata` + subdirs |
| `ExerciseRepository` | Exercises CRUD | In-memory cache + mutex; `ex-{8hex}` IDs; updates history on rename; `getBodyparts()` memoizes the sorted-distinct list and invalidates on save/delete |
| `RoutineRepository` | Routines CRUD | Like Exercise; `rt-{8hex}` IDs |
| `WorkoutRepository` | Session history | See [STORAGE.md](STORAGE.md#workout-history-and-exercise-index) for index structure. Exercise-index updates are batched per save/migration so each `.idx` file is read + written at most once per operation. Also maintains `history/_stats/{id}.yaml` — a per-exercise materialized view (previous sets + tonnage PR, by slot context) so the exercise screens skip the history scan; `getExerciseStats(id)` is the fast read. See [STORAGE.md](STORAGE.md#exercise-stats-sidecar-history_statsexerciseidyaml). |
| `ImageCacheRepository` | URL → local file | SHA-256 hash, Google Drive URL rewrite |
| `CardioTrendLoader` | 4-week cardio aggregates | Used by HeartRate and SessionProgress screens |
| `UserProfileRepository` | Age / weight / sex | File-backed `exercises/_settings.md` (in-memory cache); needed for calorie & TRIMP formulas |
| `ScaleHistoryRepository` | VitaFit VT701 weigh-ins | One file per calendar day; see [STORAGE.md](STORAGE.md#scale-weigh-in-scaleyyyymmdatemd) and [vitafit-cloud-api.md](vitafit-cloud-api.md) |
| `StepLedgerRepository` | Daily step counts | Backed by Health Connect via `HealthConnectStepsReader` (`data/steps/`) |

Self-hosted server sync (`data/sync/`) has its own ledger/API/worker triple per record type (sessions, readiness, scale, raw ECG) — see [SYNC.md](SYNC.md) rather than duplicating that map here.

## Services

- **`StopwatchService`** — foreground, `specialUse` type. Running timer notification with per-minute color cycle and dynamic bitmap icon. Vibrates every 30s. A single `Bitmap`/`Paint`/`Canvas` is reused across every tick to avoid per-second allocations.
- **`PolarStreamingService`** — foreground, `connectedDevice` type. Keeps the BLE connection + HR visible in the status bar while the screen is off.

## Threading & concurrency

- Repositories use `withContext(Dispatchers.IO)` + `Mutex` on mutating ops.
- Coroutine scopes:
  - `viewModelScope` — screen-lifecycle work.
  - `clearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)` — editor teardown and exercise completion/exit writes survive VM teardown. Exercise Back calls `requestExit()` and waits for `exitSavedEvent`; `onCleared()` joins pending writes or performs an idle fallback before cancellation. It does not survive process death. See [CONVENTIONS.md](CONVENTIONS.md#per-exercise-viewmodels-exercisesessionviewmodel).
- Home refresh uses `HomeRefreshRunner`: locked lazy-job reservation and generation-checked publication prevent concurrent/stale loads from replacing current state.
- `DataChangedSignal` uses two `MutableSharedFlow(extraBufferCapacity=1)` for cross-VM invalidation.
- Polar work is RxJava (SDK constraint). Each `Disposable` is disposed before reassigning.

## Where to go next

- **File paths, session format, migration** → [STORAGE.md](STORAGE.md)
- **Heart rate / HRV / ECG / VO2max** → [POLAR.md](POLAR.md)
- **Patterns, gotchas, things you won't guess from the code** → [CONVENTIONS.md](CONVENTIONS.md)
- **Phase history** → [CHANGELOG.md](CHANGELOG.md)
