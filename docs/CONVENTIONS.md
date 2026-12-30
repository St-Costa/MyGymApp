# Conventions & gotchas

Patterns that are load-bearing but non-obvious, plus things that bit us once and should not bite again. Read this before touching ViewModels, navigation callbacks, or the Polar subsystem.

## Conditional backup receipts

`lastSentHash` is the last server-confirmed content for the same path, not the hash of the
latest local edit. Preserve it across enqueue/requeue and only advance it after a matching
receipt. A missing baseline stays unknown: the safe server rejects an existing different
file rather than assuming either side wins. The ECG ledger separately stores the raw hash;
its transport hash covers gzip and cannot verify the server's decompressed file. Never
delete the phone ECG on an unrecognized or mismatched receipt.

`VERIFY & REPAIR` requires a fresh, validated manifest and uses create-only endpoints for
missing files. Existing differences require a user choice; applying a phone choice is
conditional on both the observed server hash and the current phone hash. Restore must
stash local bytes successfully before replacing a conflict. The server must be updated
before the app, and its conditional-write lock assumes the configured single worker.

## ⛔ Back up on-device data before ANY install/uninstall/test op

The user's entire data set is **only** in `/data/data/com.mygymapp/files/gymdata/` on the
phone — not in git, not on this machine. A `pm uninstall` / `pm clear` / differently-signed
APK install / **any `:baseline-profile` or `connected…AndroidTest` run**
(`uninstall_after_test: true`) wipes it for good. It has already cost real data once. Pull a
verified `tar` backup first — full procedure and restore command in the banner at the top of
[CLAUDE.md](../CLAUDE.md) and [STORAGE.md](STORAGE.md). No backup ⇒ don't proceed, ask first.

## DataChangedSignal

Singleton event bus defined in [data/DataChangedSignal.kt](../app/src/main/java/com/mygymapp/data/DataChangedSignal.kt). Two `MutableSharedFlow`s:

- `exercisesChanged` — emitted by `ExerciseEditViewModel` after save/delete.
- `routinesChanged` — emitted by `RoutineEditViewModel` after save/delete.

List ViewModels collect in `init` and reload. Without this, navigating back to a list after editing would show stale data because the edit VM's `onCleared()` save runs asynchronously.

**When to emit:** only after the repository `save()` / `delete()` has completed. Emitting before risks the collector re-reading stale cache.

## `onCleared()` save

Phase 208: both editors share `SaveOnce.save { … }` between explicit Back and
teardown. Attempts are serialized; only success closes the gate, failure/cancellation
remains retryable. A minted id is retained before `DataChangedSignal`. Only the
caller whose save returns `true` navigates; duplicate Back taps return `false`.

Edit screens auto-save on back. This runs in `onCleared()`, which happens *after* `viewModelScope` has been cancelled. Two things follow:

1. Don't use `viewModelScope` — it's already dead.
2. Don't use `runBlocking` — it ANRs the main thread.

The pattern is a dedicated scope:

```kotlin
private val clearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

override fun onCleared() {
    super.onCleared()
    if (savedExplicitly) return
    clearScope.launch {
        try {
            repository.save(model)
            dataChangedSignal.notify…Changed()
        } finally {
            clearScope.cancel()
        }
    }
}
```

The `cancel()` is inside `finally` so the save always completes before the scope is torn down. Calling `cancel()` outside the launch would race with the save. See [ExerciseEditViewModel.kt](../app/src/main/java/com/mygymapp/ui/screen/exerciseedit/ExerciseEditViewModel.kt).

## `completionSaved` pattern

Exercise screens (`StrengthExerciseScreen`, `StretchExerciseScreen`, `SupersetScreen`) must **not** call `onComplete()` directly from a button. The save is async, and `ActiveRoutineViewModel.markExerciseCompleted()` reloads the session from disk — if we navigate before the write flushes, `totalTonnage = 0`.

Pattern:

```kotlin
// ViewModel
fun completeExercise() {
    exerciseCompleted = true                 // stops onCleared() from re-saving
    completionJob = clearScope.launch {       // NOT viewModelScope — see below
        workoutRepository.save(session)
        _completionSaved.value = true
    }
}

override fun onCleared() {
    if (exerciseCompleted) {
        clearScope.launch {                   // join the completion save, then tear down
            try { completionJob?.join() } finally { clearScope.cancel() }
        }
        return
    }
    // …mid-exercise back case: save completed = false on clearScope, then clearScope.cancel()
}

// Screen — collect the one-shot event, never the boolean flag
LaunchedEffect(Unit) {
    viewModel.completionEvent.collect { onComplete() }
}
```

Navigation happens only after disk confirms the write.

**One-shot events for navigation, boolean flags for state.** A `LaunchedEffect(flag)` re-fires its block on every recomposition where the flag is already `true` (animated transitions, slow pops → double `popBackStack`/`navigate`). Navigation triggers therefore go through `Channel`-backed flows (`ExerciseSessionViewModel.completionEvent`, `ActiveRoutineViewModel.sessionRegisteredEvent`, the editors' `deletedEvent`), collected once under `LaunchedEffect(Unit)`. It must be a `Channel` + `receiveAsFlow()`, NOT a `SharedFlow` with `extraBufferCapacity`: extra-buffer slots are only delivered to collectors that are *already* collecting — a value emitted before anyone subscribes is invisible to late subscribers (only the `replay` cache replays, and replay would wrongly re-fire after rotation). The boolean flags stay as the durable state (tests, conditional UI) — the event is the trigger. Same rule for `savedStateHandle` results in `AppNavigation`: read them via `getStateFlow(...).collectAsState()` (reactive) instead of a one-shot `get()` + `LaunchedEffect(key)` (misses sets that land without a recompose).

**The completion save runs on `clearScope`, not `viewModelScope`.** The dedicated
scope survives VM teardown; `onCleared` joins the completion job before cancelling it.
It does not survive process death: atomic writes preserve the last committed version,
and the one-shot navigation event is emitted only after the save returns. This applies
to strength, stretch, superset and cardio via `ExerciseSessionViewModel`. Switches
still run on `viewModelScope`; their eligibility/read-modify-write is now atomic in
`WorkoutRepository.updateSession`.

## Session-RPE prompt: apply after the reload, not before

Phase 208: `finalizeSession` is suspending and awaited under the same mutex as
exercise results and registration. It never launches an independent write. FINISH
is single-flight; failure leaves a retryable error and emits no success event.
`AppOpenSync` reconciles registered files with the ledger at app open to recover process
death between durable save and enqueue. `SyncWorker` does not (Phase 219): the scan parses
the whole history and would delay the session that was just queued.

**No scheduled background work.** Sync runs only when the app is opened or right after a user
action, with bounded retries. Do not add `PeriodicWorkRequest`s or alarms.

`ActiveRoutineViewModel.registerRoutine()` reloads the session from disk multiple times
(once in `finalizeSession()`, again right before the final ECG-metrics save) — each reload
overwrites `currentSession` with whatever is on disk at that moment. The session-RPE value
the user picks in `SessionRpeDialog` is captured *before* any of those reloads run (the
dialog is shown by `requestRegisterRoutine()`, which fires before `registerRoutine()` even
starts), so it can't just be set on `currentSession` and expected to survive.

Fix: `sessionRpe` is threaded through as a parameter (`registerRoutine(sessionRpe: Int?)`)
and applied onto `updated` immediately before the final `workoutRepository.save(updated)`
call — after every reload has already happened, so nothing overwrites it. `sessionLoad`
(Foster method: RPE × duration in minutes) is derived from that same `updated` session's
`startedAt`/`completedAt` at the same point, for the same reason. Same shape of bug as the
`completionSaved` pattern above — a value set before an async reload gets silently dropped —
just solved by "pass it through" instead of "wait for the write."

The prompt is mandatory, not skippable: `SessionRpeDialog`'s `AlertDialog` has a no-op
`onDismissRequest` (blocks outside-tap dismiss) and `ActiveRoutineScreen`'s `BackHandler`
is disabled (`enabled = !uiState.showRpePrompt`) while it's showing — otherwise the
existing "back abandons the session" handler would be an unintended skip path. The confirm
button stays disabled until a chip is selected, so there is no way to close the dialog
without a valid 0-9 rating.

## Untouched-exercise guard (completing without changing anything)

**Touching any one value = the exercise is done, with only the touched sets recorded.**
Tap "Complete Exercise"/"Complete Superset" after touching at least one reps/weight picker
(or, for stretch, toggling at least one set `done`), and the exercise closes as
`completed = true` persisting **exactly the touched sets** (`touchedStrengthIndices()` /
clicked-superset-member filter / ticked stretch holds). Untouched grey pre-fills are
proposals, not results, and are dropped — Phase 205 changed this from "every shown number
saved": recording pre-fills as work inflated tonnage the lifter never lifted, and the
next session's pre-fill no longer needs them (the stats sidecar only ever advances from
real sets, so the grey proposals still walk back to the last real session). This is still
the intended behaviour for fixed-load warmup/daily exercises: tapping any single value
confirms "yes, I did this", and the touched set carries the screen's numbers.

**Touching nothing = completed-empty (skipped), still closed out.** Tap Complete without touching anything and the exercise is saved as `completed = true, completedEmpty = true` with an **empty set list** as the ghost-data guard — no fabricated data, and the switch slot stays unlocked (`hasNoRecordedSets()`). The active-routine row renders it with the neutral **skipped** styling — grey border (`SkippedColor`) + `Close` icon — instead of a tonnage change, and all tonnage / history / PR math skips it. For supersets this is per-member: `buildUpdatedSession(completed = true)` closes every chain member (2–3 of them), flagging any untouched member `completedEmpty = true` independently with an empty set list.

The **"Complete Exercise" button label and colour reflect the outcome**: with any value touched it reads "Completa" on the primary colour; with nothing touched it reads "Salta" on `surfaceVariant`. So the lifter knows before tapping whether this will record work or a skip. (Superset: keyed on whether *any* member was touched.)

Touch tracking: each set UI model (`StrengthSetUi`, `SupersetSetUi`) carries `repsTouched`/`weightTouched`, set `true` only by an explicit user action (`updateReps`/`updateWeight`/`confirmReps`/`confirmWeight`, or the stepper buttons that call them) — never by the prefill logic in `init`. Stretch sets have no prefill, so `done` itself (only ever flipped by an explicit toggle) is the touch signal.

`ActiveRoutineViewModel.markExerciseCompleted()` reloads the session from disk and propagates the reloaded exercise's `completedEmpty` flag to the UI row — a completed-empty exercise ticks off the active list like any other (it *is* `completed`), it just shows the skipped styling and contributes no tonnage badge. `allCompleted` (which gates session finalization) counts it as done. See `StrengthExerciseViewModel.completeExercise()`, `SupersetViewModel.buildUpdatedSession(completed = true)`, `StretchExerciseViewModel.completeExercise()`, `ActiveRoutineViewModel.markExerciseCompleted()`.

### `isUntouched()` means "not performed work" — `completed = false` OR `completedEmpty = true`

`completedEmpty` always implies `completed` (the lifter did tap Complete). But a completed-empty exercise carries no performed work, and since Phase 205 its `sets` are empty (before: retained pre-fill) — so "empty sets" is not a usable proxy either way. Therefore:

- **`WorkoutExercise.isUntouched()` is `!completed || completedEmpty`.** `computeCommonTonnage()` (`GitgraphHistoryCalculator`) — the session-vs-session comparison behind the gitgraph's day colour and `%` change — excludes `isUntouched()` exercises from the common-exercise-ID intersection in *either* session, alongside `excludeFromTonnage` (warmup/daily). Without this a skipped exercise's pre-fill would count as "0-vs-something" work and drag that day's average around.
- **Ghost-session detection is `completedAt.isBlank()`, nothing else (Phase 97).** Both `ActiveRoutineViewModel.onCleared()` and `WorkoutRepository.isGhostSession()`. Completed exercises / filled sets no longer rescue an unfinalized session — see [Ghost session prevention](#ghost-session-prevention) for why (crash vs. deliberate exit is indistinguishable at boot). Earlier builds also required `exercises.none { it.completed }`.
- `hasNoRecordedSets()` / `isSwitchEligible()` are unchanged — still per-set-value checks — and `isSwitchEligible()`'s `!completed` clause correctly locks a completed-empty slot too (a re-entered skipped slot can't be switched either — it must be un-skipped first).

### Re-entering a skipped exercise

