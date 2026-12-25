# Full-store backup — git-style incremental sync of *all* app data

> Phase 215: the current conditional sync and repair protocol is described in §3.7.
> Earlier endpoint and UI descriptions below are retained as historical context. Deploy
> the updated server before installing the updated app.

> **Status:** **phone side implemented** (branch `feature/full-store-backup`, see
> CHANGELOG.md). **Server side implemented** too — `POST /v1/repo`, `GET /v1/manifest`,
> `GET /v1/file` and the git-commit-per-push hook are live in `MyGymApp_server` (brief:
> [docs/backup-server-brief.md](backup-server-brief.md)). This
> extends the existing session/readiness/scale/ECG sync (`docs/SYNC.md`) to cover **every**
> user-authored file — exercises and routines included — and turns the server's raw store
> into a versioned git repo so any past state is recoverable.
>
> **Why this exists:** on 2026-08-28 a `:baseline-profile` generation run uninstalled the
> app and wiped `filesDir/gymdata/`. Sessions/readiness/scale/ECG were recoverable from the
> sync server; **exercises and routines were not** (they were never synced) and had to be
> reconstructed from the per-exercise data embedded in session YAML — lossy (no image
> links, no notes, no `day`/`enabled`/`isWarmup`). This closes that gap.

Read `docs/SYNC.md` first — this document reuses its ledger, worker, request shape, Tailscale
setup, and reliability properties wholesale. Only the deltas are spelled out here.

---

## 1. Goal

At the end of every session (and whenever the app is opened), the phone pushes to the server **only
the files that changed since the last successful push** — hash-compared locally, exactly
like `git` sends only changed blobs. The server writes the bytes and makes a git commit.
Result:

- **Incremental**: a typical end-of-session push is 1–4 small text files, not the whole store.
- **Versioned**: every push is a commit → `git log` is the backup history, any prior state
  is `git checkout`-able, an accidental delete/edit is recoverable.
- **Complete**: exercises (incl. image/video `link` and free-text notes), routines (sets,
  rep ranges, superset links, warmup flags, `day`, `enabled`), sessions, readiness, scale
  weigh-ins, raw ECG. Everything a human authored.
- **Restore is one call**: `GET /v1/manifest` → diff against the local ledger → pull the
  missing/differing files.

### What is NOT backed up, and why

| Not synced | Reason |
|---|---|
| `history/_stats/*.yaml` | Derived cache. Rebuilt from `history/**/*.md` in <1 s on first read (schema-mismatch ⇒ lazy rebuild, see CONVENTIONS.md). |
| `history/_gitgraph.yaml` | Derived cache. Recomputed from session files when the window slides or the cache is dropped. |
| `history/_idx/*.idx` | Derived index. Rebuilt on first run (guarded by `_idx/.migrated`). |
| `cache/images/`, `image_cache/` | Re-downloadable from the exercise `link` URLs (which *are* backed up). |
| `SharedPreferences` (sync bearer, schedule) | Not files, never synced to the server (secrets + re-pair costs). Local safety net: `shared_prefs/` tar in `backups/prefs/` via `install-debug.sh`, restore with `scripts/restore-prefs.sh` — see §6. |
| Paired Polar/scale IDs | Mirrored, not excluded: `KnownPolarDeviceRepository` / `KnownScaleRepository` mirror every set/forget to `exercises/_devices.md` (same `_`-prefix convention as `_settings.md`), which rides this pipeline like any repo file; empty prefs self-heal from it on read and right after "Ripristina". Not secrets (ID on the sensor / MAC in any BLE scan). |

Backing up derived data would only add bytes and a chance of the cache disagreeing with its
source of truth. The rule: **sync what a human typed, never what the app computed.**

---

## 2. What changes vs `docs/SYNC.md`

`docs/SYNC.md` already ships four independent pipelines (sessions, readiness, scale, ECG),
each with its own ledger file, `…LedgerRepository`, `…SyncApi`, `…SyncWorker`, all draining
through WorkManager with exponential backoff. This adds a **fifth pipeline** for repo files
(exercises + routines) and a **git commit hook + restore endpoints** on the server.

