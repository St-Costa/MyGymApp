# MyGymApp — AI context

This file is the entry point for AI tooling. The details of the project live in [`docs/`](docs/); this file exists to give a fresh assistant a fast mental model and pointers to the right document.

> ## ⛔ STOP — BACK UP THE ON-DEVICE DATA FIRST
> ## ⛔ FERMATI — FAI IL BACKUP DEI DATI SUL TELEFONO PRIMA DI TUTTO
>
> **All user data lives ONLY in `/data/data/com.mygymapp/files/gymdata/` on the phone.**
> It is **NOT** in git and **NOT** on this machine. A phone-side full-store backup pipeline
> now exists (`docs/BACKUP.md`: sessions/readiness/scale/ECG + exercises/routines queue for
> upload), **but it is not a safety net you can rely on**: it only sends when a sync server
> is configured *and* reachable, the server side lives in the separate `MyGymApp_server`
> repo (fully built), and its config lives in
> wipeable `SharedPreferences`. **A backup you haven't verified is not a backup — take the
> tar below before any install/test op regardless.**
> Any `pm uninstall`, `pm clear`, `adb install` of a differently-signed APK, a
> `com.android.test` / baseline-profile / macrobenchmark run (those set
> `uninstall_after_test: true`), a factory-reset-ish `cmd package` call, or a wipe by the OS
> **destroys it permanently**. This has already happened once and cost the user real data.
> A Claude Code `PreToolUse` hook (`.claude/hooks/guard-device-data.sh`) turns those commands
> into a confirmation prompt for the user — take and verify the backup below *before* issuing
> one, and never work around the prompt. See
> [CONVENTIONS.md#claude-code-data-guard-hook](docs/CONVENTIONS.md#claude-code-data-guard-hook).
>
> **Standard way to build+install the debug build: run [`scripts/install-debug.sh`](scripts/install-debug.sh).**
> This is the prescribed procedure for "build/install the latest version" requests — it checks
> the device, backs up `gymdata/` **and** `shared_prefs/` (best-effort tar under `backups/prefs/`,
> restore with `scripts/restore-prefs.sh`), verifies the tar is non-empty, prunes old backups (keeps last
> 5, stored under `backups/gymdata/`), runs `assembleDebug`, then `adb install -r`. It aborts
> without installing if the backup fails or comes back empty. Do not hand-roll the steps below
> for a routine debug install — use the script.
>
> **Before ANY of the following — no exceptions, even "just a quick test":**
> building/installing a non-debug variant, running anything under `:baseline-profile` or
> `connected…AndroidTest`, uninstalling/reinstalling the app, changing its signing, or
> anything else that could touch the app's install or its `filesDir` that the script above
> doesn't cover — do the backup manually:
>
> ```bash
> # 1. Pull the data off the device (works only while a *debuggable* build is installed):
> adb shell run-as com.mygymapp tar -C /data/data/com.mygymapp/files -cf - gymdata \
>   > backups/gymdata/gymdata-backup-$(date +%Y%m%d-%H%M%S).tar
> # If the installed build is NOT debuggable, install the debug build first
> # (adb install -r app/build/outputs/apk/debug/app-debug.apk) — install -r keeps data —
> # THEN run the line above.
>
> # 2. Verify the tar is non-empty and lists real files before proceeding:
> tar -tvf backups/gymdata/gymdata-backup-*.tar | head
>
> # 3. To restore afterwards:
> adb shell run-as com.mygymapp tar -C /data/data/com.mygymapp/files -xf - < backups/gymdata/gymdata-backup-*.tar
> ```
>
> Keep the backup tar until the user has confirmed their data is intact in the app.
> If you cannot produce a verified backup, **do not proceed** — ask the user first.
> There is a server-sync feature (`docs/SYNC.md`) but it is opt-in, may be unconfigured,
> and its client config also lives in wipeable `SharedPreferences` — it is not a substitute
> for the tar backup above.

## What it is

Android gym tracking app. Kotlin + Jetpack Compose, dark-only, single activity. File-based storage (no database): everything is Markdown + YAML in `filesDir/gymdata/`. Optional Polar H10 integration for live HR, ECG, HRV, VO2max.

Build (JDK 21 — compilation uses a pinned toolchain; the Gradle daemon also needs a compatible JVM):
```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=~/Android/Sdk ./gradlew assembleDebug
```

Build **and install on the connected device**: use `scripts/install-debug.sh` (see the backup banner
above) rather than chaining `gradlew`/`adb install` by hand.

## Where to look

| Question | Doc |
|---|---|
| "How is the code laid out? Which ViewModel owns what?" | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| "Where is this stored on disk? What's the session YAML look like?" | [docs/STORAGE.md](docs/STORAGE.md) |
| "How does the heart rate / ECG / readiness stuff work?" | [docs/POLAR.md](docs/POLAR.md) |
| "How was old VitaFit scale history imported? Is there an official export?" | [docs/vitafit-cloud-api.md](docs/vitafit-cloud-api.md) |
| "There's an odd pattern — is this intentional?" | [docs/CONVENTIONS.md](docs/CONVENTIONS.md) |
| "What's still to do?" | [docs/BACKLOG.md](docs/BACKLOG.md) |
| "What happened over time?" | [docs/CHANGELOG.md](docs/CHANGELOG.md) |
| "How does syncing sessions/readiness/scale/ECG to the self-hosted server work?" | [docs/SYNC.md](docs/SYNC.md) (phone + server sides implemented; server lives in `MyGymApp_server`) |
| "How does the git-style full-store backup (exercises + routines too) work?" | [docs/BACKUP.md](docs/BACKUP.md) (phone + server side implemented) + [docs/backup-server-brief.md](docs/backup-server-brief.md) (the brief the server repo was built from) |

Per-Polar deep dive: [docs/polar/implementation-guide.md](docs/polar/implementation-guide.md).

## Crucial facts you'll need often

- **Phase 210 dependency review:** [lint decisions](docs/LINT-2026-12-12.md) cover
  every warning and deferred upgrade. Security constraints in `app/build.gradle.kts`
  raise vulnerable transitives without replacing Polar or the encrypted store;
  preserve Guava's Android flavor and Protobuf Lite 3.x, update catalog/checksums
  together and run the SDK compatibility tests. Device smoke remains required.
- **Phase 208 integrity contracts:** ledger outcomes compare the expected drained row;
  uploads hash/send immutable snapshots. Session finalization is awaited under the
  results mutex, and registration failure emits no success. Editors share `SaveOnce`;
  session mutations use `WorkoutRepository.updateSession`/`saveExerciseSlots`.
  Restore rebuilds history indices and reloads both catalog repositories. See
  [CONVENTIONS.md](docs/CONVENTIONS.md) and [the audit status](docs/AUDIT-2026-12-12.md).
- **ECG restart limitation:** MYGMECG1 cannot encode gaps. Keep the first contiguous
  raw segment on restart; live streaming can resume but no further raw samples are
  appended. Full segmented recording requires a coordinated server format change.

- **Storage root**: `context.filesDir/gymdata/`. Subdirs: `exercises/`, `routines/`, `history/YYYY/MM/`, `history/_idx/`, `ecg/`, `cache/images/`, `image_cache/`. Full detail in [STORAGE.md](docs/STORAGE.md#root-layout).
- **Session filename**: `YYYY-MM-DD_{routineId}_{sessionId}.md`. The routineId is in the filename so routine lookups don't need to parse YAML.
- **IDs**: `ex-{8hex}` for exercises, `rt-{8hex}` for routines, bare `{8hex}` for sessions.
- **User profile file**: `gymdata/exercises/_settings.md` (birthYear/height/weight/sex) is the profile source of truth — NOT `SharedPreferences` (migrated once, then deleted). `_`-prefixed files under `exercises/` are never exercises (server SQL view and `ExerciseRepository` both skip them). Secrets (server URL/token) stay in `EncryptedSharedPreferences` only — never in `gymdata/`, never on the server.
- **Event bus**: `DataChangedSignal` — edit VMs emit, list VMs reload. See [CONVENTIONS.md](docs/CONVENTIONS.md#datachangedsignal).
- **Derived-data sidecars**: `history/_stats/{exerciseId}.yaml` (per-exercise "previous"/tonnage-PR/1RM-PR/has-prior-tonnage, split by slot context) and `history/_gitgraph.yaml` (home's 4 pre-week history rows). Caches over the `.md` files; `.md` stays source of truth. Pure `…Calculator` + round-tripping `…Parser` + `WorkoutRepository` lifecycle; schema mismatch ⇒ lazy rebuild, no migration code. Same shape for any future one. See [CONVENTIONS.md](docs/CONVENTIONS.md#derived-data-sidecars) and [STORAGE.md](docs/STORAGE.md#exercise-stats-sidecar-history_statsexerciseidyaml).
- **`ExerciseSessionViewModel`**: base class for all four exercise VMs (Strength/Stretch/Superset/Cardio) — owns `clearScope`, `markCompletionAndSave`, `markSwitched`, the `onCleared` template. See [CONVENTIONS.md](docs/CONVENTIONS.md#per-exercise-viewmodels-exercisesessionviewmodel).
- **Exercise Back, Phase 209:** toolbar/system Back calls `requestExit()` and consumes
  `exitSavedEvent` after the durable write; `savePending` gates input, `saveError`
  permits retry. Subclasses implement suspending `saveProgressOnExit()`; the base
  owns launch/join/cancel. `onCleared` is a fallback, not the normal Back trigger.
- **`onCleared()` save**: dedicated `clearScope`, cancel inside `finally`. Never `runBlocking`. See [CONVENTIONS.md](docs/CONVENTIONS.md#oncleared-save).
- **`completionSaved` pattern**: exercise screens never call `onComplete()` from a button — the write lands on `clearScope`, flips `_completionSaved`, and fires the one-shot `completionEvent` (Channel + `receiveAsFlow`, consumed exactly once — never `LaunchedEffect(flag)`), so disk writes land before navigation reads them. See [CONVENTIONS.md](docs/CONVENTIONS.md#completionsaved-pattern).
- **Debugging a crash**: look in `gymdata/logs/crashes/` (stack trace + current screen + action trail) and `gymdata/logs/app.log` first — logcat/DropBox rotate away within days. **To read them: run [`scripts/pull-logs.sh`](scripts/pull-logs.sh)** (read-only on the device, copies to `backups/logs/<ts>/`, needs a debuggable build) — with a release build the user shares them from Options → Debug → LOGS & CRASHES. Kept 90 days. Repeated actions go into `Breadcrumbs` with a `key`. See [CONVENTIONS.md](docs/CONVENTIONS.md#crash-reports--action-trail).
- **Polar facade**: everything flows through `@Singleton PolarManager`. Screens observe its StateFlows — they do not own Rx disposables.
- **Two image caches**: `cache/images/` (ImageCacheRepository, persistent) and `image_cache/` (Coil LRU, 100 MB). Not interchangeable.
- **Ghost-session guard**: `ActiveRoutineViewModel.onCleared()` + unthrottled `WorkoutRepository.deleteUnfinalizedSessions()` at every boot (+ 12h-throttled `runMaintenance()` for pruning). Shell sessions (no data, no completed exercises) and their `.ecg` files get deleted both on back-out and at boot; swept ids dead-letter their ECG ledger rows (`markDead`). See [CONVENTIONS.md](docs/CONVENTIONS.md#ghost-session-prevention).
- **ECG raw file deletion**: `registerRoutine` no longer runs local ECG analysis at all (moved server-side) — if sync isn't configured, the raw `ecg/{id}.ecg` is deleted immediately (nothing local would ever consume it). If sync **is** configured, deletion is deferred to `EcgSyncWorker` — only after a confirmed server upload, or after 30 days pending. See [CONVENTIONS.md](docs/CONVENTIONS.md#ecg-raw-file-send-then-delete-no-local-analysis-fallback) and [SYNC.md](docs/SYNC.md#fourth-record-type-raw-ecg).

## Gotchas (the short list)

See [docs/CONVENTIONS.md](docs/CONVENTIONS.md) for the complete set. The ones that cost real time:

- Don't name a private property `fooBar` and a function `getFooBar()` — Kotlin's generated getter clashes.
- YouTube in WebView is unworkable on Android. Use `CustomTabsIntent`.
- Picker repeats use `detectTapGestures` + `handlePickerPress`: release/cancellation always cancels the press-owned repeat job. Never interpret cancellation as another timeout.
- `AutoSaveTextField` requires the `DisposableEffect.onDispose { pendingSave?.let(onSave) }` flush; without it, fast back navigation loses text.
- `StopwatchService.ACTION_START` must call `handler.removeCallbacks(tickRunnable)` before `postDelayed`.
- Gradle wrapper jar was copied from `~/.gradle/caches/` — there's no system Gradle.

## Claude Code tooling (`.claude/`)

- **Skills**: `/install` (wraps `install-debug.sh`, finds the phone), `/crash` (pull-logs + diagnosis), `/fase` (version bump + CHANGELOG + tests + `Phase N` commit).
- **Data-guard hook** (`.claude/hooks/guard-device-data.sh`, wired in `.claude/settings.json`): forces a user confirmation before `pm uninstall/clear`, `adb uninstall`, hand-rolled `adb install` / `gradlew install*`, instrumented tests and baseline-profile runs — even when a permission rule would allow them. See [CONVENTIONS.md](docs/CONVENTIONS.md#claude-code-data-guard-hook).

## Working conventions

- Use Edit/Write over shell `sed`/`echo`. Prefer editing existing files over creating new ones.
- When you find a disalignment between code and docs, update both in the same change.
- New patterns/gotchas → add them to [CONVENTIONS.md](docs/CONVENTIONS.md).
- Completed work → one paragraph in [CHANGELOG.md](docs/CHANGELOG.md) under a new Phase heading.
- **Write tests alongside non-trivial logic changes.** When a change adds or modifies pure logic
  (a parser, a calculator, a model extension function, a bugfix like [hrr60s monotonicity](docs/CHANGELOG.md))
  in a class that doesn't touch `Context`/BLE/file I/O directly, add or update a JUnit test under
  `app/src/test/` in the same change — don't wait to be asked. Skip it only for pure UI/Compose
  layout changes or Android-framework-coupled code with no test harness yet (see
  [CONVENTIONS.md#local-test-gate](docs/CONVENTIONS.md#local-test-gate) for what's testable today
   and the existing suite's shape). Run `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=~/Android/Sdk ./gradlew test` before
   considering the change done — a local git hook also enforces this at commit time, see
   [CONVENTIONS.md#local-test-gate](docs/CONVENTIONS.md#local-test-gate).