A completed-empty slot is **reopenable**: the active-routine row's gate is
`ActiveExerciseUi.isReopenable()` = `!completed || completedEmpty` (for a superset group, the
group opens if *any* member is reopenable — `exercises.any { it.isReopenable() }`). The second
visit starts with fresh touch tracking (`repsTouched`/`weightTouched`/`done` only ever come from
this visit's explicit user actions), so the button reads "Salta"/"SKIP" while untouched and flips
back to "Completa"/"COMPLETE" the moment a value is touched — closing it then records the work
(`completedEmpty = false`). A completed-and-performed slot stays locked. Cardio skipped blocks
are reopenable the same way: a started block makes the member performed on close.

For strength, the per-set rules are pure top-level functions (ISM-20,
`StrengthExerciseViewModel.kt`): `applyRepsUpdate` / `applyWeightUpdate` (touch-gated
tonnage-anchor recalc, grey-preserving) / `confirmRepsUpdate` / `confirmWeightUpdate`,
plus `anyTouched()` and `allSetsFilled()` (bodyweight/assisted weight-0 exception).
Purple ≠ performed by construction; tested in `StrengthSetOpsTest`.

**Backing out preserves the entry completion flags.** The single-exercise exit save uses
`WorkoutSession.withExerciseSetsOnExit(exerciseId, sets)` (replaces only `sets`) and the superset
back-out is `buildUpdatedSession(completed = false)` with the same preserve-instead-of-reset
semantics — so a skipped slot the lifter re-entered to look around and backed out of stays
skipped, with any edited values saved; only an explicit Complete re-closes it. In the superset's
complete rebuild a member already `completed && !completedEmpty` at entry counts as performed
even when this visit didn't touch it (`supersetMemberPerformed`), so re-closing a partially
skipped chain can't demote the members that were already done.

## `onBack` vs `onComplete`

The three exercise screens take two distinct navigation callbacks:

- `onBack` — plain `popBackStack()`, no completion signal. User walked away mid-exercise.
- `onComplete` — fired via the one-shot `completionEvent` (the `completionSaved` flag flips alongside it as durable state). Sets `completedExerciseId` (or `completedSupersetIds` for supersets) on `previousBackStackEntry.savedStateHandle`. `AppNavigation` reads that (via `getStateFlow`) and calls `markExerciseCompleted`.

Do not collapse them into one callback — the side effects are different.

## UI language: English-only, no i18n framework

The UI is English-only by product decision (Phase 165; earlier builds mixed EN/IT).
There is deliberately no `strings.xml` extraction and no per-locale resources: month/day
labels use `Locale.US`/ISO explicitly so they stay English whatever the phone language
is. Code comments and historical docs stay mixed-language (dev-facing, not worth the
churn). If multi-language ever comes back, it starts by extracting `strings.xml` and
verifying overflow on-device (German runs ~30% longer) — not by translating literals.

## Non-goals (explicitly out of scope)

- **Adaptive tablet/foldable/landscape layouts.** The UI is single-column phone
  portrait by product decision; layouts degrade without crashing on larger windows
  (scroll + `BoxWithConstraints` where it matters) and that is accepted as-is. Do not
  start a `WindowSizeClass`/two-pane rework without a product decision — it touches
  every screen for a form factor nobody uses.

## `AutoSaveTextField` flush on dispose

[AutoSaveTextField](../app/src/main/java/com/mygymapp/ui/components/AutoSaveTextField.kt) debounces writes by 500 ms. If the composable leaves composition mid-debounce (user taps back quickly), the pending save would be lost. A `DisposableEffect(Unit) { onDispose { pendingSave?.let(currentOnSave) } }` flushes it. `rememberUpdatedState(onSave)` prevents capturing a stale callback.

## Cache invalidation

When a repository caches a derived value, the cache must be invalidated wherever the underlying data changes. Two concrete cases in this codebase:

- [`ExerciseRepository.getBodyparts()`](../app/src/main/java/com/mygymapp/data/repository/ExerciseRepository.kt) caches the sorted-distinct bodypart list. `save()` and `delete()` clear `bodypartsCache` before returning. If you add a new write path (e.g. bulk import), clear it there too.
- Image caches: no invalidation. `cache/images/` is keyed by `sha256(url)` so new URLs get new files; editing an URL that already existed keeps the old cached image forever. That is intentional — content behind a URL rarely changes and the workaround (clear app storage) is acceptable for a personal project.

## Exercise index batching

`WorkoutRepository` updates `history/_idx/{exerciseId}.idx` through an internal `ExerciseIndexBatch`: writes are collected in a `Map<exerciseId, Set<relPath>>` and flushed in one pass via `flushExerciseIndexBatch()`. Both `save()` and `migrateOldSessionFiles()` use this batch — each `.idx` is read+written at most once, even if the same exercise appears many times. If you add a new call site that mutates the index (rebuild, selective re-index, etc.), use the same pattern instead of calling `addToExerciseIndex()` per occurrence.

## Shared grouping for supersets

Both `RoutineEditViewModel.buildExerciseSegments` and `ActiveRoutineScreen.buildExerciseGroups` produce a list of "chain or single" items using the same rule: walk left-to-right, folding a maximal run of consecutive elements where `supersetWithNext` is true on every one but the last into a single group; everything else is a single. The logic is one place — [`ui/util/SupersetGrouping.kt`](../app/src/main/java/com/mygymapp/ui/util/SupersetGrouping.kt) — parametrized on domain-specific sealed classes (`ExerciseSegment.Superset(indices)`, `ExerciseGroup.Superset(exercises)`). Don't re-implement this loop.

**The cap is on the grouping, not the flag.** A superset chain holds at most `MAX_SUPERSET_SIZE` (= 3) exercises. `groupSupersets` stops extending a run at 3 even if more `true` flags follow, so a hand-edited YAML with 4+ consecutive `supersetWithNext: true` is split (`[A,B,C] [D]`) and D's flag is simply ignored. The routine editor never *creates* an over-long chain: `RoutineEditViewModel.toggleSuperset` computes the size of the merged segment before linking and no-ops if it would exceed 3, and `RoutineEditScreen` hides the link button in the same case. `SupersetViewModel`/`SupersetScreen` are arity-generic — they take a `List<String>` of member ids (nav arg `exerciseIds`, comma-separated) and a `members: List<SupersetMemberUi>`, interleaving sets round-by-round across all members.

**Removing an exercise from a section must stitch the surviving chain members, not break them.** `ActiveRoutineViewModel.init` drops slots from a section before grouping — a fixed-daily exercise that's also in the routine is filtered out of the daily section, and a slot whose exercise was since deleted is dropped from any section. A naive `filter` there leaves the *predecessor's* `supersetWithNext = true` pointing at whatever now follows, which is only half the story: the old Phase 85 `filterBreakingSupersetLinks` went the other way and always cleared the predecessor's link, so dropping the middle of a 3-chain (daily A links→B links→C with B also in the routine) left two singles instead of the A→C 2-superset the lifter built. Use [`filterStitchingSupersetLinks`](../app/src/main/java/com/mygymapp/ui/util/SupersetGrouping.kt) (same file as `groupSupersets`, renamed from `filterBreakingSupersetLinks` in Phase 120): it drops the failing elements and a survivor keeps its forward link iff the next survivor belongs to the same original chain (every flag in between was `true`). A link is still cleared across an original chain boundary (a `false` flag in the dropped span ends the chain — no re-linking of unrelated neighbours) and on the new tail. The pre-existing per-section `clearTailLink` (clears the last element's link so no pair spans a section boundary) still runs after it.

## Exercise type color

Use `ExerciseType.accentColor()` from [`theme/Color.kt`](../app/src/main/java/com/mygymapp/ui/theme/Color.kt) to resolve FORZA → `ForzaColor`, STRETCH → `StretchColor`. Don't write the `when` block inline.

## Primary action buttons

The big workout-flow buttons (COMPLETE/SKIP, START/STOP, FINISH, DONE) and the three
server buttons in Options (VERIFY BACKUP, SEND, RESTORE) are deliberately **narrower
than full width**: `Modifier.fillMaxWidth(0.85f)` centered with
`.align(Alignment.CenterHorizontally)` in a `Column` (or a centering `Box` wrapper inside
a `LazyColumn` item, where there is no `ColumnScope` — see the register button in
`ActiveRoutineScreen`). Their label is
[`ActionButtonText`](../app/src/main/java/com/mygymapp/ui/components/CommonComposables.kt)
(`titleMedium` copied to 18sp `ExtraBold`), not a bare `Text` — don't inline the style.

## Button labels: all caps, single-line ellipsis

Every button label in the app (Button, OutlinedButton, TextButton, FAB) is UPPERCASE
and single-line with `maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false`,
so a wider caps string truncates instead of overflowing the button. `ActionButtonText`
applies `text.uppercase()` defensively plus the ellipsis — call sites still pass
already-uppercase literals. Plain `Text("...")` labels inside buttons carry the same
three truncation params explicitly. FilterChips are excluded (selectors, not actions;
their labels include user data like bodypart names). Secondary/debug buttons (Options
BLE/test buttons, routine-editor ADD) stay full-width with the default label style.

## Typed ID prefixes

- Exercises: `ex-{8hex}`
- Routines: `rt-{8hex}`
- Sessions: bare `{8hex}`

Generated with `UUID.randomUUID().toString().replace("-", "").take(8)`. You can tell from a filename or a log line whether an ID refers to an exercise or a routine — that saves time when debugging the exercise index.

## Stopwatch idempotency

`StopwatchService` handles repeated `ACTION_START` by calling `handler.removeCallbacks(tickRunnable)` before `postDelayed`. Without that, a duplicate start would queue two tickers and double every vibration.

Mode and tick are pure (`ui/service/StopwatchState.kt`, ISM-15): `stopwatchModeFor()` (`EXTRA_DURATION_SECONDS > 0` → countdown, else count-up fallback) and `advanceCountdown()` (loop-end wrap + display, periodic bookkeeping, near-end suppression), pinned in `StopwatchStateTest`. The service only vibrates, reposts and notifies.

## Stretch countdown loop