```
NEW  data/sync/RepoLedgerRepository.kt     _sync/repo_state.yml
NEW  data/sync/RepoSyncApi.kt              POST /v1/repo   (multipart, same shape as /v1/sessions)
NEW  data/sync/RepoSyncWorker.kt           @HiltWorker, one-off runs only
NEW  data/sync/RestoreApi.kt              GET /v1/manifest, GET /v1/file   (restore path)
     ExerciseRepository.save()/delete()   → repoLedger.requeueIfChanged() / .markDeleted()
     RoutineRepository.save()/delete()    → same
     OptionsScreen                        → "Ripristina" action + repo count in status line
```

Everything else — the envelope, bearer auth, `contentHash` verification, `stored`/`duplicate`
idempotency, the "local ledger is authoritative, never ask the server what it has" principle
(§1.2 of SYNC.md) — is unchanged.

---

## 3. Phone side

### 3.1 Repo ledger — `filesDir/gymdata/_sync/repo_state.yml`

Same structure as the session ledger, keyed by **relative path** (not an 8-hex id, because
exercises/routines are identified by `{slug}-{id}.md` and the slug can change on rename):

```yaml
files:
  "exercises/bench-press-ex-a1b2c3d4.md":
    status: SENT                 # PENDING | SENT | FAILED | DELETED_PENDING | DELETED_SENT
    op: upsert                   # upsert | delete
    attempts: 1
    lastAttemptAt: 2026-09-04T20:11:03
    lastError: ""
    contentHash: "sha256:9f8e7d6c…"
    bytesSent: 412
    durationMs: 120
    serverStatus: stored
  "routines/pull-rt-71284f58.md":
    status: PENDING
    op: upsert
    attempts: 0
    lastAttemptAt: ""
    lastError: ""
    contentHash: "sha256:1a2b3c…"
  "exercises/old-typo-ex-deadbeef.md":
    status: DELETED_PENDING
    op: delete
    attempts: 0
    contentHash: "sha256:…"      # hash of the last-known content, for the tombstone
```

Owned by `RepoLedgerRepository` — in-memory cache + mutex + IO dispatcher, snakeyaml-engine
for read/write, mirrors `SyncLedgerRepository` exactly.

Key methods:

- `requeueIfChanged(relPath, bytes)` — compute sha256; if it differs from the stored hash
  (or there's no entry), set `status=PENDING, op=upsert, contentHash=<new>`. No-op if
  identical (this is what makes the push incremental).
- `markDeleted(relPath, lastKnownHash)` — set `status=DELETED_PENDING, op=delete`. Keep the
  entry (don't drop it) until the delete is confirmed `DELETED_SENT`.
- `markSent(relPath)` / `markFailed(relPath, error)` — as the session ledger.

### 3.2 Rename handling

`ExerciseRepository.save()` on a name change writes a **new** file (`{new-slug}-{id}.md`)
and deletes the old (`{old-slug}-{id}.md`) — filenames embed the slug. The hook must:

1. `repoLedger.requeueIfChanged("exercises/{new-slug}-{id}.md", newBytes)` — upsert the new path.
2. `repoLedger.markDeleted("exercises/{old-slug}-{id}.md", oldHash)` — tombstone the old path.

The server keeps both operations in one commit; the old path lands in `deleted/` (§4.3), the
new one is live. Same for routines. There is **no** "move" op — an upsert + a delete is
simpler and the server's git history still shows the rename cleanly (`git log --follow` not
required; the content is identical so `git` may even detect the rename itself).

### 3.3 Enqueue hooks

| Trigger | Hook |
|---|---|
| Exercise created/edited | `ExerciseRepository.save()` — after the file write, `repoLedger.requeueIfChanged(relPath, bytes)`. Expedites `RepoSyncWorker` **only if `syncConfigRepository.isEnabled()`** (toggle on). |
| Exercise deleted | `ExerciseRepository.delete()` — `repoLedger.markDeleted(relPath, lastHash)`; expedites only if the toggle is on. |
| Routine created/edited | `RoutineRepository.save()` — same as exercise save. |
| Routine deleted | `RoutineRepository.delete()` — `repoLedger.markDeleted(...)`. |
| `rt-fixeddaily` auto-seed on first launch | Its `save()` path already runs → picked up automatically. |
| End of session | `ActiveRoutineViewModel.registerRoutine()` — after the session save, calls `RepoSyncWorker.Scheduler.runExpedited(force = true)` (alongside the session / readiness / scale / ECG workers, all forced). End-of-session flushes the repo queue **whether the toggle is on or off** — see SYNC.md §1.5 / `shouldSyncRun`. |
| App opened | `AppOpenSync` starts `RepoSyncWorker` with `force = false`, so with the toggle off it's a no-op. |
| "Verifica backup" / "Invia" (Options) | `verifyBackupRoundTrip()` POSTs directly; `resyncAll()` walks `exercises/`+`routines/` and forces every worker. Both bypass the toggle. |

The `requeueIfChanged` / `markDeleted` **ledger write always happens** when a server is
configured, regardless of the toggle — so a catalogue edit made while sync is off is not
lost, it just waits for the next forced run. Only the *immediate upload* is toggle-gated.
Never inline/blocking — same discipline as `completionSaved` and the `onCleared()` save.

### 3.4 `RepoSyncWorker` logic (per pending entry)

Identical to `SyncWorker` (SYNC.md §1.3) except:

- `op: upsert` → read the file bytes, sha256-check against the ledger hash, `POST /v1/repo`
  with `op: "upsert"`.
- `op: delete` → **no file to read** (it's gone from disk). `POST /v1/repo` with
  `op: "delete"`, `relPath`, and the `contentHash` of the last-known content (lets the
  server confirm it's tombstoning the version it actually had).
- On 2xx: `markSent` (upsert) or set `DELETED_SENT` (delete). A `DELETED_SENT` entry may be
  pruned from the ledger after, say, 30 days — or kept forever, it's a few bytes.

### 3.5 Request shape — `POST /v1/repo`

```
POST /v1/repo
Content-Type: multipart/form-data
Authorization: Bearer <shared-secret>

  part "envelope" (application/json):
    {
      "relPath":    "exercises/bench-press-ex-a1b2c3d4.md",
      "op":         "upsert",                 // "upsert" | "delete"
      "contentHash":"sha256:9f8e7d6c…",       // upsert: of the bytes below.
                                              // delete: of the last-known content.
      "appVersion": "1.0-phase84",
      "clientSentAt":"2026-09-04T20:11:03Z"
    }
  part "file" (text/markdown):               // OMITTED entirely when op == "delete"
    <raw bytes of the .md file, unmodified>
```

Response (mirrors `/v1/sessions`):

```
200 OK  { "relPath": "...", "status": "stored" }      // upsert, first time / changed
200 OK  { "relPath": "...", "status": "duplicate" }   // upsert, server already had this hash
200 OK  { "relPath": "...", "status": "deleted" }     // delete, moved to deleted/
200 OK  { "relPath": "...", "status": "already_absent" } // delete of a path the server doesn't have
400/422 { "error": "..." }
401
```

All of `stored` / `duplicate` / `deleted` / `already_absent` are **success** to the worker
(retries stay safe).

#### `POST /v1/repo/bulk` (Phase 90) — the drain fast path

`RepoSyncWorker` no longer POSTs one file at a time. It builds a single
`POST /v1/repo/bulk` (`RepoSyncApi.postBulk`): a JSON-array `envelope` of
`{relPath, op, contentHash}` plus `file_0..file_N-1` parts aligned by index to the
`upsert` entries. The server writes all of them and makes **one** debounced git commit for
the whole burst. Response is `{"results":[{relPath,status,error?}]}` in request order —
`stored`/`duplicate`/`deleted`/`already_absent` → `markSent`, `error` → `markFailed`, and
the worker `Result.retry()`s if anything failed. `postBulk` auto-splits into chunks of ≤500
entries / ≤50 MB of file bytes (`RepoSyncApi.chunkForBulk`, the server's hard cap);
whole-request failures (`401`, malformed envelope, `413`, network) fail just that chunk and
trigger a retry. The single-file `postUpsert`/`postDelete` stay as the fallback.

### 3.6 Restore — `GET /v1/manifest` + `GET /v1/file`

Phase 208: restore holds `RepoSyncCoordinator` through apply and catalog reload.
Before history writes it invalidates `_idx/.migrated`, indices, stats and gitgraph;
afterwards it reindexes and reloads exercise/routine repositories, also after partial
or cancelled apply. List signals and forced Home refresh publish the new data.
The manifest fallback accounts for every requested path: failed batches, absent,
missing or duplicate parts and hash mismatches count as failures. Matching files
are also marked restored in the repo ledger, clearing stale pending state.

New `RestoreApi.kt`. Used by a **"Ripristina"** action in Options (and could run
automatically once, on a fresh install where `_sync/repo_state.yml` is absent but the server
is configured):

1. `GET /v1/manifest` → `{ "files": { "<relPath>": "sha256:…", … } }` covering **every**
   record type on the server (sessions, readiness, scale, ecg, exercises, routines).
2. For each `relPath` the phone is missing, or whose local hash differs:
   `GET /v1/file?relPath=<relPath>` → raw bytes → write to disk at that path — but only
   if `RestorePathPolicy.isAllowedRestorePath()` accepts it (known record-type paths
   only; `_sync/`, logs, caches, derived sidecars and traversal paths are rejected and
   counted as failures, so a compromised server can't overwrite phone state). When the
   local file exists with different bytes, those bytes are stashed first at
   `gymdata/_conflicts/<timestamp>/<relPath>` (best-effort) and the file counts as
   *overwritten* in the summary — recoverable by hand, never silently destroyed. There
   is no merge UI; `_conflicts/` is local-only (never enqueued, allowlist-rejected on
   read) and rides the tar backup. Prune it by hand if it grows.
3. After writing, rebuild the ledger entry (`status=SENT, contentHash=<server's>`), so the
   next push doesn't re-send what was just restored.
4. Restart / let the app rebuild `_idx`, `_stats`, `_gitgraph.yaml` lazily.

This is the same manifest-diff a `git fetch` does. It is **pull-only** and never deletes a
local file the server lacks (a local-only draft the phone hasn't pushed yet must survive a
restore) — reconciliation of local-only files is a normal push, not the restore's job.

#### Batch fast paths (Phase 90)

The `GET /v1/file`-per-file loop above is the **fallback**. `RestoreApi` now prefers
whichever batch endpoint the server offers (`docs/backup/README.md` § "Batch endpoints"):

- **`RestoreApi.fetchTarball(since)`** → `GET /v1/repo/tarball?since=<hash>` — one gzip'd
  tar of every live file. `restoreFromServer()` calls it with `since=null` (an explicit
  restore always wants the full set), writes each member via a shared `applyRestoredFiles`
  helper, and persists the response's `X-Manifest-SHA256` in `sync_config`
  (`SyncConfigRepository.lastTarballManifestSha`) for future incremental use. The tar is
  read by **`UstarReader`** — a ~150-line dependency-free ustar extractor (512-byte blocks,
  GNU `L` long-name + PAX `path=` headers, base-256 sizes; directories and unknown
  typeflags skipped).
- **`RestoreApi.fetchFiles(relPaths)`** → `POST /v1/repo/files` — a `multipart/mixed`
  response, one part per requested path (`X-Status: present|absent`,
  `X-Content-SHA256`, raw bytes), parsed with OkHttp's `MultipartReader`. Used as the
  tarball fallback (`restoreViaManifest`, chunked at 500 paths) and by `BackupVerifier`'s
  read-back.

Both degrade cleanly: if the tarball call fails, `restoreFromServer()` falls back to
`GET /v1/manifest` + chunked `fetchFiles`; if that server lacks `/v1/repo/files` too, the
per-file `fetchFile` path still exists.

Phase 209: the tar parser requires complete headers/payloads/padding, valid checksums
and two end blocks, parses PAX lengths as UTF-8 bytes and consumes the gzip trailer
before success. Decoded payload limits are 16 MiB/file and 32 MiB/tar or multipart
batch; tar metadata is capped at 64 KiB/member, entries at 20,000 and trailing zero
padding at 1 MiB. Over-budget tar uses the manifest fallback. The fallback applies
each batch before fetching the next and splits only resource-limit failures; a
single oversized file is counted as failed. It no longer retains the complete
manifest download in memory. Peak heap includes parser/copy overhead; these limits
are not a whole-process heap guarantee. See `RestoreReadLimits`/`RestoreBatchTest`.

### 3.7 Options screen additions

Extend the existing sync section:

- Status line count now also sums the repo ledger's `PENDING` + `DELETED_PENDING`:
  "N in attesa (sessioni, misurazioni, pesate, **schede/esercizi**)".
- **"Ripristina"** button → runs §3.6. Confirmation dialog ("Scarica dal server
  ogni file mancante o diverso. Non cancella nulla in locale."). Show a result summary:
  "Ripristinati 12 esercizi, 3 routine, 0 sessioni". Shown whenever a server is
  **configured**, regardless of the "Sincronizzazione attiva" toggle — it's the post-wipe
  recovery action. The pending list and SEND remain available in either toggle state.
- **SEND** queues only new or changed local data; **VERIFY & REPAIR** compares a fresh server manifest and repairs missing files.

#### Verify & Repair (Options → server)

`BackupVerifier` requests `GET /v1/manifest?fresh=true` and requires the server's
`fresh: true` acknowledgement; older servers fail closed and must be upgraded before the
new client. It validates the manifest shape, hash format, count and response size. Local
exercise, routine, session, readiness, weigh-in, pending ECG and `_absences.yaml` files
are hashed against the manifest. A file with the same hash is left alone. A missing file
is sent to `/v1/repair/<type>`; the server creates it only if no conflicting file or repo
tombstone exists. Existing different bytes are reported as conflicts, never overwritten
by verification. A fresh manifest is fetched after any repairs; missing/conflicting files,
read and HTTP errors, byte totals and duration are shown in `BackupVerifyBox` and counts
are logged in `gymdata/logs/app.log`.

Every exercise, routine or `_absences.yaml` file that matches the fresh manifest is also
recorded in the repo ledger (`RepoLedgerRepository.confirmOnServer`) as the confirmed
baseline. Repair uploads bypass the ledger, so without this the next edit would be sent with
an empty `baseHash` and rejected as a conflict.

A missing repo file with a server tombstone is reported for manual review; neither repair
nor normal send silently revives it. This includes deliberately recreating a path that was
previously deleted on the server.

Options lets the user explicitly select **USE PHONE VERSIONS** for reported conflicts.
The server accepts each selection only if the remote hash still equals the version shown;
if it changed or disappeared, that file is skipped. **RESTORE** selects server versions;
it first saves the previous phone file under `_conflicts/` and skips the overwrite if the
local read, stash or subsequent local-change check fails. The end-of-session summary
only shows the delivery receipt of that session.

`AppOpenSync` runs the same comparison and repair in the background when the app is opened
and sync is on, at most every 30 minutes. It notifies only about differences that are not simply queued for upload, and
does not repeat an unchanged notification. `BackupCheckStatusRepository` keeps the date and
outcome of the last completed check, manual or at app open, for Options.

Sessions from today or yesterday without `completedAt` or `sessionRpe` are left out of the
comparison: uploading a workout in progress would make its final upload a conflict.

ECG files are deleted on the phone after delivery. New receipts retain the hash of the
uncompressed bytes so the server copy can still be checked. Older receipts have only the
compressed transport hash: their server presence is displayed but their content cannot be
verified without a local raw copy. If the server file is absent and the phone no longer
has it, the report marks it unrecoverable rather than asserting success.

**SEND** scans the ledgers in batches and sends only new or locally changed items, with
`lastSentHash` as a conditional baseline. The server rejects a conflicting update or
repository deletion instead of overwriting newer server bytes; existing pending records
whose baseline predates this feature may require explicit conflict resolution. All safe
sync and repair endpoints require the updated server. Legacy endpoints remain available
for older clients, and do not provide this conditional guarantee.

## 4. Server side (summary — full brief for the server repo is separate)

**Implemented** in `MyGymApp_server`. The standalone brief
(`docs/backup-server-brief.md` — copy it out of this repo) is what that repo was built
from; kept here as the design of record. In short:

### 4.1 `data/raw/` becomes a git repo

- `git init` on first startup if `.git` is absent. Identity `MyGymApp Sync <sync@localhost>`.
- After **every** successful write (any endpoint), under a single process-wide lock:
  `git add -A && git commit -m "sync <ISO8601> — sessions:N readiness:N scale:N ecg:N repo:N"`.
- Nothing staged ⇒ skip the commit (idempotent re-push of identical bytes).
- No `gc --aggressive`; plain commits. Text files, slow growth — fine for years.
- Optional `git push` to `BACKUP_GIT_REMOTE` (env var) for an off-box copy; skipped if unset.

### 4.2 New endpoint `POST /v1/repo`

Same skeleton as `POST /v1/sessions` (auth, envelope parse, hash verify, tolerant-parse for
the SQL view, decouple raw write from parse). `op: upsert` writes `data/raw/<relPath>`;
`op: delete` moves the file to `data/raw/deleted/<relPath>.<unix-ts>` (never `rm`).

### 4.3 Soft delete

Deletes are `git mv` into `deleted/`, so:
- git history has the pre-delete content anyway (`git show HEAD~n:<path>`),
- **and** the working tree keeps a copy under `deleted/` for a no-git recovery,
- an accidental "delete exercise" tap on the phone is undoable from either.

### 4.4 Read endpoints

- `GET /v1/manifest` → `{relPath: contentHash}` for every live file (not `deleted/`).
- `GET /v1/file?relPath=…` → raw bytes of one file.
- Same bearer token.

### 4.5 SQLite view (optional, non-blocking)

Add `exercises` and `routines` tables paralleling `sessions` (name, type, bodypart, link,
rep ranges / the routine's exercise list). Tolerant parse; a parse failure still returns
`200` and still gets committed by §4.1. Never the source of truth — the raw files + git are.

---

## 5. Reliability — inherited, plus two new cases

Everything in SYNC.md Part 3 still holds (phone crash mid-send, server down for days, retry
dup, edit-after-SENT, schema drift, partial multipart). Two additions:

- **Delete + immediate re-create of the same slug** (rename typo, then rename back): two
  ledger entries, `delete` then `upsert`, delivered in order; the server's `git mv` to
  `deleted/` then a fresh write. History shows both. No data lost.
- **Restore onto a phone that has local-only drafts**: §3.6 is pull-only and hash-diffed —
  it never deletes, and skips files whose content already matches. A path the server
  holds with *different* bytes **is** overwritten — but since Phase 172 the local bytes
  are stashed first under `gymdata/_conflicts/<timestamp>/` and the summary counts the
  file as overwritten, so a same-path local draft newer than the server copy is
  recoverable by hand. There is still no merge UI. A draft survives the restore untouched
  when the server lacks that path (or matches it) and syncs up on the next push.

---

## 6. Config / `SharedPreferences` backup (Phase 118: profile done, Phase 205: devices done, secrets stay out)

The non-secret user profile (`birthYear`, `heightCm`, `weightKg`, `isMale`) now lives in
`exercises/_settings.md` — a plain repo file synced through this same fifth pipeline
(queued by `UserProfileRepository`, restored pull-only like everything else, `user_profile`
prefs migrated once then deleted). The `_` prefix keeps it out of the server's SQL view
and the phone's exercise list by the pre-existing convention; see `STORAGE.md`. The paired
devices ride the same convention since Phase 205: `exercises/_devices.md` (Polar device ID
+ scale MAC, queued by `KnownDeviceBackupRepository`, already covered by the
`exercises/*.md` restore allowlist) with the `Known*` prefs self-healing from it — "forget"
propagates as a tombstone. Neither ID is a secret, so unlike the bearer they may be
stored on the server.

**Secrets stay out** — the sync bearer token and server URL must not be backed up to the
server they authenticate against. They remain Keystore-encrypted on the device only
(`sync_config_enc`), with a local safety net instead: `scripts/install-debug.sh` also
tars `shared_prefs/` to `backups/prefs/` (best-effort), restored via
`scripts/restore-prefs.sh`. Caveat: after a full uninstall the Keystore keys are gone,
so the restored encrypted blob is unreadable — re-enter URL + token by hand in that
case (then "Ripristina" brings back everything else, pairings included).

---

## 7. Implementation checklist (phone side)

- [x] `RepoLedgerRepository.kt` + `_sync/repo_state.yml` (mirrors `SyncLedgerRepository`;
      keyed by relPath; `requeueIfChanged` / `markDeleted` / `markSent` / `markFailed` /
      `markRestored`; `DELETED_PENDING`/`DELETED_SENT` added to `SyncStatus`)
- [x] `RepoSyncApi.kt` — multipart `POST /v1/repo`, `postUpsert` (file part) / `postDelete`
      (envelope only)
- [x] `RepoSyncWorker.kt` (`@HiltWorker`) + `RepoSyncWorker.Scheduler` (one-off runs)
- [x] `RestoreApi.kt` — `GET /v1/manifest`, `GET /v1/file?relPath=…`
- [x] Hooks: `ExerciseRepository.save/delete`, `RoutineRepository.save/delete` (rename path
      does new-upsert + old-tombstone), `ActiveRoutineViewModel.registerRoutine()` expedited
      trigger, `AppOpenSync`
- [x] `OptionsViewModel` / `OptionsScreen` — "Schede/esercizi" count in the pending list,
      "Ripristina" (confirm dialog + result summary via `restoreFromServer()`),
      `resyncAll()` walks `exercises/` + `routines/`
- [x] "Verifica backup" debug button (§3.7) — real round-trip against actual
      exercises/routines: `GET /v1/manifest` → diff → `POST /v1/repo` (direct, awaited, one
      per changed file) → `GET /v1/manifest`+`GET /v1/file` byte-for-byte. Result is a
      `BackupVerifyReport` shown as a git-diff block (`+`/`-` per category) plus a one-line
      paraphrase of the server's response. No synthetic file, no delete.
- [x] `STORAGE.md` — `_sync/repo_state.yml` documented; root-layout tree updated
- [x] `SYNC.md` — "Fifth record type: repo files" pointer added
- [x] `CLAUDE.md` banner softened (still mandates the tar before any install/test op)
- [x] `RepoLedgerRepositoryTest` — round-trip + state-machine coverage (10 cases)
- [x] `FileManager` given a test-only `constructor(root: File)` seam (this project's unit
      suite has no Robolectric/Context)
- [x] Server side built (`MyGymApp_server`): `POST /v1/repo`, `GET /v1/manifest`,
      `GET /v1/file`, git-commit-per-push, **plus batch endpoints** `POST /v1/repo/bulk`,
      `POST /v1/repo/files`, `GET /v1/repo/tarball` and debounced commits.
- [x] **Phase 90 — batch fast paths (branch `feature/backup-batch-endpoints`):**
  - `RepoSyncApi.postBulk` + `chunkForBulk` (500 / 50 MB cap); `RepoSyncWorker` drains via
    one bulk request, applies per-file `results` to the ledger.
  - `RestoreApi.fetchFiles` (`POST /v1/repo/files`, `multipart/mixed` via `MultipartReader`)
    and `fetchTarball` (`GET /v1/repo/tarball`, gzip + `UstarReader`).
  - `restoreFromServer()` → tarball first, `manifest` + chunked `fetchFiles` fallback,
    per-file `fetchFile` still there. `SyncConfigRepository.lastTarballManifestSha`.
  - `BackupVerifier` push = one `postBulk`, read-back = one `fetchFiles`.
  - Tests: `RepoSyncApiChunkTest` (7), `UstarReaderTest` (9).
- [ ] End-to-end test against the live server: create/edit/delete an exercise and a routine,
      confirm one commit per bulk push on the server, then wipe `exercises/`+`routines/`
      locally and restore via the tarball.