The stretch timer is a countdown, not the legacy count-up: `StretchExerciseScreen` passes
the set duration (`EXTRA_DURATION_SECONDS`, from the first set's `timeSeconds` — all sets
share the routine's `timePerSetSeconds`) to `StopwatchService`, which owns the loop so it
keeps running with the screen off. Loop semantics: restart automatically at zero, one buzz
every 30s inside the loop (per-loop cadence, reset on wrap), three quick buzzes
(`createWaveform`, not three one-shots) on each loop completion — the triple always takes
precedence: on the same second it replaces the 30s buzz (a 30s stretch buzzes three times,
not once), a 2s periodic buzz that would still be running at loop end is skipped, and
`vibrateTriple()` calls `vibrator.cancel()` first. The schedule is the pure
`StopwatchBuzzSchedule` (`lastPeriodicAt` baseline is **0**, not -1: with -1 the "30s" buzz
fired at 29s/59s, and on a 60s stretch its 2s buzz overlapped the end triple).
No-duration start (plain count-up) survives only as a fallback: the superset screen
also passes `EXTRA_DURATION_SECONDS` (duration = first STRETCH set of the chain, see
`supersetCountdownDuration`) and mirrors the same countdown with `StretchCountdown`.
The on-screen `MM:SS` is display
only, driven by the pure [`StretchCountdown`](../app/src/main/java/com/mygymapp/ui/screen/stretchexercise/StretchCountdown.kt)
state machine (`tick()` returns the loop-completion flag; sets stay manual checkboxes —
a finished loop never auto-marks a set). Timer goes red in the last 5s.
Both screens draw time and START/STOP through the shared `StopwatchBox` (grey border,
narrower than the screen): don't lay the button out separately from its timer.

## Polar disposables

Every `startScan` / `startHrStreaming` / `startEcgStreamingInternal` begins with `xxxDisposable?.dispose()`. If you add a new Rx subscription, follow suit — skipping it leaks the previous subscription and can cause overlapping emissions when a device reconnects.

## ScrollPickerInput long-press detection

Phase 208: use `detectTapGestures`/`tryAwaitRelease` for gesture lifetime and
`handlePickerPress` for the repeat job (1s initial hold, then every 500ms).
A scroll cancellation returns false, never another hold timeout. Every exit
cancels the press-owned repeat job, including disposal. Keep picker callbacks
in `rememberUpdatedState` and do not add a second clickable tap handler.
Pure regression tests cover tap, cancellation before hold and cancellation
while repeating. The previous nested awaitPointerEventScope loop could drop
input events and continue repeating after a gesture was cancelled.

## Haptic tick: `USAGE_HARDWARE_FEEDBACK` + predefined effect, not a bare one-shot

`ui.components.HapticTick` (`performHapticTick` / `rememberHapticTick`) is the one place that
should ever touch the `Vibrator` for UI feedback (home tiles, `ScrollPickerInput` ±). Two
non-obvious failure modes, both found by reading `adb shell dumpsys vibrator_manager` (it logs
every vibration with its `usage` and whether it was `finished` or `ignored_for_settings`):

- `vibrator.vibrate(effect)` with no `VibrationAttributes` is classified `usage: TOUCH`. If the
  device's "vibrate on touch" setting is off (`VibrationIntensities: TOUCH = OFF` in the dump),
  the system silently drops it — no exception, nothing in app logs, the call just does nothing.
  Fix: always pass `VibrationAttributes.createForUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)`
  (guard `SDK_INT >= R`) — a separate channel, defaults to MEDIUM, not gated by that toggle.
- Even once it's not being dropped (`finished` in the dump), a generic-amplitude `createOneShot`
  reads as a faint buzz on some linear motors (observed on Samsung) — too weak to notice even at
  60 ms. `VibrationEffect.createPredefined(EFFECT_HEAVY_CLICK)` (check support first with
  `vibrator.areEffectsSupported(...)`, requires `SDK_INT >= Q`) uses the manufacturer's own tuned
  effect on real hardware and is far more distinct at the same duration. Keep the one-shot only
  as the fallback for devices without a supported predefined effect.

## Common-exercise tonnage

Gitgraph / session comparisons don't use `totalTonnage` directly. They use `computeCommonTonnage(s1, s2)` which restricts to exercises present in *both* sessions. Otherwise adding a new exercise to a routine reads as a sudden tonnage jump. Falls back to `totalTonnage` only when there is no overlap. All tonnage readers also filter `!excludeFromTonnage` (see below).

## Fixed daily exercise container

A reserved routine — `id: rt-fixeddaily`, name `Fixed daily exercise`, `day: ""` — represents exercises performed every day. Constants live in [Routine.kt](../app/src/main/java/com/mygymapp/data/model/Routine.kt) (`FIXED_DAILY_ROUTINE_ID` / `FIXED_DAILY_ROUTINE_NAME`).

- **Seeded, not created by the user**: `RoutineRepository.ensureFixedDailyRoutine()` runs inside `ensureLoaded()` (after the directory scan, under the mutex). Idempotent — once written it's reloaded from disk.
- **Non-deletable / non-disableable**: `delete()` early-returns for the reserved id; `getAll()` pins it first via `compareByDescending { it.id == FIXED_DAILY_ROUTINE_ID }`. The list screen hides the enabled switch (shows a lock), the edit screen hides the day picker + delete and makes the name read-only. `RoutineListViewModel` has defensive guards too.
- **Container only, not startable**: it has no `day` so the Main schedule row (the only start path — there is no separate week screen) never lists it; `ActiveRoutineViewModel.init` also early-returns for the reserved id.
- **Injected into every session**: `ActiveRoutineViewModel.init` builds the session as `fixed-daily → normal → warmup`, skipping a fixed-daily exercise whose `exerciseId` already appears in the started routine (the exercise-detail flow keys by `exerciseId`, so duplicate ids in one session are unsupported). Warmup was moved to the bottom (was: first) so the session screen leads with the exercises that actually count.

## Warmup exercises & `excludeFromTonnage`

`RoutineExercise.isWarmup` marks the contiguous **leading prefix** of a routine's exercise list as warmup. The editor models this as a positional `warmupCount` (number of exercises above a divider line) snapped to segment boundaries so a superset chain is never split; `buildRoutine` writes `isWarmup = index < warmupCount`.

Warmup **and** fixed-daily exercises are excluded from tonnage. The exclusion is resolved when the session is built and persisted per-exercise as `WorkoutExercise.excludeFromTonnage`, so every tonnage reader — `finalizeSession`, `SessionProgressViewModel`, `MainViewModel.computeCommonTonnage`, and the active-session previous/historical comparisons — just filters `!excludeFromTonnage`. Cardio metrics are session-global (PolarManager) and intentionally still include these exercises.

## Section time estimates (WORKOUT / DAILY / WARMUP)

`estimateSectionSeconds()` in [SectionTimeEstimate.kt](../app/src/main/java/com/mygymapp/ui/screen/activeroutine/SectionTimeEstimate.kt) drives the `~Nm` badge next to the section headers. It is **per routine**: it reads the previous completed session of the routine being started, never another routine's history, so shared exercises (the fixed-daily mobility block, a common warmup cardio) still get a routine-specific number.

- A measured slot window (per-exercise `startedAt`/`completedAt`, or closed cardio blocks) is the best source. For a stretch/cardio group the configured hold/block total is a **floor**: the estimate is never below the time it takes to execute the configured work, even if the measured window was cut short.
- A **performed** strength slot with no window (legacy session, screen opened after the first set) starts at 3 min/set; the previous session's envelope then calibrates the real per-set rate. A **skipped** strength slot (`!completed` / `completedEmpty`) contributes 0, as before.
- The session envelope (`startedAt→completedAt` of the previous session) surplus is distributed **only across performed strength sets**, proportionally to their count. Fixed-only groups are never inflated: a 10-minute cardio block stays 10 minutes even if the session ran an hour. The envelope is capped at 2× the base sum so an open-overnight session cannot produce nonsense.
- A missing or shorter envelope leaves the measured/configured/per-set values untouched.
- `estimateExerciseSeconds()` splits the same reconciled group totals across members for the per-row `~Nm` under the set count (`ActiveExerciseUi.estimatedSeconds`): singles get the full group total; superset members keep their own configured fixed time plus a proportional share of the group's strength seconds (by performed set count), so the shares add up to the section total. Slots with no usable time (first-ever strength session, slot skipped last time) get no entry and the row shows only the set count.
- **Added sets bill per-set.** "+ Add set" (strength single + stretch, Phase 205) appends a neutral set to the session on disk immediately, and `markExerciseCompleted()` re-takes the row's `setCount` from the reloaded slot and re-runs both splits — so an extra set grows the row and section estimates at the same per-set rate instead of coming for free. The switch path keeps the planned slot's estimate (the new exercise inherits the old slot's expected time).

## Bodyweight load: materialize `weight` at completion, never at read time

A bodyweight `Exercise` (`isBodyweight = true`) carries a mandatory `bwLoadPercent` ∈
{25, 50, 75, 100} — how much of the lifter's body weight the movement loads (squat 100,
plank 75, reverse sit-up 50, tibialis raise 25). Legacy exercise files with `isBodyweight`
but no percent migrate to **75** in `ExerciseParser` (the editor forces one of the four via
`FilterChip`s and never persists 0 for a bodyweight exercise).

When an exercise screen writes its sets on completion (or on mid-exercise back-out),
`StrengthExerciseViewModel.buildStrengthSets` / `SupersetViewModel.buildUpdatedSession`
**materialize** each bodyweight set's `weight` = `materializeBodyweightWeight(bwLoadPercent,
bodyWeightKg)` — `bwLoadPercent%` of the lifter's body weight, rounded to 0.5 kg, where the
body weight is `ScaleHistoryRepository.getLatestWeightOnOrBefore(sessionDate)` (most recent
scale weigh-in on or before the session date). The raw inputs are kept on the set as
`bwLoadPercent` + `bwBaseWeightKg` for audit only.

The point: **every downstream `reps * weight` reader** — `finalizeSession`, the historical
`sessionTonnage`/`sessionBestE1RM` charts, `TonnagePr`, `bestEstimated1RM`, and the server —
keeps working unchanged, because `weight` is a real positive number by the time anything
reads it. Do **not** add "if bodyweight, look up the weigh-in and multiply" at any read
site: historical sessions freeze the body weight that was current then, and a read-time
lookup would be both wrong (today's weight) and slow. If no weigh-in was on file at
completion, `weight` stays `0.0` and `isBodyweight` still guards the set from being read as
"untouched" (see [SYNC.md](SYNC.md)). The per-set weight picker and the "Kg" column are
hidden entirely for bodyweight exercises in both the strength and superset screens.

`materializeBodyweightWeight` lives in `TonnageMath.kt` (pure, no Context/IO) and is
unit-tested in `TonnageMathTest`.

## Assisted-machine load: subtract from body weight, materialize the same way

An assisted `Exercise` (`loadMode = LoadMode.ASSISTED`, e.g. an assisted pull-up/dip
station) is the mirror image of bodyweight: the number the lifter dials in on the machine
is **assistance**, not load — more assistance selected means *less* real weight lifted.
`Exercise.LoadMode` is mutually exclusive with `isBodyweight` (`ExerciseEditScreen`'s two
switches — "Corpo libero" / "Assistito" — clear each other). Unlike `bwLoadPercent`, there
is no per-exercise default: the assist offset is entered set-by-set during the workout, like
a normal weight, because it changes session to session as the lifter progresses.

The picker on `StrengthExerciseScreen`/`SupersetScreen` stays visible for an assisted
exercise (unlike bodyweight, where it's hidden) and always shows **the number to set on the
machine** — never the net load. On completion, `StrengthExerciseViewModel.buildStrengthSets`
/ `SupersetViewModel.buildUpdatedSession` materialize `weight` =
`materializeAssistedWeight(bodyWeightKg, assistOffsetKg)` = `bodyWeightKg - assistOffsetKg`
(clamped to 0, rounded to 0.5 kg), same `ScaleHistoryRepository.getLatestWeightOnOrBefore`
lookup as bodyweight. The raw offset and base weight are kept on the set as
`assistOffsetKg` + `bwBaseWeightKg` (reused from the bodyweight fields) for audit only.

Because `weight` ends up as the real net load, **tonnage/e1RM/PR math needs no special
casing** — improving on an assisted machine (offset going down) is, by construction, the net
weight going *up*, same direction as any other exercise; see
`ExerciseStatsCalculatorTest`'s "improving on an assisted machine..." test. The only place
that does need special handling is the "previous" pre-fill, which must show the raw assist
number, not the net weight — see the sidecar split below (schema v5).

`materializeAssistedWeight` lives in `TonnageMath.kt` (pure, no Context/IO) and is
unit-tested in `TonnageMathTest`.

## Poliquin tempo: stored on the exercise, animated in the strength and superset screens

A FORZA `Exercise` may carry a `tempo: Tempo` (eccentric-pauseBottom-concentric-pauseTop,
each `0-5` seconds or `X` = explosive/maximal intent, e.g. `4-0-X-0`). It is a property of
the exercise definition (like the rep range), not of the routine slot — `SupersetScreen`
renders one loop per member with an enabled tempo (the data was already there via
`getById` on each `SupersetMemberUi.exercise`).

- **Storage**: single `tempo: "4-0-X-0"` frontmatter string, omitted when disabled
  (`0-0-0-0`, the default for legacy files without the key) — same "omitted = default"
  pattern as `isBodyweight`/`loadMode`. Pure `Tempo.fromFileString`/`toFileString`
  (`data/model/Tempo.kt`), unit-tested in `TempoTest` + parser round-trip.
- **Editor**: `TempoEditor` (square boxes attached 3dp apart, one big triangle as wide as
  the square side above and below each box, stepping one unit at a time along the fixed
  scale X-0-1-2-3-4-5 with no wrap — down-triangle disabled on X, up-triangle on 5; new
  exercises start at `4-0-1-0`) inside the FORZA block of `ExerciseEditScreen`, via
  `ExerciseEditViewModel.onTempoStep`. Never enters tonnage/PR math.
- **Execution**: `TempoAnimation` under `HeartRateBar` on `StrengthExerciseScreen`, shown
  only when enabled. `SupersetScreen` stacks one full-size `TempoAnimation` per FORZA
  member with an enabled tempo in the same position (member name in `ForzaColor` above
  each loop, so 2–3 different tempos stay distinguishable; nothing shown when no member
  has one). Infinite loop driven by the vsync frame clock (`withFrameNanos`,
  so phases last real seconds even with the system animator scale reduced/off): boxes
  fill bottom-to-top in sequence over their real duration
  (`X` = 0.35s fast fill), zero phases render faded and are skipped. Token is
  canvas-drawn near-white with a black outline ring (`TempoOutlinedToken` — no mid-fill
  color flip, no per-frame layout lag); phase glyphs (`TempoPhaseGlyph`) are white
  vector paths with a uniform black rim on every side. Both readable on the empty
  square and the violet fill; pause phases
  (stretch bottom + peak top) share the pause-bars icon, eccentric/concentric use
  down/up arrows. The squares are the shared `TempoSquareShell` — same size/border/fonts
  as the editor.

## Previous-set preview: match type, skip zeros, inherit last set

When a strength exercise screen opens ([StrengthExerciseViewModel](../app/src/main/java/com/mygymapp/ui/screen/strengthexercise/StrengthExerciseViewModel.kt), [SupersetViewModel](../app/src/main/java/com/mygymapp/ui/screen/superset/SupersetViewModel.kt)), the grey "previous" defaults must be picked **like-with-like** along these rules:

- **Match the slot context.** An exercise can be performed as one of three mutually exclusive kinds in a session, exposed as `WorkoutExercise.slotContext` (`SlotContext.NORMAL` / `WARMUP` / `DAILY`): **daily** (`isDaily`), **warmup** (`excludeFromTonnage && !isDaily`), or **normal** (neither). Note `isDaily` wins — a fixed-daily entry also carries `excludeFromTonnage = true` but is `DAILY`, not `WARMUP`. The preview is sourced only from prior sessions where this exercise had the **same** `slotContext`. Comparing only `isDaily` is wrong — it conflates warmup with normal; filtering on `!excludeFromTonnage` is wrong — it conflates daily with warmup.
- **The all-time PR badge uses the same `slotContext` filter.** The "PR: reps × weight" line is the highest-tonnage set *ever* for this exercise, but only within the current slot's `slotContext`. Before Phase 77 it filtered `!excludeFromTonnage`, so a fixed-daily slot's PR was pulled from the exercise's unrelated *routine* appearances (and vice versa) — a daily run at 13×16 for weeks could show "PR: 11 × 16", below its own pre-filled numbers.
- **Bodyweight exercises show the PR against body weight, not the materialized load.** For an `isBodyweight` exercise the PR badge reads `reps × bwBaseWeightKg` — the lifter's body weight when that set was logged — not `reps × weight` (which for bodyweight is only `bwLoadPercent%` of that number, e.g. `75% × 80 = 60`). PR *selection* is still by materialized `reps × weight`, so the chosen set doesn't change; only its display does. The body weight rides along in `PreviousSet.bwBaseWeightKg` / `TonnagePr.bwBaseWeightKg` (sidecar schema v2). If it's unknown (legacy set, no weigh-in on file) the strength screen shows `PR: reps` only and the superset badge is hidden.
- **Two PR badges: the best-e1RM set on top of the best-tonnage set.** As of Phase 92 the screens show two centered lines — `RM`ᴾᴿ`: reps × weight` stacked 2dp above `T`ᴾᴿ`: reps × weight` (the `PR` is a small subscript; shared `PrBadge` composable in `CommonComposables.kt`). The `RM` line is the single set with the highest Epley estimate (`weight × (1 + reps/30)`) ever recorded in this `slotContext` — a *separate* record from the tonnage PR (`ContextStats.rmPr` vs `.pr`, sidecar schema v3), since a heavy low-rep single can win one and not the other. **Both badges show the set itself (`reps × weight`), not the computed 1RM** — the user wanted to see which set produced the record. The e1RM comparison is done in `ExerciseStatsCalculator` (`estimate1RM` from `TonnageMath.kt`); the screen never computes it. For a bodyweight exercise the `RM` badge is hidden unless `rmPr.bwBaseWeightKg` is known (the stored `weight` is materialized load otherwise). `RmPr` / `SupersetMemberUi.prE1rm{Reps,Weight}` carry the raw set to the screen.
- **Both come from the stats sidecar now, not a history scan.** As of Phase 79 the ViewModels read `workoutRepository.getExerciseStats(id).forContext(slotContext)` — a single small `history/_stats/{id}.yaml` read — instead of parsing every session file that contains the exercise (`getSessionsForExercise` ×2, once for previous and once for PR; ×N for a superset). The sidecar stores `previousSets` (most recent performed session), `previousSessionDate`, `pr`, `rmPr` (best estimated 1RM), `hasPriorRealTonnage` — plus, as of schema v6, `previousHistory*` (up to 5 recent performed sessions per weighting approach, newest first), `previousSessionId*`, and `prSessionDate` / `rmPrSessionDate` — all pre-split by context. See [STORAGE.md](STORAGE.md#exercise-stats-sidecar-history_statsexerciseidyaml). The rules above are the sidecar's derivation rules — implemented once in `ExerciseStatsCalculator`, so nothing about *what* "previous"/"PR" mean changed, only where it's computed. `ActiveRoutineViewModel.exercisesWithPriorTonnage` uses the same sidecar's `hasPriorRealTonnage`. The record dates (`prSessionDate` / `rmPrSessionDate`) and `previousSessionDate` / `previousHistory*` stay saved in the sidecar and populated on the ViewModel state, but the strength/superset screens intentionally don't show them — the badges render `reps × weight` only, with no `· 12/08` suffix and no `Ultima volta: …` row.
- **Skipped sessions never feed the sidecar.** As of schema v6 `ExerciseStatsCalculator.performedSetsFor` returns empty for any slot where `WorkoutExercise.isUntouched()` (`!completed || completedEmpty`) — a skip persists the on-screen pre-fill for walk-back continuity, but must not advance "last performed", count toward PR, or enter `previousHistory*`. Before this, a skipped session's retained pre-fill was indistinguishable from performed work and moved `previousSessionDate` forward.
- **"Previous" is also split by weighting approach (manual load / bodyweight / assisted), not just by slot context.** Sidecar schema v4 introduced the manual/bodyweight split; **schema v5 adds a third slot, `previousSetsAssisted`**, for assisted-machine sets. `previousSets` holds the most recent real *manual-load* session, `previousSetsBodyweight` the most recent real *bodyweight* one (materialized `weight`), `previousSetsAssisted` the most recent real *assisted* one (materialized net `weight`, but the pre-fill reads back `PreviousSet.assistOffsetKg` — the raw machine number — not `weight`). Every consumer that compares today's work against history — the strength/superset grey pre-fill and `ActiveRoutineViewModel`'s change badge — picks via `ContextStats.previousSetsFor(exercise.loadMode)` (the active-routine list carries `loadMode` on `ActiveExerciseUi` for exactly this; the switched-exercise on-demand baseline reads the same sidecar slot rather than walking history). Reason for the split: an exercise reconfigured from manual load to bodyweight (Copenhagen adduction went from a `weight: 1.0` placeholder to `bwLoadPercent 75` of ~78 kg) was comparing ~1947 kg against ~32 kg and rendering a **+5005%** change badge, which then line-wrapped the fixed-width badge column into an unreadable smear; the same reasoning applies to a manual↔assisted switch. When the matching-approach slot is empty the exercise reads as "primo dato" (and `TonnageAndRmChange` also clamps any `|pct| ≥ 1000` to `>999%` as a backstop). `pr` / `rmPr` / `hasPriorRealTonnage` deliberately stay all-time across all three approaches — the net-weight materialization makes an assisted set directly comparable to a manual-load one for tonnage/e1RM purposes; only the raw-number pre-fill needs the split.
- **Inherit the last set for extra sets.** Sets are matched positionally (`previousSets.getOrNull(i)`). If today has more sets than the previous session recorded, the extra indices fall back to the **last non-zero previous set** (`lastMeaningfulPrev`) rather than showing 0-0. (This stays in the ViewModel — the sidecar stores the raw previous sets, not the positional fill.)
- **Check "has current data" per set, not per exercise.** `StrengthExerciseViewModel` used to gate the whole exercise on one `hasProgress` flag (`currentSets.any { reps>0 || weight>0 }`): filling in set 1's reps flipped that flag, and every *other*, still-untouched set switched from showing its previous-session value to showing 0-0 on the next recompose/reopen — looking exactly like "the preview stopped working." Each set must decide independently, the way `SupersetViewModel` already did it: `curr = currentSet.takeIf { it.reps > 0 || it.weight > 0.0 }`, falling back to `prev` only for that one set.
- **Row count is the max of the live slot and the routine plan (Phase 205).** `setCount = max(session sets, routine sets, 3)`: a mid-visit "+ Add set" (appended to the session on disk immediately, as a neutral set) survives a reopen, while a completed-compact save (only the touched sets persisted — see the untouched-exercise guard) never shrinks the next visit back to the performed count. The added row inherits the last set's numbers as a grey proposal and is removable ("- Remove") only while still untouched.

## Image caches — two of them

- `gymdata/cache/images/` is [ImageCacheRepository](../app/src/main/java/com/mygymapp/data/repository/ImageCacheRepository.kt) — persistent, never evicted, used for exercise link images referenced from markdown.
- `gymdata/image_cache/` is Coil's LRU disk cache, 100 MB cap.

They are not interchangeable. See [STORAGE.md](STORAGE.md#root-layout).

## YouTube in WebView: don't

`WebView + YouTube embed` is not viable on Android — MediaCodec writes decoded frames to a driver-level Surface that bypasses all `LAYER_TYPE` settings and Compose compositing (confirmed with `adb logcat`: `setOutputSurface BAD_INDEX`, codec runs but frames are invisible). Use `CustomTabsIntent` from `androidx.browser:1.8.0` — [MediaPreview](../app/src/main/java/com/mygymapp/ui/components/MediaPreview.kt) does this.

## Kotlin getter clash

Don't name a private property `fooBar` and a function `getFooBar()` — Kotlin generates a getter `getFooBar()` for the property that clashes with the function. Use a distinct name.

## Ghost session prevention

Entering an active routine creates the `.md` file eagerly (so `StrengthExerciseViewModel` can locate the session by `sessionId`). If the user backs out before filling any data, the empty shell would be persisted — prior to Phase 16 this left 21/76 sessions as ghosts on disk.

**The rule (Phase 97): a session with a blank `completedAt` is a ghost, full stop.** How
much was logged into it — completed exercises, filled sets — does not matter. The app cannot
tell a crash from a deliberate exit at boot time, and the deliberate trade-off is "always
clean up" rather than "keep a possibly-recoverable session". `WorkoutRepository.isGhostSession()`
delegates to `WorkoutSession.lifecycle().isGhost` (`data/model/SessionLifecycle.kt` — the
single definition of the on-disk envelope/slot states `SessionLifecycle`/`SlotLifecycle`,
with pure `canFinalize`/`canRegister`/`canSwitch`/`canComplete` guards and `isAllClosed()`;
`isUntouched()`, `isSwitchEligible()`, `withExerciseSwitched` and `withExercisesStarted`
all delegate to it, so the truth tables can't drift between readers). Disk format unchanged.
`ActiveRoutineViewModel.onCleared()` reloads the session and
deletes it on the same condition (after always stopping the Polar stream — see below).
`sessionFinalized` (set true only in the "Termina"/register path) is what tells `onCleared`
the user left without registering.

Two boot-time entry points in `MainViewModel.init`, in order:
1. **`WorkoutRepository.deleteUnfinalizedSessions()` — unthrottled, every launch.** Walks
   `history/` for any `.md` with blank `completedAt`, deletes it plus its `ecg/{id}.ecg`.
   This is what guarantees "closed the app mid-session ⇒ gone at next start" — it must not
   wait on a throttle. Cheap: only unfinalized sessions are touched (normally zero or one).
2. **`WorkoutRepository.runMaintenance()` — throttled to once per 12h** via a sentinel
   (`history/_idx/.last_maintenance`) holding the last-run epoch millis in its content
   (mtime fallback for pre-Phase-173 sentinels; a future-dated stamp fails open and runs
   rather than locking cleanup out on a backwards clock). The expensive pass: prunes sessions older than 3
   months and removes `gymdata/ecg/*.ecg` whose `sessionId` has no matching `history/**/*.md`,
   in one walk that parses each session file once (merged from three walks in Phase 68). It
   still reaps any unfinalized session it sees as a cheap backstop, but step 1 is the guarantee.

**Always stop the Polar stream in `onCleared`**, not only for ghost sessions: if the user finalizes the routine but doesn't tap "Registra", the stream would otherwise keep writing to the `.ecg` file until disconnect.

**Deleting a ghost session must not touch the stats sidecars.** `WorkoutRepository.delete()` / `runMaintenance()` rebuild an exercise's `_stats/` sidecar only when the removed session was **completed** (`completedAt.isNotBlank()`) — a ghost/incomplete session never fed a sidecar (`save()` only merges completed sessions), so rebuilding on ghost cleanup is pure waste. It's also actively harmful: ghost cleanup runs on the `clearScope` after every back-out, and a full per-exercise history rebuild there was holding the repo mutex long enough to stall the *next* routine open's `save()` by up to ~2.4 s (Phase 79). Same reasoning as the [`completionSaved` mutex discipline](#completionsaved-pattern) — background work on the shared lock is on the critical path of the next screen.

## Switch exercise

Lets the lifter swap a slot's exercise mid-session (machine occupied, no motivation for that
lift today) without polluting the original exercise's history with reps/weights that never
happened on it. Purely a per-session record — the routine on disk is **never** touched, so the
next session from the same routine proposes the original exercise again by default.

**Eligibility** (`WorkoutExercise.isSwitchEligible()`): a slot can be switched only while it has
zero recorded sets (`hasNoRecordedSets()` — the same per-set-type check the ghost-session guard
above uses, factored into one place) and hasn't already been switched (`substitutedFor == null`).
Once switched — or once a real set exists — the slot is locked for the rest of the session: no
re-switch, not even back to the original. Offered for NORMAL **and fixed-daily** slots
(FORZA/STRETCH): never for warmup, and never for CARDIO (which has no switch affordance at
all — the icon/gate exists only in Strength/Stretch/Superset). A daily slot keeps
`isDaily`/`excludeFromTonnage` through the swap, so `slotContext` stays DAILY: the fallback
baseline in `ActiveRoutineViewModel.applyExerciseSwitch` reads the sidecar's DAILY context for
it (NORMAL otherwise), like `init` does for the precomputed maps.

**The icon mirrors the Complete button.** The swap icon is shown only while the current visit
is untouched — the Complete button still reads "Salta" (per-member in a
superset, `done` for stretch). Touching any value hides the icon: the slot now holds real
in-progress work and a swap would silently discard it. Conversely, `withExerciseSwitched()`
takes `allowDiscardRecordedSets` (passed `true` by the three exercise ViewModels only when
the current visit is untouched, on a freshly-reloaded session): a slot whose *on-disk* sets
were locked by an earlier accidental touch stays recoverable — the swap itself is the
explicit confirmation that the partial work may go. Completed and already-switched slots stay
locked either way, and the switch ViewModels reload the session fresh instead of trusting
their possibly-stale `currentSession` copy.

**Candidates**: same `bodypart` **and** same `ExerciseType` as the slot's current exercise
(`ExerciseRepository.getSwitchCandidates`), excluding every exercise already occupying a slot
in the current session (`excludeIds` — otherwise a switch could create a duplicate slot for the
same exercise). The filtered `ExercisePicker` route
(`exercises/pick?bodypart=..&type=..&excludeIds=..`) reuses the existing picker screen with
these as optional query params — all empty/no-op for the original RoutineEdit picker.
The `type` param only *preselects* the matching type chip (still tappable — the lifter can
switch to another type); only `bodypart` + `excludeIds` stay hard filters, with cardio
always passing the bodypart lock (it has no meaningful bodypart — otherwise the Cardio chip
would land on an empty list). The bodypart row stays hidden in the switch picker (it would
only ever show the one locked chip), and the empty state names the locked bodypart/type
instead of the generic "tap +" hint (the picker has no + action).

**Mutation**: `WorkoutSession.withExerciseSwitched(oldExerciseId, newExercise)` (extension
function next to `WorkoutExercise` in `WorkoutSession.kt`) re-verifies eligibility itself and
returns `this` unchanged if not eligible, so callers can check `result === session` for
"nothing happened" instead of duplicating the guard. The slot keeps its position and its
warmup/daily/tonnage flags — only `exerciseId/exerciseName/bodypart/type/sets` change, plus
`substitutedFor = oldExerciseId` recording the original for history/sync (goes to the server
as-is inside the raw session file — no `SyncApi`/`SyncWorker` change needed). This function is
the **only** place that ever writes the switch to disk. It's called from the three exercise
ViewModels — `StrengthExerciseViewModel.switchExercise`, `StretchExerciseViewModel.switchExercise`,
`SupersetViewModel.switchExerciseAt(memberIndex, id)` (a superset's members are independent
slots, one can be switched while another already has sets) — each of which does its own
`workoutRepository.save(...)` right after. `ActiveRoutineViewModel` does **not** call it — see
"Two ViewModels, one session file" below for why that matters.

**Re-navigation, not in-place mutation**: after a switch is saved, the exercise screen
re-navigates to the same route with the new `exerciseId` in the path (`popUpTo` the old route,
`inclusive = true`) instead of mutating its own state — these VMs load everything (history,
rep range, name, previous-session preview) one-shot in `init{}` from `SavedStateHandle`, so a
fresh VM instance for the new id is simpler and safer than replaying that logic mid-flight. The
picker result flows back through the standard `savedStateHandle.set("pickedExerciseId", id)` /
`LaunchedEffect` pattern (same as `completedExerciseId`); Superset uses one key per member,
`pickedExerciseIdSide{N}` (N = 1-based member position), chosen via
`ExercisePicker.createRoute(..., resultKeySide = N)`, so a switch on one member can never
cross-apply to another.

**Two ViewModels, one session file — the bug this section exists to prevent regressing.** The
active-routine list (`ActiveRoutineScreen` / `ActiveRoutineViewModel`) and the exercise screen
(`StrengthExerciseScreen` / `...ViewModel`, etc.) are two **separate** ViewModel instances, each
holding its own in-memory copy of "what's in this session." `ActiveRoutineViewModel` builds its
`_uiState.exercises` list exactly once, in `init`, from the routine at session start — it has no
mechanism to notice that a *different* ViewModel later rewrote the session file out from under
it. The first working version of this feature saved the switch correctly (the file on disk was
right) but never told `ActiveRoutineViewModel` about it — so completing the switched exercise
and returning to the list still showed the **original, pre-switch exercise** as "to do," because
`markExerciseCompleted`/the row renderer were reading a `_uiState.exercises` entry that still
had the old `exerciseId`. Reproduced and fixed on-device (not caught by the build — there's no
automated test coverage here, see "Piano di verifica" in the feature's design doc).

The fix: the exercise screen, right before re-navigating, also writes
`previousBackStackEntry?.savedStateHandle` `"switchedExerciseIds"` — same
`savedStateHandle`-result pattern `completedExerciseId` already uses — onto the `ActiveRoutine`
back-stack entry specifically (not its own). The value is a **queue** of `"old,new"` pairs
joined by `";"` (`appendSwitchResult`/`parseSwitchResults` in `AppNavigation.kt`, pure and
tested): two switches before returning to the list must not overwrite each other, and every
key is observed via `getStateFlow(...).collectAsState()` (a one-shot `get()` can miss a result
that lands without a recompose). `AppNavigation`'s `ActiveRoutine` composable
applies each pair in order via
`ActiveRoutineViewModel.applyExerciseSwitch(oldId, newId)`, which does **not** touch disk (the
exercise screen already did) — it only re-reads the already-saved session file to catch
`currentSession` up, then patches the matching `_uiState.exercises` entry in place (same
`ActiveExerciseUi` construction the old single-VM version used) and backfills the on-demand
progression baseline described below. **Any new "in-session" mutation that can originate from a
screen other than `ActiveRoutineScreen` needs this same two-step wiring** (screen saves to disk
→ notifies `ActiveRoutineViewModel` via a `savedStateHandle` result key observed on its
back-stack entry) — it will silently show stale data in the list otherwise, exactly like this
bug did, and nothing will fail loudly because the disk state is genuinely correct the whole time.

**Progression stays per-exercise**: `StrengthExerciseViewModel`/`SupersetViewModel` already
look up progression history via `WorkoutRepository.getSessionsForExercise` (global, cross-routine
— keyed off the exercise index, not the routine), so a switched-in exercise gets a correct
previous-set preview automatically once the screen re-navigates with its id. The one place that
needed extending is `ActiveRoutineViewModel`: its `previousTonnageByExercise`/
`previousBestE1RMByExercise` maps are precomputed once at session start from
the per-exercise stats sidecars — i.e. only cover the routine's *original* exercises.
`applyExerciseSwitch` risolve il riferimento del badge con `resolveSwitchBaseline`: il
confronto è contro l'esercizio *sostituito* (il pianificato), così tonnellaggio% e RM% ci
sono anche quando i due esercizi sono diversi — ha senso perché gli switch candidati sono
stesso bodypart+tipo e i pesi sono netti materializzati, quindi confrontabili. Solo quando
il sostituito non ha alcuno storico si ripiega su quello proprio del subentrato (stessa
lettura sidecar like-with-like di `exercisesWithPriorTonnage`); se manca anche quello, la
riga mostra "primo dato". `exercisesWithPriorTonnage` segue la stessa precedenza, così
`isFirstTimeTonnage` è falso quando c'è un riferimento dal sostituito. The precomputed
fast-path for non-switched exercises is untouched.

**Post-switch equivalence hint (Phases 205–207).** After the re-navigation, the new strength
screen shows how to match the replaced exercise: target = the tonnage of its LAST usable set in the latest session
(like-with-like on the ORIGINAL slot context and weighting approach), reps =
the middle of the NEW exercise's own `defaultRepRangeMin/Max` (`midReps()`, falling back
to the replaced last set's reps when unset), weight = `weightForSameTonnage()` rounded **up** to
the nearest 0.5 kg — pure in `TonnageMath.kt`, tested in `TonnageMathTest`. For
bodyweight the banner shows `setCount x suggestedReps = target`, where suggestedReps =
`repsForSameTonnage()` at the materialized body weight (bwLoadPercent% of the latest
weigh-in, same materialization as completion — no weigh-in falls back to repsMid); assisted
loads show `setCount x repsMid = target` with no suggestion. No history on the replaced
side = no banner (the active-routine "Sostituito: …" row already covers that case).
The hint also seeds every untouched set row, overriding the replacement's own history
(`suggestedReps ?: repsMid`, plus the suggested weight for manual load) as a grey proposal
via `resolveSetPrefill()`; in-progress session data wins over both. The completion tonnage
badge uses that same last-set target multiplied by the number of sets actually recorded,
so a different set count does not itself produce a negative change. Without an original
reference, the replacement's own history remains the fallback.

**Switch + complete nella stessa navigazione — i due result arrivano insieme.** Quando il
lifter completa un esercizio *appena sostituito* senza ripassare dalla lista, al pop finale
l'entry di `ActiveRoutine` contiene **sia** `"switchedExerciseIds"` **sia**
`"completedExerciseId"`, e `AppNavigation` li osserva con due `LaunchedEffect` separati che
partono nella stessa ricomposizione: `applyExerciseSwitch` e `markExerciseCompleted`
giravano in concorrenza facendo read-modify-write sulla stessa `_uiState.exercises`. Il
completamento non trovava il nuovo id (la lista aveva ancora il vecchio) oppure veniva
sovrascritto dallo switch con `completed=false` — la riga restava "da eseguire" con
"Sostituito: …" pur col disco corretto (e rientrando mostrava i numeri salvati col pulsante
grigio "Salta", perché i flag `touched` non sopravvivono alla VM). Tre contromisure, tutte in
`ActiveRoutineViewModel`: (1) un `completionMutex` serializza i due handler; (2)
`applyExerciseSwitch` riporta il `completed` già su disco (`newSlot.completed`, la write del
Complete è atterrata prima del pop) costruendo la riga già completata, e rivaluta
`allCompleted` con `finalizeSession` come fa `markExerciseCompleted`; (3) la costruzione del
badge vive nella condivisa `ActiveExerciseUi.withCompletionFrom(reloadedExercise)` (con le
pure `tonnageChangePct`/`rmChangePct`, coperte da `ActiveRoutineBadgesTest`), così i due
ordini di arrivo convergono allo stesso stato invece di divergere.

**A zero-touch visit must not lock the slot.** Exercise screens pre-fill every set with the
previous session's numbers, so the values on screen are not the lifter's input until a picker
is touched — but the back-navigation write (`saveProgressOnExit`, via `onCleared`) used to
persist those pre-fills verbatim, fabricating recorded data and permanently hiding the switch
icon on re-entry. It always struck the first uncompleted exercise (the one the lifter peeks
into) while never-visited slots below stayed swappable. The shared
`ExerciseSessionViewModel.mergeExitSets(built, touched, completed, entry)` now resolves each
set on exit: touched sets (or explicit completions, which intentionally keep pre-fills via the
completed-empty guard) persist the on-screen value, untouched ones keep whatever was on disk
at entry — zeros for a fresh slot. Real input is never deleted, only *new* recorded data
requires a touch. STRETCH single-exercise slots were already immune (eligibility keys off
`done`, and the exit path never sets it).

## Cardio blocks & "no superset" guard

`ExerciseType.CARDIO` (see [POLAR.md](POLAR.md#cardio-blocks)) is a third exercise type
alongside FORZA/STRETCH, but structurally different: no pre-configured set count, no rep
range — `CardioExerciseScreen`'s "Inizia"/"Termina" appends one
`ExerciseSet.Cardio` block at a time. Two things fall out of that:

- **`RoutineEditScreen`'s "Sets"/rep-range fields are hidden for CARDIO, replaced by a
  single "Durata cardio" (minutes) picker** — `ActiveRoutineViewModel` builds an empty set
  list for a CARDIO exercise regardless of `RoutineExercise.sets`, since that field is
  meaningless for it. `RoutineExercise.timePerSetSeconds` is repurposed to hold the total
  configured block duration (not "per set" — CARDIO has no sets) that
  `CardioExerciseViewModel`'s countdown reads at session time (see
  [POLAR.md](POLAR.md#cardio-blocks)).
- **Cardio exercises can never be superset members.** `SupersetViewModel`/`SupersetScreen`
  only know how to interleave FORZA (reps/weight) or STRETCH (timeSeconds/done) sets — their
  exhaustive `when(exerciseType)` branches hit an explicit `error("Cardio exercises cannot be
  superset members")` for CARDIO rather than silently mishandling it. This is a defense-in-
  depth guard: the actual prevention is upstream, in `RoutineEditScreen`, where the
  "Superset" link button never appears next to a CARDIO exercise in the first place.
- **No `bodypart`.** The `BodyPartAutocomplete` field is hidden in `ExerciseEditScreen` for
  CARDIO — `bodypart` is forced to `""` on save regardless of stale UI state
  (`ExerciseEditViewModel.saveNow()`/`onCleared()`). Grouping by bodypart wouldn't mean
  anything for a cardio exercise anyway.
- **Own fixed list section, not grouped by bodypart.** `ExerciseListViewModel.applyFilter()`
  partitions CARDIO exercises out of the bodypart `groupBy` entirely, into their own
  `cardioExercises` list (sorted by name), which `ExerciseListScreen` always renders as a
  "Cardio" section pinned at the very top — ahead of the (arbitrarily-ordered, by
  `groupBy` iteration order) bodypart groups. Without this, a CARDIO exercise's blank/
  placeholder bodypart would land it in a stray group mixed in wherever `groupBy` happened
  to place it, making it easy to miss when browsing (as opposed to searching by exact name).
  Applies to both the plain exercise list and the routine-editor exercise picker, since both
  share `ExerciseListScreen`/`ViewModel` (`pickerMode` flag).

When any `when` on `ExerciseType`/`ExerciseSet` stops compiling after touching this area,
that's the compiler doing its job — every exhaustive branch is a place that genuinely needs a
decision for the new case, not a mechanical fixup. (`ExerciseCard`'s type-label `Text` was a
near-miss here: an `if/else` on `type == FORZA` rather than a `when`, so CARDIO silently
displayed "Stretch" — since it isn't an exhaustive `when`, the compiler had nothing to flag.
Prefer exhaustive `when` over `if/else` for anything branching on `ExerciseType`, even a
two-way UI choice, specifically so a third case can't silently fall into the wrong branch.)

- **Cardio block rules are pure (`ui/screen/cardioexercise/CardioBlockState.kt`, ISM-19):** `cardioButtonState()` (RUNNING > DONE > IDLE), `cardioCompletion()` (only IDLE-with-nothing skips), `closeOpenCardioBlocks()` (kill-recovery close), `exitSaveBlocks()` (back-navigation never force-closes), `cardioBlockAverage()`. The Screen's private button enum moved there; jobs/timers/HR collection stay in the ViewModel. Tested in `CardioBlockStateTest`.

## Scale link (BleScaleManager)

Phase 208: check `acceptsScaleConnect` on the source state before opening a GATT.
CONNECTING→CONNECTING also represents a refused duplicate. Discovery and CCCD
subscription share a 30-second timeout; CONNECTED requires successful descriptor
acknowledgement. Failure releases the GATT; callbacks from retired GATTs are ignored.
On API 33+, the synchronous `writeDescriptor` return value uses
`BluetoothStatusCodes.SUCCESS`; callback status uses `BluetoothGatt.GATT_SUCCESS`.

Haptic API guards: `Vibrator.areEffectsSupported` requires API 30; the
`VibrationAttributes.createForUsage` factory and `vibrate(effect, attributes)`
overload require API 33. Keep newer calls behind explicit SDK checks inside the
interaction handler, including avoiding unsupported global initializers.

The VitaFit scale link is `ScaleConnectionState` (`DISCONNECTED`/`SCANNING`/`CONNECTING`/`CONNECTED`) driven by UI entries, two timers (30s scan timeout, 1.5s post-weigh-in auto-disconnect) and four BLE callbacks. Every transition goes through the pure `reduceScaleLink(state, event)` (`data/scale/ScaleLinkState.kt`, ISM-21, tested in `ScaleLinkStateTest`): `START_SCAN`/`CONNECT_REQUEST` only leave their origin states (a CONNECT tap while already connected is refused whole-operation instead of leaking the live `gatt`), `SERVICES_FAILED`/`DISCONNECT_REQUEST` change nothing (the async `GATT_DISCONNECTED` flips), and a failed discovery staying CONNECTING is a documented quirk — adding a CONNECTING watchdog is one event + one arm, but the retry/timeout policy needs the real device to validate. Frame merge (`ScaleReading.mergedWith`: weight and composition packets only carry their own fields) and the save guard (`shouldSaveWeighIn`: positive impedance + averaged weight) are pure in the same file.

## Polar foreground service + reconnection

`PolarStreamingService` is a foreground service (type `CONNECTED_DEVICE`) that keeps the BLE connection alive when the screen is off between sets — Android **requires** an FGS to show an ongoing notification, so it can't be removed while keeping a reliable background connection. The ongoing notification lives on channel `polar_hr_channel_min` at `IMPORTANCE_MIN` (no status-bar icon, collapsed, silent). A channel's importance is immutable after creation, so the id is versioned (`_min` suffix) and the legacy `polar_hr_channel` is deleted in `createNotificationChannel()`.

**Scan keepalive on the connection screen.** The same FGS has a scan-only mode (`ACTION_SCANNING`, title "Searching for Polar…") used only while `HeartRateScreen` is composed. Without it Android throttles/stops background BLE scans once the phone screen turns off, so putting on the strap with the phone locked did nothing until the user unlocked (which re-ran the `ON_RESUME` scan). `HeartRateScreen` holds it via `PolarManager.holdScanForeground()` and releases it on dispose; `deviceConnected()` clears `scanForegroundStarted` and the normal `start()` action takes the service over, so the hand-off never tears down a live link. `stopScan()` only disposes the scan itself and never the scan-only FGS — `HeartRateScreen` stops and immediately restarts the scan on `ON_RESUME`, and a STOP/START race would otherwise kill the keepalive. The global auto-scan from `AppNavigation`/`MainScreen` does **not** hold the FGS: it remains best-effort with the screen off, no permanent notification when nobody is waiting.

Disconnect handling in `PolarManager`:
- A `userInitiatedDisconnect` flag distinguishes `disconnect()`/`shutdown()` from an unexpected BLE drop. `lastConnectedDeviceId` is remembered for reconnection.
- On an **involuntary drop during an active session** (`!userInitiatedDisconnect && hrSeriesActive`): the FGS is kept alive (notification → "Reconnecting…"), a **high-importance heads-up alert with sound** fires on the separate `polar_hr_alert` channel (`notifyDisconnected`), and `scheduleReconnect()` retries `connectToDevice` every 10s until it returns or the user disconnects. Outside a session a drop is a quiet stop (no alert/retry — usually the user removing the strap).
- Session counters reset at **session start** (`startHrSeriesCapture`), NOT on `deviceConnected` — otherwise a mid-session reconnect would wipe accumulated `sessionCalories`/`sessionTrimp` (this is what produced the 14 kcal session on a yesterday's drop). The 60s readiness measurement is likewise skipped on a mid-session reconnect (`if (!hrSeriesActive)`).
- `stopHrSeriesCapture()` (session end) does a **hard** teardown of everything the session justified: it cancels the reconnect loop, clears the alert, calls `PolarStreamingService.forceStop()` **unconditionally** (a "connectedDevice" FGS has no justification once no session is running — even if the strap stays connected for the HR screen), and calls `api.setAutomaticReconnection(false)`. Turning the SDK auto-reconnect off here is the fix for the recurring "notification stuck after I closed the app and switched the strap off" bug: left on, a later power-off keeps the link in `CONNECTING` and the `deviceDisconnected` teardown never arrives — or the SDK silently reconnects and `deviceConnected()` re-`start()`s the service. `startHrSeriesCapture()` reverses both (auto-reconnect back on, FGS re-`start()`ed) **iff a strap is already connected** as the new session begins.
- **`PolarStreamingService.stop()` cannot rely on `startService`.** When the app is backgrounded and the strap powers off, `context.startService(ACTION_STOP)` throws `BackgroundServiceStartNotAllowedException` and the stop is silently dropped — this is what left the ongoing notification on screen indefinitely. `stop()` now wraps the intent in try/catch and *always* falls through to `forceStop()`, which cancels `NOTIFICATION_ID` + `ALERT_NOTIFICATION_ID` directly via `NotificationManager` and calls `stopService()` (no-op if nothing runs). Every teardown path (`disconnect()`, `shutdown()`, `blePowerStateChanged`, the reconnect-timeout, out-of-session `deviceDisconnected`) routes through `stop()`, so all of them are now background-safe.
- **Same background-start rule for `start()`/`updateHr()`/`setReconnecting()`.** They all wrap their intent in try/catch (a backgrounded `startForegroundService`/`startService` throws instead of delivering), and `updateHr()`/`setReconnecting()` no-op when the service `isRunning` flag is down — never resurrecting a notification `forceStop()` just removed. `updateHr()` additionally fires through the pure `HrNotificationThrottle` (send on first sample, then only on change AND (≥5s since last OR ≥5 BPM jump)): the old every-sample ~1 Hz rate was ~3600 intents/hour for a notification nobody watches mid-set, and every one of those was a crash/restart-loop ticket while backgrounded.
- The disconnect alert is cleared on the next `deviceConnected`.
- **Link decisions are pure (`data/polar/LinkRecovery.kt`, ISM-07/09):** `reconnectTick` (AbortStale/GiveUp/Attempt + `anchorReconnectStart`), `hrWatchdogDecision` (stale-display vs restart, independent), `shouldParkForStandby`/`shouldEnsureStreaming`. `PolarManager` only executes them — handlers, disposables and SDK calls untouched. Tested in `LinkRecoveryTest`.
- **Service notification mirror is pure (`ui/service/ServiceLinkState.kt`, ISM-14):** `ServiceLinkState.onAction` + `serviceNotificationTitle`. `PolarStreamingService` only executes them. Tested in `ServiceLinkStateTest`.
- **Drop diagnostics.** `deviceDisconnected` logs `rssi=` (the strap's last-known value from `PolarDeviceInfo`, usually 0/stale on Android — logged anyway) and `hrGap=` (ms since the last HR sample landed). The gap is the only "why" Android's BLE stack actually gives us: a gap that grew for seconds before the link died ⇒ range/signal fade; a fresh sample right up to the drop ⇒ 2.4 GHz interference or a lost electrode contact. Each involuntary mid-session drop is also pushed onto `sessionDrops` and exposed via `disconnectStats: StateFlow<DisconnectStats>` — a `List<SessionDrop>` (`atElapsedSec`, `rssi`, `hrGapSec`, plus a per-drop `cause`: gap ≥4s ⇒ `RANGE_OR_FADE`, else `INTERFERENCE`) plus `everyDropAutoRecovered`. Reset at session start alongside the counters; **not** cleared by `stopHrSeriesCapture()`, so the end-of-routine screen (`SessionProgressViewModel`, only when `justCompleted`) can read it live off the `@Singleton` before the next session wipes it. Rendered as `PolarConnectionBox` right under the server-sync box — one row per drop (`m:ss · RSSI · HR-gap · cause`).
- The Polar SDK has its own automatic-reconnection layer beneath `PolarManager`'s (`PolarBleApi.setAutomaticReconnection`), independent of the `userInitiatedDisconnect` flag. `api.disconnectFromDevice()` alone does **not** stop the SDK from silently reconnecting to a still-powered, still-nearby H10 moments later — which fires `deviceConnected()` again and resurrects `PolarStreamingService`'s notification even after `onTaskRemoved`/`disconnect()` already tore it down. `disconnect()` calls `api.setAutomaticReconnection(false)` right before `disconnectFromDevice()`; `connectToDevice()` **and** `startHrSeriesCapture()` (when a strap is already connected) set it back to `true` so a genuine mid-workout drop still auto-recovers, and `stopHrSeriesCapture()` turns it back off at session end (see the `stopHrSeriesCapture()` bullet above).
- **"Connected" ≠ "sending data" — UI shows `linkStatus`, not `connectionState`.** When the strap loses power the app must not keep showing a live green "connesso" with a frozen HR. `PolarManager.linkStatus: StateFlow<PolarLinkStatus>` (`CONNECTED` / `NO_SIGNAL` / `CONNECTING` / `DISCONNECTED`) is a pure view (`linkStatusOf()`) over three inputs and never changes the real connection:
  - `receivingData` — `true` on each HR sample, `false` by the data watchdog after `DATA_STALE_MS` (5s). `CONNECTED && !receivingData ⇒ NO_SIGNAL`. Watchdog tick is 1s (`WATCHDOG_TICK_MS`) just so this flips promptly; the 10-15s stream-restart thresholds it also enforces are unchanged.
  - `noSignalGrace` — set for `NO_SIGNAL_GRACE_MS` (15s) on an **involuntary out-of-session** drop (`!userInitiatedDisconnect && !hrSeriesActive`), so `linkStatus` reports `NO_SIGNAL` for that window instead of jumping to grey. This phone's H10 drops the BLE link almost instantly on power-off — there is no 20-30s supervision-timeout window to lean on. Cleared on real reconnect / `disconnect()` / `shutdown()` / BLE-off, else expires → `DISCONNECTED`.
  - Shared `PolarLinkStatusIcon` (`ui/components/`) is the only place the four icons/colours live. `NO_SIGNAL` keeps `HeartRateBar` visible (BPM + zone chip → ⚠️, TRIMP holds its last value) and hides `LiveEcgCard`.
  - **Accepted limitation:** during the grace window the SDK's `setAutomaticReconnection(true)` (kept on for mid-workout recovery) re-grabs the browning-out strap a few times, each grab flashing green briefly. Not worth fixing while **in-session** behaviour is intact — `hrSeriesActive` gates all of the above, and a mid-session drop still runs the 5-min reconnect loop + audible alert + `PolarConnectionBox`.

## "Polar won't connect" is usually a dead CR2025, not a code bug

Before touching reconnect logic, rule out the battery — this failure mode looks exactly like a software bug and has burned real debugging time. A H10 whose cell is spent **stops advertising entirely**: it is invisible to every BLE scan, so `api.searchForDevice()` emits nothing, `deviceConnecting` never fires, and the UI shows no state change at all (not even the "searching" indicator). The reconnect loop then logs attempts forever against a device that isn't there.

The trap is that the cell still measures ~3.0V on a multimeter. A multimeter draws microamps; what kills the strap is internal resistance (~15Ω new, hundreds of ohms spent) dropping the rail below brownout during the ~10 mA transmit peak. Open-circuit voltage stays nominal to the very end. For the same reason the reported percentage is useless below ~70% — see `BATTERY_WARNING_THRESHOLD` in `PolarManager`.

Diagnosing it, in order:
1. `adb logcat | grep -i "BluetoothLeScanner\|bt_shim_scanner"` — if `Start Scan with callback` and `Scan: in shim layer started` appear, the app is doing its job and the silence is the device's.
2. `adb shell dumpsys bluetooth_manager | grep -A30 "Bonded devices"` — the H10 line shows `[ACL BR/EDR:N LE:N]` when not connected, plus a last-seen timestamp. A timestamp days old with the strap supposedly in range means it isn't transmitting.
3. Wet the electrodes and wear it. The H10 has no power switch — it wakes on conductivity between the electrodes and is genuinely off when dry, so a bench test with the strap on a table proves nothing.

Corollary for battery life: the ~400 h Polar quotes is for plain HR streaming. This app also records ECG at 130 Hz, which is a far heavier radio duty cycle, so expect substantially less — roughly 3 months at ~10 h/week of ECG-recorded sessions.

### Active-hours tracker (`BatteryLifeRepository`)

Because the percentage is a near-flat voltage proxy with no "hours remaining" in it, the connection screen shows the current cell's **active hours** measured against **our own historical average cell lifespan** — `42 / 68 h` — to the right of the `%`. Before any cell has been swapped out there is no average yet, so it falls back to `42 h attive · 11 gg`. State lives in `gymdata/_sync/battery_life.yml` (local-only, never synced), exposed as `PolarManager.batteryLife: StateFlow<BatteryLifeState?>`, seeded on every `batteryLevelReceived` and advanced by connected-time spans (below).

- **Install/swap detection is manual only.** The HR screen's battery % is tappable and offers a "Did you replace the battery?" confirm (`resetForNewBattery`): credible outgoing hours join the lifespan history, `installedAtDate = today`, `activeSeconds = 0` — no extra visible button, the dialog explains the tap. `BatteryLifeRepository.reduce` (fed by every battery reading) only seeds the very first cell and advances `lastLevel`/`lastReadingEpochSec`; it never resets the cell, however much the level rises. The old automatic ">5-point rise = new cell" detector (`JUMP_RESET_THRESHOLD_PCT`) was removed in Phase 192: the percentage is a flat voltage proxy, so it missed real swaps (~100% before and after) and could fire on a noisy reading.
- **On a swap, the outgoing cell's `activeSeconds` is appended to `pastLifeSeconds`** — but only if it clears `MIN_CREDIBLE_LIFE_SEC` (2 h), so a pull-and-reinsert or a double swap doesn't drag the mean toward zero. `BatteryLifeState.avgLifeHours` is the mean of that list (null while empty); `measuredCellCount` is its size.
- **Active time is connected time, not callback gaps.** `PolarManager` anchors a timestamp on every BLE connect, flushes the elapsed span via `addActiveSeconds()` on every disconnect, and checkpoints it every `BATTERY_HEARTBEAT_MS` (5 min) while connected — so a process death loses at most one heartbeat, never a whole session. Single flushes are capped at `MAX_SPAN_FLUSH_SEC` (15 min) against missed beats / clock jumps; non-positive spans are dropped. The old design (wall-clock gap between consecutive battery callbacks, capped at 30 min) measured ~0 h forever in practice: the H10 pushes a battery level essentially once per connect, so every inter-session gap exceeded the cap and was discarded. Battery callbacks now only seed the first cell and advance bookkeeping; they never add time or reset the cell (that would double-count).
- All the logic is the pure `reduce(prev, level, nowEpochSec, today)` function (swap detection + bookkeeping) plus `addActiveSeconds()`; file I/O is a thin wrapper. Unit-tested in `BatteryLifeReducerTest` / `BatteryLifeSpanTest`.
- **The active-hours counter changes color as wear increases**, independent of the reported `%` (which, per above, stays flat near 100% for most of the cell's life and is useless as a warning signal on its own): amber past `ACTIVE_HOURS_WARNING_THRESHOLD` (20 h), red past `ACTIVE_HOURS_CRITICAL_THRESHOLD` (30 h) — both in `PolarDeviceBox` ([ReadinessCard.kt](../app/src/main/java/com/mygymapp/ui/screen/heartrate/ReadinessCard.kt)).

## ECG raw file: send-then-delete, no local analysis fallback

Phase 208: MYGMECG1 cannot encode gaps. A restart preserves the first contiguous
raw segment and records no further raw samples for that session; live ECG can
still restart. Full segmented recording needs a versioned server format. Never
truncate earlier samples, append across gaps or insert artificial samples.
`awaitIdle` joins the actual writer chain; deletion is queued after its drain.

`ActiveRoutineViewModel.registerRoutine()` no longer calls `analyzeSessionEcg` at all — deep ECG analysis (Pan-Tompkins, RMSSD/SDNN/pNN50/Poincaré, arrhythmia markers) moved server-side entirely (see [SYNC.md](SYNC.md#fourth-record-type-raw-ecg), [POLAR.md](POLAR.md#post-session-analysis)). `EcgAnalyzer`/`PolarManager.analyzeSessionEcg()` still exist in the codebase, unused — left in place rather than deleted, since the raw file format they parse is unchanged and they cost nothing while dormant.

Raw `.ecg` file handling is now a simple send-then-delete, with no "keep for offline inspection" fallback (that fallback existed only because local analysis could fail and you'd want to retry/inspect it — with no local analysis at all, there's nothing to retry):

- **Sync configured (end-of-session upload is forced)**: enqueued in `EcgSyncLedgerRepository` unconditionally (no analysis result to gate on). `EcgSyncWorker` deletes the file only after a confirmed server upload (`SENT`), or after 30 days pending (`expireStale()`).
- **Sync not configured**: the file is deleted immediately — with no local analysis and no server to send it to, nothing would ever consume it.

`EcgAnalyzer.analyze()`'s structured logs (`file too small`, `only N peaks`, etc.) are dead code paths now — harmless, but don't expect to see them in `app.log` anymore since nothing calls `analyze()`.

Gzip temp-file cleanup: `EcgSyncWorker` compresses in-memory (`ByteArrayOutputStream` + `GZIPOutputStream`), not via a temp file on disk, specifically to avoid needing a `try/finally` cleanup step — simpler than the alternative and there's no leaked file to worry about if the worker is killed mid-run.

Header timestamp is wall-clock ns-since-epoch via `EcgRecorder.epochTimestampNs()` (`currentTimeMillis × 10⁶`) — never `System.nanoTime()`, which is monotonic-since-boot and shifted every recording by an arbitrary per-boot offset the server can't undo (it derives cardio-block ranges from `startTimestamp + sampleRate`).

Missing-file entries are dead-lettered, never retried: `EcgSyncWorker` calls `EcgSyncLedgerRepository.markDead()` (→ `EXPIRED`, out of `getPending`) when the `.ecg` is gone — the recording window is over at finalize, so the file can never reappear and `markFailed` + `retry()` would wake the radio every 4h forever. Same for ghost-swept sessions: `deleteUnfinalizedSessions` returns the deleted ids (`GhostSweepResult.deletedSessionIds`) and `MainViewModel` marks them dead at boot; `WorkoutRepository.sessionFileExists()` (filename scan, no parse) lets the worker distinguish the reason it records.

- **ECG watchdog restarts route through the escalation cap** (ISM-10): `ecgWatchdogDecision()` (`data/polar/LinkRecovery.kt`) answers restart/stay from the same timestamps the old inline checks used, and the caller still goes through `scheduleEcgRestart` — a silent hang eventually forces a reconnect instead of looping forever. Tested in `LinkRecoveryTest`.

## R-peak threshold must be local, not global-max

`EcgAnalyzer.panTompkinsDetect` used to derive its adaptive threshold from `integrated.max()` over the **whole** recording (`threshold = maxVal * 0.3`, floor `maxVal * 0.1`). A gym session almost always contains a single motion artifact (strap shift, a heavy rep, adjusting the strap) whose integrated value is an order of magnitude above any real QRS complex — confirmed on real `.ecg` files pulled off-device (`adb shell run-as com.mygymapp cat files/gymdata/ecg/{id}.ecg`) where the ratio of global-max to the p99.99 percentile was ~18x on a failing recording vs ~2.7x on a working one. Once that one artifact set the global max, the threshold was pinned far above any real beat for the rest of the multi-hour session, so `analyzeSessionEcg` returned `null` (peaks < 2) on essentially every registered session — every `.ecg` file on the test device back to May had been kept as a failure.

Fix: threshold is now `trailingMax(integrated, windowSize = sampleRate * 5) * 0.5` — a rolling max over the trailing 5s, computed in O(n) via a monotonic deque (`trailingMax`). One artifact only poisons detection for ~5s around itself instead of the whole file. Validated against real recordings (Python replica of the exact algorithm) landing near the plausible HR range (~90-95 bpm during a lifting session) instead of 1 peak total.

## YAML compaction in session frontmatter

Two rules applied in `WorkoutParser.toMarkdown` + `MarkdownParser.formatValue`:

1. **2-decimal rounding for Doubles/Floats** at serialization. Store full precision in memory, write a readable value to disk. Applies uniformly — set `weight: 14.0` stays `14.0`, `vo2max: 46.142857142857146` becomes `46.14`.
2. **Omit-zero for ECG/HRV/recovery fields** (`ecgBeats`, `ecgDurationSec`, `ecgAvgHr`, `ecgSessionRmssd`, `ecgPacCount`, `ecgPauseCount`, `ecgIrregularBeats`, `cardiacDriftBpmMin`, `restingHr`, `hrr60s`, `sdnn`, `pnn50`, `poincareSd1`, `poincareSd2`, `poincareRatio`, `afibSuspicionEpisodes`): not serialized when zero. `tonnageByBodypart` also drops zero-valued entries.

The reader (`WorkoutParser.fromMarkdown`) defaults missing numeric fields to 0 via `as? Number ?: 0.0`, so older files stay readable and newly omitted fields round-trip cleanly.

## YAML string escaping in frontmatter

Every frontmatter string field (`name`, `bodypart`, `link`, `exerciseName`, `routineName`, …)
is free text the user typed into a text field — not a fixed enum. `MarkdownParser`'s
`formatValue`/`serializeYaml` escape `"` → `\"`, `\` → `\\`, and flatten `\n`/`\r` to a space
before wrapping a string in the double-quoted YAML scalar (`key: "value"`) it writes.

This matters because the failure mode without it is silent: a literal `"` in, say, an exercise
named `Push-up "diamond" variant` would terminate the quoted scalar early and corrupt the rest
of that line. Every repository's `ensureLoaded()`/read path already wraps per-file parsing in
`catch (_: Exception) { /* Skip malformed */ }` (so one bad file can't crash a directory scan)
— which means the corrupted record doesn't error, it just vanishes from the list on next load,
with no toast, log line, or crash to point at why. See `MarkdownParserTest` for the escaping
round-trip coverage.

`MarkdownParser.parse()` doesn't need a matching unescape step — snakeyaml-engine's `Load`
already understands standard YAML double-quoted-scalar escaping, so `\"`/`\\` decode back
correctly on their own.

## Rep-range invariant

`repRangeMin > repRangeMax` used to slip through. Editors now symmetric-clamp:
- raising min above max pulls max up with it,
- lowering max below min pulls min down with it.

Applies in both `ExerciseEditViewModel.onRepMin/MaxChange` and `RoutineEditViewModel.updateExerciseRepMin/Max`. One-shot boot migration (`fixInvalidRepRanges` in `ExerciseRepository` and `RoutineRepository`, guarded by `.reprange_fixed` sentinel files in `exercises/` and `routines/`) repairs any pre-existing `min > max` by setting `max = min`.

## Home load: `HomeStateLoader`, two-phase but only on first load

The home screen's state is built by the `@Singleton` `HomeStateLoader`, not `MainViewModel`. `MyGymApp.onCreate` calls `homeStateLoader.refresh()` immediately so the work overlaps Activity/Compose creation; `MainViewModel` just exposes `homeStateLoader.state` and calls `refresh()` again on resume / `routinesChanged`. Concurrent `refresh()` calls coalesce (`force = false` joins the in-flight job; `force = true` cancels + restarts).

`loadHomeState()` emits **twice on a cold start**: phase 1 = the 4 gitgraph history rows (from the `_gitgraph.yaml` cache, fast) + a schedule-row *scaffold* (routine names only) with `isLoading = false`, so the screen paints in ~200 ms instead of waiting ~500 ms for the current-week session files to parse; phase 2 = the schedule row's session outcomes + `today*` fields, a beat later.

**The phase-1 emit is guarded by `everCompleted`** — a `@Volatile` flag set once a phase-2 (fully-populated) state has been emitted. It fires while nothing complete has ever been shown; after that, every load (a normal `refresh()`, a routine change, *and a `force` refresh that cancels a first load mid-flight*) holds the last complete state on screen and swaps in one go at phase 2. Emitting the scaffold then would blank the schedule row's outcomes for ~100 ms — a visible flicker. Don't key this off `_state.value.isLoading` (the old bug: a `force` refresh landing between phase 1 and phase 2 of the first load saw `isLoading == false` and skipped phase 1, leaving the scaffold on screen until its own phase 2).

`GitgraphHistoryCalculator.dayCell` is the single per-day status/%/cardio rule — used for both the cached history rows and the live current-week row, so they can't diverge. Parsing helpers (`getSessionsInRange`, `getLastSessionForRoutine`) parse their in-range `.md` files concurrently; `getLastSessionForRoutine` walks newest-filename-first and stops at the first completed session (plus same-day siblings) instead of parsing a routine's whole history.

The loader's own coordination is pure too (ISM-23): `refreshCommand()` (START / JOIN_RUNNING / CANCEL_AND_RESTART), `shouldEmitScaffold()`, `scheduleCellSession()` (today's column never reads the per-date map) and `openRoutineForColumn()` (first non-completed, else first), pinned in `HomeLoadDecisionsTest`.

## Derived-data sidecars

Phase 208: a missing/stale stats cache is rebuilt from source history before it is
treated as complete; `merge(null, currentSession)` alone loses prior PRs. Missing
exercise indices fall back to source scans. Restore invalidates the migration
sentinel/indices/sidecars before history writes, rebuilds indices and reloads both
catalog repositories before list signals and forced Home refresh.

Session read-modify-write uses `WorkoutRepository.updateSession` under one mutex.
Exercise saves merge only owned slots via `saveExerciseSlots`, preserving other
slots and the session envelope. Strength/stretch set-count writes run in tap order
on `clearScope` and are joined before completion/exit. Switch eligibility and
visit-start stamps are applied inside the repository transaction.

Two pre-computed caches now live under `history/` — the exercise-stats sidecars (`_stats/{id}.yaml`) and the home gitgraph cache (`_gitgraph.yaml`). Both follow the same shape, and a third should too:

1. A `data class` model with a `SCHEMA_VERSION` companion constant and a doc comment stating exactly what each stored field means under the current version.
2. A **pure** `…Calculator` object that derives the model from parsed `WorkoutSession`s — no `Context`, no I/O — with a JUnit test. Where there's both a full-rebuild and an incremental path (stats), a test pins that they agree.
3. A `…Parser` object that round-trips the model to/from front-matter-only YAML via `MarkdownParser`, with a round-trip test.
4. `WorkoutRepository` owns the lifecycle: read → *check schema (and any identity field) before serving* → on miss, recompute **outside** the write mutex → take the mutex only to persist, re-checking for a concurrent writer first. Invalidate on the events that can change the derived value; a schema bump needs no migration code (mismatch ⇒ lazy rebuild). The one-time index migration wipes all sidecars.

Traversing `history/` for these: use `WorkoutRepository.historyMonthDirs()` / `historySessionFiles()`, not an ad-hoc `listFiles()` walk — they're the one place the `_idx`/`_stats` reserved-name skip lives.

- **Maintenance verdict is a pure `MaintenanceAction`** (ISM-29): `decideMaintenanceAction(fileDate, session, cutoffDate)` returns Keep / DeleteMalformedName / Delete(kind, exerciseIds, affectsStats), and `runMaintenance`'s loop is a `when` over it. The sidecar rule falls out of `SessionLifecycle` — only a completed pruned session rebuilds (ghosts carry `affectsStats = false` by construction). Pinned in `MaintenanceActionTest`.

## Atomic file writes + ledger quarantine + restore allowlist

Phase 208 additions:

- Rename uses `AtomicFiles.writeRenamedText`: commit the new copy before deleting
  the old path. A failed replacement retains the original.
- Ledger `markSent`/`markFailed` require the expected drained row, compared under
  the mutex. A late upsert receipt cannot acknowledge a new delete or new content.
  Missing-source worker outcomes also check their expected row; explicit cleanup
  may dead-letter by id. Raw ECG deletion requires an accepted receipt.
- Uploads hash and send the same immutable snapshot. `BackupVerifier` uses a
  conditional receipt; `markRestored` is reserved for actual restores.
- Quoted YAML strings/keys use `escapeLedgerString`, including backslashes and
  controls in HTTP errors. Empty ledgers are written as empty maps.

- **Never `File.writeText` a durable record directly** — use `AtomicFiles.writeTextAtomically` / `writeBytesAtomically` (`data/util/AtomicFiles.kt`: tmp file in the same dir + `fd.sync()` + rename). A kill mid-`writeText` used to leave truncated YAML that every reader's `catch { skip }` then silently dropped. The same helper covers sidecars, `.idx` files, ledgers, checkpoints and restore writes.
- **Ledgers quarantine, never amnese**: a truncated/wrong-shape ledger YAML is renamed to `<name>.corrupt-<epochMs>.bak` via `quarantineCorruptFile` (same package) instead of returning an empty map and forgetting every pending entry. Applies to all five ledgers (`Sync`, `Readiness`, `ScaleWeighIn`, `Ecg`, `Repo`).
- **Restore writes go through `RestorePathPolicy.isAllowedRestorePath`** (pure, tested): only `exercises/`, `routines/`, `history/YYYY/MM/`, `readiness/`, `scale/YYYY/MM/` `.md` files and `ecg/` `.ecg` files. Never `_sync/`, `logs/`, caches, `_idx`/`_stats`/`_gitgraph.yaml`, hidden files or anything with `..`/absolute/backslash/drive syntax. Both `applyRestoredFiles` and the manifest fallback filter with it.
- **Server URLs never throw**: build request URLs with `SyncUrlValidator.requestUrlOrNull` / `errorFor` INSIDE the `try` — a typo'd URL returns `Failure("URL non valido")`, it must never escape as `IllegalArgumentException` from `Request.Builder.url(...)` and crash a worker. `SyncConfigRepository.save` normalizes with `SyncUrlValidator.normalize`.
- **IDs are collision-checked**: mint with `GymIds.newSessionId/newExerciseId/newRoutineId/newReadinessId { exists }` (loops until unused) instead of a bare `UUID…take(8)`.
- **Ledger moves go through `SyncStatus.canTransitionTo`** (ISM-05): every `markSent`/`markFailed`/`markDead` in all five ledgers refuses (no-op, no write) anything outside the table — PENDING/FAILED → SENT/FAILED/EXPIRED, delete tombstones → DELETED_SENT or stay, SENT/EXPIRED terminal for worker outcomes. `enqueue`/`requeueIfChanged` (fresh hash wins), `markRestored` (server bytes), `markDeleted` (tombstone) stay sanctioned resets, and `resetAllToPending` preserves EXPIRED. Pure + pinned in `SyncTransitionsTest`.
- **Resync progress and verify-box outcomes are pure (ISM-25/26):** `resyncProgress()` (drained/total clamped 0..1, empty batch complete) and `backupVerifyOutcomeBox()` (HardFail → error-only, Done → report-only), shared by Options ("Verifica backup") and the end-of-session summary so exactly one of error/report is ever set. Options entry guards (`ecgDebugGate`: strap, then server) and the self-test live summary are pure in `ui/screen/options/OptionsOps.kt`. Tested in `OptionsOpsTest`/`BackupVerifyOutcomeBoxTest`.
- **Re-saving a session with a changed `date` moves the file**: `WorkoutRepository.save` snapshots the pre-existing `_*_id.md` file BEFORE writing, then deletes the stale path and removes it from the exercise index — otherwise the orphan double-counts tonnage/history.
- Kotlin gotcha this work surfaced: **`/*` inside a `/** */` KDoc opens a nested block comment** (Kotlin nests them), so writing `_sync/*.yml` in a doc comment un-closes the comment and fails compilation. Spell paths without the glob (`sync ledgers`) in KDoc.

## Crash reports & action trail

Android's own crash records (logcat crash buffer, DropBox, `ApplicationExitInfo`) rotate
away within days — a crash from last week is simply gone. So the app keeps its own, in
`gymdata/logs/` ([STORAGE.md](STORAGE.md#root-layout)), readable on the phone from
Options → Debug → **LOGS & CRASHES** (and shareable as a file via the `${applicationId}.logs`
FileProvider, scoped to `gymdata/logs/` only — never widen it). From a PC: `scripts/pull-logs.sh` copies
`gymdata/logs/` to `backups/logs/<timestamp>/` (read-only on the device; debuggable build).

- **`CrashReporter.install(this)` runs before `super.onCreate()`** in `MyGymApp`: no DI, so a
  crash while Hilt builds the graph is caught too. On any uncaught exception (coroutines
  included) it writes `crashes/crash-*.txt` — stack trace, app/device, thread, current
  screen, the action trail — plus an `E` line in `app.log`, then chains to the platform
  handler so the process still dies normally. The report uses a plain `writeText`, *not*
  `AtomicFiles`: inside a dying process the shortest path is the one likeliest to finish.
- **Boot pass** (`CrashReporter.recordPreviousExits`, API 30+): reads Android's
  `ApplicationExitInfo` history newer than `logs/.exit_info_seen`. Every exit becomes one
  `app.log` line; ANR / native crash / OOM / system kill (`ExitReasons.reportKind`) also get a
  report file (ANR with the thread dump, capped at 512 KB). Those are the deaths the
  in-process handler can't see — and their action trail is lost with the process.
- **Action trail = `Breadcrumbs`** (global object, memory only, 200 entries). Record *key
  actions*: navigation (MainActivity's `OnDestinationChangedListener`, real ids substituted),
  set edits / confirm / complete / switch / exit in the four exercise VMs, BLE state, and every
  `AppLogger` call. Anything that fires repeatedly (picker ticks) **must pass a `key`**: a run
  of same-key crumbs collapses into the latest one, so scrolling a weight picker leaves one
  line, not fifty. Never per-sample data (HR, ECG).
- **`AppLogger` levels**: `d` = logcat + trail only; `i`/`w`/`e` = logcat + `app.log` + trail;
  `w`/`e` with a throwable write the stack trace as indented continuation lines, which
  `LogRetention` keeps grouped with their header when pruning (90 days — same horizon as crash
  reports — then oldest-first down to half of the 5 MB safety cap). New `Log.w/e` in app code should go through `AppLogger` so they
  survive.
- `logs/` is diagnostics: excluded from sync, the full-store backup and restore
  (`RestorePathPolicy`).

## HRV baseline is derived from the `.md` files, never stored on the side

The rolling HRV-readiness baseline (14 LnRMSSD samples for the z-score, 7 resting-HR
samples for the VO2max window) is **recomputed on every measurement from the persisted
`readiness/*.md` files** (`ReadinessRepository.getLnRmssdHistory()` /
`getRestingHrHistory()` → `HrvBaselineCalculator`). It used to be mirrored into
`SharedPreferences("hrv_baseline")` as CSV — that store was the *only* real user data
outside `gymdata/`, so it wasn't in the backup tar or the sync pipeline, and a partial
restore / `pm clear` / differently-signed reinstall wiped it. The next measurement then
re-seeded from one sample and reported `NO_BASELINE` ("1/7 days") despite a full history on
disk (this happened on 2026-08-31 — Phase 94).

Rule: **anything that behaves like accumulated user state must be a file under
`gymdata/`**, not `SharedPreferences`. SharedPreferences is for config that a fresh install
is expected to re-ask for (server URL) — and even that is flagged as "wipeable, not a
backup" in the docs. The user profile followed this rule the hard way: `user_profile`
prefs were wiped by a baseline-profile run in Phase 118 and moved to
`exercises/_settings.md` (BACKUP.md §6). If you add another running aggregate, derive it from
its source records the way `HrvBaselineCalculator` does; don't cache it in prefs.

## `_`-prefixed files under `exercises/` are not exercises

`exercises/_settings.md` (file-backed user profile) lives under `exercises/` because the
server's repo-file endpoint only accepts paths under `exercises/`/`routines/`
(`backup-server-brief.md` §2.1), and both sides already excluded `_`-prefixed basenames
from the exercise views by convention (server SQL view skips them; `ExerciseRepository`
skips them on load). If you add another non-exercise repo file, put it under
`exercises/_*.md`, skip `_`-prefixed names in any new code that walks that dir as
exercises, and keep secrets out (server URL / bearer token must never ride the repo
pipeline — they authenticate against that very server).

## Per-exercise ViewModels: `ExerciseSessionViewModel`

Phase 209: toolbar and system Back call `requestExit()`, collect `exitSavedEvent`
and navigate only after persistence. `savePending` gates input/switches; `saveError`
is shown via snackbar. Completion and exit share a synchronized claim made before
the lazy job starts. `Exiting(job)` is joined on teardown just like `Completing(job)`;
an I/O failure returns to `Idle` for retry without emitting a navigation event.
Subclasses implement **suspending** `saveProgressOnExit()` and must not launch another
job or cancel `clearScope` themselves. The base owns launch/join/cancel; idle teardown
still performs a fallback save. This survives VM teardown, not process death.
`saveExerciseSlots` merges only slots whose exercise id **and `startedAt` visit stamp**
still match: an obsolete visit cannot overwrite a reopened slot. Preserve the VM's
original stamp when building its snapshot. JVM tests cover delayed writes, repeated
Back, teardown joins and retry; actual Android lifecycle still needs device smoke.

`StrengthExerciseViewModel`, `StretchExerciseViewModel`, `SupersetViewModel` and `CardioExerciseViewModel` extend `ui/screen/exercise/ExerciseSessionViewModel`, which owns the shared completion plumbing that was previously copy-pasted (and drifting) across all four: the `clearScope` `SupervisorJob`, `markCompletionAndSave { … }` (runs the completion write on `clearScope`, flips `completionSaved` after), `markSwitched()` (mark done without a write, for "Switch exercise"), and the `onCleared()` template (join the completion job then cancel the scope if finished; otherwise call the subclass's `saveProgressOnExit()`). Subclasses that also run a timer override `onCleared()` to cancel it, then call `super.onCleared()`. (Cardio was the last holdout — its completion used to run on `viewModelScope`, which teardown cancels; its exit path still differs: it persists a resumable open block rather than saving-as-incomplete.)

The teardown decision is the exhaustive `ExerciseSaveState` (ISM-03, same file): `Idle` → fallback exit-save; `Completing(job)`/`Exiting(job)` → join then cancel; `Switched(pendingCompletion)` → join then cancel, carrying a write that was still running when the switch landed. Pinned in `ExerciseSaveStateTest` and `ExitSaveProtocolTest`.

## Concurrent Home refresh and bounded restore (Phase 209)

- `HomeRefreshRunner` reserves a lazy job under its lock, then cancels/starts outside
  it. Plain concurrent refreshes coalesce even before dispatch. All UI publications
  (including `everCompleted`) pass through the generation guard; cancellation alone
  cannot prevent a stale publisher from overwriting a newer state.
- `UstarReader` rejects partial headers, payloads, padding and end markers; it checks
  header checksums, numeric overflow and PAX byte lengths. It drains bounded trailing
  padding so `GZIPInputStream` validates the CRC/trailer before returning success.
- `RestoreReadLimits` caps decompressed payload at 16 MiB per file, 32 MiB per
  tar/multipart batch, 64 KiB per tar metadata member and 20,000 tar entries. Tar
  trailing zero padding has a separate 1 MiB cap. Validate before allocation/narrowing.
  These are retention limits, not a guarantee of total process heap usage.
- Over-budget tar falls back to manifest. `restoreInBatches` applies/releases each
  batch before fetching the next; resource-limit failures split the requested paths
  recursively. Network failures do not trigger a retry storm. A single over-limit
  file remains an explicit failure; arbitrary-size file streaming is not supported.
- Scale units outside the known 0–3 codes are rejected; never default unknown units
  to kilograms. Actual device frames and valid accuracy values still need hardware.

## Baseline Profile

`:baseline-profile` is a `com.android.test` module (`androidx.baselineprofile` plugin) that
drives the app on a connected device to record the hot classes/methods of the cold-start
critical journey. The generated `app/src/release/generated/baselineProfiles/`
(`baseline-prof.txt` + `startup-prof.txt`) is **committed** and the plugin merges it into
`release` `assemble`/`bundle` (as `assets/dexopt/baseline.prof{,m}`);
`androidx.profileinstaller` then has ART compile those paths AOT at install time.
`BaselineProfileGenerator` records; `StartupBenchmark` measures the delta
(`CompilationMode.None` vs `Partial(Require)`).

**Scope is deliberately the cold-start path, not every screen.** The journey covers the
home + the shared infra reached from it (`WorkoutParser` / `MarkdownParser` / snakeyaml,
the repositories, base ViewModels, Compose + Hilt + Navigation runtime) plus the routine /
exercise lists and `SessionProgressScreen`. It does **not** start a live workout: reaching
`ActiveRoutineScreen` needs a routine scheduled for the generation-day weekday, and driving
a real session would either write to real data or need a debug seed hook — not worth it for
paths that aren't on the launch-to-home critical path (they pay a one-time JIT cost on first
open, which ART's own `speed-profile` then absorbs). If those screens ever need AOT
coverage, add a *separate* non-startup `BaselineProfileRule`, don't bloat the startup
journey.

Regenerate after a large refactor of the startup path or a dependency bump — with the
wrapper script, never by hand (a manual run already cost real user data once, Phase 118):

```bash
scripts/generate-baseline-profile.sh   # backup → generate → reinstall → restore (~20–30 min)
```

The script aborts before generating unless a verified gymdata tar exists, prunes to the
last 5 backups, and reminds you to re-enter the sync token (Keystore dies with the
uninstall) and commit the new `baseline-prof.txt`. Manual fallback if the script ever
breaks: `run-as … tar -cf - gymdata` out, verify with `tar -tf` (must exit 0 and list
files, not just the top dir), `:app:generateBaselineProfile`, reinstall debug,
`run-as … tar -xf -` back in.

Gotchas that cost time here:

- **Generation device**: needs a physical phone or an AOSP image where `ProfileInstaller`
  can actually install the profile — a standard Google-Play emulator image silently won't.
  A Play-Services *phone* is fine (the caveat is emulator-image-only).
- **`benchmark-macro` ≥ 1.4.0** is required: the 1.3.x `pm dump-profiles` parser chokes on
  the "Waiting for app processes to flush profiles…" line Android 14+/16 prints, and the
  generate step fails with an `IllegalStateException` about unexpected stdout.
- **The journey must not touch a system permission dialog.** A fresh `nonMinifiedRelease`
  install has no runtime permissions, so Home's `LaunchedEffect` fires BLE / notification /
  Health-Connect requests that then sit on top of the app and the whole run hangs
  (`am_instrument_timeout` is a year). `BaselineProfileGenerator.grantRuntimePermissions()`
  pre-grants all of them via `pm grant` first — including `android.permission.health.READ_STEPS`,
  which *is* adb-grantable on API 34+.
- **`testTagsAsResourceId`** is set on the NavHost (`AppNavigation.kt`) so UiAutomator can
  wait on `GitgraphView`'s `testTag("gitgraph")` — Compose exposes it as the **bare** tag
  string, so match `By.res("gitgraph")`, not `By.res("com.mygymapp:id/gitgraph")`.
- Don't run the generator in the normal `./gradlew test` / instrumented job — it's slow and
  device-specific. It has no CI wiring on purpose.
- `release` has `isMinifyEnabled = true` + `isShrinkResources = true` (on since Phase 111),
  so regenerate the profile **after** enabling/changing shrink rules — a profile recorded
  pre-shrink references stale method signatures (this ordering is enforced by the
  release-minify protocol below).

## Gradle wrapper

`gradle/wrapper/gradle-wrapper.jar` was copied from `~/.gradle/caches/` — there is no global Gradle installed on this machine. If the jar ever goes missing, pull it from a cached distribution rather than running `gradle wrapper` (which requires Gradle to be installed in the first place).

## ANDROID_HOME

Android Studio reads `sdk.dir` from `local.properties`. Command-line builds need `ANDROID_HOME=~/Android/Sdk` — see [README.md](../README.md#building).

## Dependency verification

Phase 210: [LINT-2026-12-12.md](LINT-2026-12-12.md) records the disposition of
every lint warning, selected upgrades and deferred migrations. Do not equate
`GradleDependency` with a vulnerability or adopt every proposed version at once.
Check release notes, Kotlin/AGP/SDK requirements, resolved transitives and advisories;
preserve the Android flavor of Guava and the 3.x lite Protobuf runtime used by Polar.
Security floors live in the version catalog and `dependencies.constraints` with
`because`, without global force. Test the SDK's precompiled messages for linkage
and wire compatibility when changing Protobuf; a successful app compile alone
does not check that. Keystore migrations and instrumentation tool upgrades need
their corresponding device smoke tests, with the normal backup requirements.
Keep deferred-update warnings visible; suppress only verified false positives at
the smallest scope with an explanation (e.g. stopService(Intent), not callbacks).

`gradle/verification-metadata.xml` pins sha256 checksums for every resolved artifact
(including the JitPack-built Polar SDK — the highest supply-chain risk here, since
JitPack compiles it from git on demand). Presence of the file turns verification on:
a tampered or unexpected artifact fails the build. After any dependency change
(add/bump/remove in `libs.versions.toml`), regenerate before committing:

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=~/Android/Sdk \
  ./gradlew --write-verification-metadata sha256 :app:assembleDebug
```

and commit the updated xml in the same change. sha256-only (no PGP keyring to maintain).

## Local test gate

Two safety nets, belt and braces. The local one is a git hook:
`scripts/git-hooks/pre-commit` runs `./gradlew test` before every commit and blocks
the commit on failure. It's tracked in the repo but git only reads `.git/hooks/`, which isn't
tracked, so it must be installed once per clone:

```bash
ln -sf ../../scripts/git-hooks/pre-commit .git/hooks/pre-commit
```

Skip it for one commit with `git commit --no-verify` (e.g. a WIP commit on a feature branch).

The remote one is GitHub Actions (`.github/workflows/ci.yml`, free tier is plenty):
unit tests + `assembleDebug` + unsigned `assembleRelease` on every push/PR, with a
pinned Temurin JDK 21. Deliberately device-free — no baseline-profile generation, no
instrumented tests — so it stays fast and hermetic; anything needing hardware stays a
local script (`scripts/generate-baseline-profile.sh`, `scripts/install-debug.sh`).

**The hook and every Gradle invocation need JDK 21**: the machine default JDK 25 breaks
Gradle before compilation, so prefix with `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`
(or the hook fails the gate for environmental reasons, not code ones). Sprint 4 pins the
toolchain in the build itself so the prefix stops being necessary.

Unit tests live under `app/src/test/` (pure JVM, no Android framework — no Robolectric/instrumentation
set up yet). Favor testing pure logic classes here: parsers (`data/parser/`), calculators
(`HrZoneCalculator`, `BodyCompositionCalculator`, `TonnageMath`), and model extension functions
(e.g. `WorkoutSession.withExerciseSwitched`) — anything that doesn't touch `Context`, BLE, or
file I/O directly. See the existing suite for the shape: `HrRecoveryMonotonicityTest`,
`WorkoutParserRoundTripTest`, `WorkoutSessionSwitchExerciseTest`, `HrZoneCalculatorTest`,
`TonnageMathTest`, `BodyCompositionCalculatorTest`.

## Versioning

Single source of truth: `appVersionCode` / `appVersionName` in `gradle.properties`, read by
`app/build.gradle.kts`. The scheme is `versionCode = CHANGELOG phase number`,
`versionName = 1.<versionCode>` (e.g. Phase 107 ships code 107 as `1.107`) — one glance at
an APK, a log line, or a sync `appVersion` tells you exactly which code produced it. The
installed version is also shown in Options → Debug.

Rules:

- Bump both in the same commit that closes a phase (the CHANGELOG entry + the bump travel
  together, so code and docs can never disagree about what shipped).
- One release per phase. A hotfix inside an already-shipped phase bumps the code by one and
  appends it to the name (`1.107.1` for code 108) — the `AppVersionTest` consistency check
  accepts both shapes.
- `AppVersionTest` (unit test, runs in the pre-commit gate above) asserts
  `VERSION_NAME == "1.$VERSION_CODE"` (or the hotfix shape) — the policy is enforced by a
  test, not by memory.
- `scripts/install-debug.sh` stamps the installed version into the pre-install backup
  filename, so a backup tar says which app build produced it.

## Claude Code data-guard hook

The CLAUDE.md backup banner is text, so it relies on the assistant obeying it, and
`.claude/settings.local.json` allows `adb shell *` without a prompt (so `adb shell pm clear`
would run silently). `.claude/hooks/guard-device-data.sh` is a `PreToolUse` hook on Bash that
returns `permissionDecision: "ask"` for every command pattern that can wipe `gymdata/` or
skip the backup. Since the harness enforces it, it overrides allow rules. It uses "ask"
rather than "deny" because the baseline-profile script legitimately uninstalls; the user
confirms after taking a backup. Blessed paths (`scripts/install-debug.sh`,
`scripts/pull-logs.sh`, the backup `run-as … tar -cf`) don't match. When adding a new
destructive script, add its name to the hook. To test it, pipe
`{"tool_input":{"command":"…"}}` into the script.

Not a git hook: git only runs on git events and never sees an `adb` command, so the guard
is run by the Claude Code harness on tool calls (wired in the tracked `.claude/settings.json`).
It only covers Claude's commands — one typed by hand in a terminal never reaches it. The
regexes match the whole command string, so lookalikes (`grep -rn "pm clear" docs/`,
`adb logcat | grep uninstall`) also prompt; an accepted cost of erring on the safe side.

Both device scripts refuse to guess when more than one device is attached (phone + emulator,
USB + Wi-Fi): they list the devices and ask for `ANDROID_SERIAL=<serial>`.

## Commits

One phase, one commit: the CHANGELOG entry, the version bump, the code, the tests and
the doc updates for a phase travel together, so no commit ever ships code its version
can't identify. Message format: `Phase <N> — <title>` (mirrors the CHANGELOG heading;
see `git log --oneline`). Never commit a phase's code without its CHANGELOG paragraph,
and never bump the version without the phase it ships. WIP checkpoints on a feature
branch are fine (`git commit --no-verify` to skip the gate), but squash them into the
phase commit before merging — `master` history reads as the phase log.

## Release minify

Release builds shrink + obfuscate (`isMinifyEnabled = true`, `isShrinkResources = true`;
keep-rules in `app/proguard-rules.pro`). The rules cover, in order of blast radius:
Hilt generated components, snakeyaml-engine (reflective construction), the Polar vendor
SDK, RxJava. App code needs no keeps — YAML parsing is manual casts, services are
manifest-referenced. If a new reflection-based dependency lands, its keep-rule lands in
the same change (never "we'll add it if it crashes").

Validation protocol (every minify/rules change, no exceptions):

1. `ANDROID_HOME=~/Android/Sdk ./gradlew assembleRelease` must be green with no new warnings.
2. Sign the unsigned APK with the debug key (smoke only — no Play Store here):
   `~/Android/Sdk/build-tools/36.0.0/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --out app-release-smoke.apk app/build/outputs/apk/release/app-release-unsigned.apk`
   (format is `pass:<password>` — `--ks-pass:android` is rejected as an unknown option)
3. Back up `gymdata/` with the `run-as … tar` one-liner (CLAUDE.md banner), then
   `adb install -r app-release-smoke.apk`, open the app, and run Options → Debug →
   self-test to 10/10 (it doubles as post-R8 math validation) + one real sync.
4. Regenerate the baseline profile **after** minify, never before (the profile maps
   optimized code): `:baseline-profile:generateBaselineProfile` on a connected
   API 28+ device, commit the new `baseline-prof.txt`, rebuild release.

Debug builds are never minified — unit tests and daily installs stay fast.
