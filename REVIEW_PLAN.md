# BoardFlow review plan

Review of the app at `master` (`0f248b0`, version 6.7.1), December 2026. This file is the working record:
findings, the fix batches, what was verified and what is left. Statuses are updated as work lands.

## What was reviewed and how

- Repository instructions (`AGENTS.md`, `README.md`, `docs/`), manifest, Gradle config, CI workflow.
- Five code reviews by area (persistence and plays, BoardGameGeek, scan / Gemini / security,
  Google Sheets / CSV / sync, Android platform / Compose / widgets), then every finding that is acted
  on here was re-read in the code before it was changed.
- The review itself was done from code only. The app was run on an emulator afterwards; see
  "Emulator run" at the end.

## Project map (verified against the code)

1. **What it does.** Logs board game plays locally first and posts them to BoardGameGeek, reads score
   sheets from photos with Gemini (there is no ML Kit in the build), browses a BGG collection merged with
   a Google Sheet, keeps stats, challenges, players, sleeves, Quick Setup guides and score sheets, and has
   three Glance widgets. The CSV feature merges a BGG CSV export into the connected Google Sheet.
2. **Components.** One activity (`MainActivity`) -> `ui/app/AppShell` (NavHost, 4 tabs). Two large view
   models (`AppViewModel` plays / scan / roster / backup, `SyncViewModel` collection / Sheets / CSV).
   Room (`CanonicalCollectionStore`, DB v16, explicit migrations, no destructive fallback) is the runtime
   source of truth; `SecurePreferences` (EncryptedSharedPreferences) holds credentials and settings.
   Network: OkHttp for BGG and Gemini, Google API client for Sheets / Drive. Background: WorkManager
   (`BggSyncWorker`, `BggPlayPostWorker`, `ChallengeNotificationWorker`, draft and contribution workers)
   and `SyncForegroundService`. Manual DI in `AppContainer`.
3. **Main journeys.** Pick game -> Log Play form -> save locally -> background post to BGG. Scan scores
   (camera or gallery -> Gemini -> review). Journal (history, edit, delete, outbox). Collection refresh
   (BGG + Sheets + sleeves). Sheets sync and CSV merge. Backup export / import. QR play sharing.
4. **Constraints.** Keep the visual design, small structural fixes, business logic out of composables,
   Room stays the single source of truth, no wider Drive scope, plain ASCII in strings.
5. **What can be checked here.** `:app:compileDebugKotlin`, `:app:testDebugUnitTest` (JVM tests of pure
   code), `:app:lintDebug`, `:app:assembleDebug`. An emulator (used only after the fixes). Not available: BGG / Google / Gemini
   accounts, instrumented tests (the project has none).

## Baseline (before any change)

| Check | Result |
| --- | --- |
| `:app:compileDebugKotlin` | passes |
| `:app:testDebugUnitTest` | passes, 132 tests in 21 classes |
| `:app:lintDebug` | **fails**: 2 `MissingPermission` errors (`BackgroundNotifications.kt:71`, `ChallengeNotificationWorker.kt:221`), about 150 warnings (mostly `UseKtx`) |

## Assumptions

- A1. A failed page of BGG play history must fail the whole fetch. An empty page before BGG's reported
  total is still accepted as the end of the list, as before, so an off-by-one total on BGG's side cannot
  block syncing for good.
- A2. Two plays that both carry a real BGG id are two plays, even when every field is equal.
- A3. A backup that lacks a section leaves that section of the app untouched (this is what `AGENTS.md`
  says import does).
- A4. When encrypted preferences cannot be opened (lost keystore key), starting with empty preferences
  is better than crashing on every start. Plays and the collection are in Room and are not affected.
- A5. Whether a game that is no longer owned on BGG should leave the Owned shelf is a product decision
  (`AGENTS.md` says the sync does not touch ownership). Left as is, see D1.

## Findings

Severity: H data loss / crash / broken core journey, M wrong behaviour, L minor. Confidence: C confirmed
by reading the code path, S suspected. Effort: S / M / L.

Status column: see "Final status" at the end for the meaning of each value.

### Plays and persistence

| ID | Finding and evidence | User impact | Sev | Conf | Files | Fix | Eff | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| P1 | `refreshBggPlayCache` returns `Result` but called `getOrThrow()` on login and fetch; `AppViewModel.fetchBggPlays` launches it with no try/catch | Pull to refresh in the Journal while offline or with a wrong password crashes the app | H | C | `data/BggPlaySync.kt`, `AppViewModel.fetchBggPlays` | Return failures as `Result` | S | compile, code read | Fixed and verified (emulator) |
| P2 | `BggRepository.getPlays` returned the pages fetched so far as success when page 2+ failed; callers replace the cache and `pruneLocalPlaysDeletedOnBgg` deletes local plays missing from it | One 429 on a later page silently drops older plays from the Journal and deletes their local copies (session grouping lost for good) | H | C | `data/BggRepository.kt`, `AppViewModel.kt` | Fail the fetch on any failed page, retry 429 / 5xx with a pause | S | compile, code read | Implemented; runtime verification blocked |
| P3 | A refresh that overlaps a background post replaces the cache without the new play and the prune deletes its local row | A play just posted can vanish until the next refresh and lose its session data | M | C | `AppViewModel.fetchBggPlays`, `pruneLocalPlaysDeletedOnBgg` | Prune only plays that were already posted locally before the fetch started | S | unit test of the prune rule | Fixed and verified |
| P4 | `reconcilePendingLocalPlays` / `mergeHistorySources` match an unposted play to any posted play with the same correlation key, with no one-to-one rule | A second identical play of the same game on one day, logged offline, is hidden, marked posted and never reaches BGG | H | C | `AppViewModel.kt` | Match one-to-one: a posted play can absorb one local play only | M | unit tests | Fixed and verified (see limit L1) |
| P5 | `mergeBggPlayLists` collapses plays with equal signatures even when both have real BGG ids | Identical plays logged on BGG count once in Journal and stats | M | C | `AppViewModel.kt` | Collapse only when at least one side is a local copy | S | unit tests | Fixed and verified |
| P6 | `importData` parses inside `viewModelScope.launch` with no catch; settings are applied before plays are parsed; missing sections come back as empty lists and replace existing data | Picking a wrong file crashes the app; a slightly damaged backup overwrites credentials then crashes; a partial backup wipes plays and the collection | H | C | `AppViewModel.importData`, `data/BackupSerializer.kt`, `SecurePreferences.importAll`, `ui/settings/SettingsScreen.kt` | Parse everything first, apply only on success, skip sections the backup does not have, report failure in the UI | M | unit tests on the parser, compile | Fixed and verified |
| P7 | `LocalDate.parse(play.date)` outside any catch in `postLocalPlay` and `BggPlayPostWorker`; imported plays (QR, backup) accept any date string | One imported play with a bad date crashes Post and blocks the background outbox | M | C | `AppViewModel.kt`, `data/BggPlayPostWorker.kt`, share serializers | Validate dates on import; treat a bad date as a failed post for that play | S | unit tests of decode, compile | Fixed and verified |
| P8 | Backup does not contain session titles, sleeve inventory and four preferences | Restoring a backup loses them | M | C | `AppViewModel.exportData`, `BackupSerializer` | See deferred D4 (prefs added; tables need a format bump) | M | - | Partly fixed (two preferences added); rest deferred, D4 |
| P9 | `exportData` runs ten `runBlocking` Room reads plus the file write on the main thread | Export can freeze the UI on a large library | M | C | `AppViewModel.exportData`, `SettingsScreen` | Run on IO, report through a callback | S | compile | Fixed and verified (emulator) |

### BoardGameGeek

| ID | Finding and evidence | User impact | Sev | Conf | Files | Fix | Eff | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| B1 | `mergeGameItems` falls back to a name match even when both sides have different BGG ids | Owning "Dune" (2019) and having a play of "Dune" (1979) rewrites the owned game into the other one and drops it from the Owned shelf on every refresh | H | C | `SyncViewModel.mergeGameItems` | Name fallback only when one side has no id | S | unit test | Fixed and verified |
| B2 | `logPlay` with a `playId` (edit) never checks the response body for BGG's `{"error":...}`; `rateGame` never checks the error box | An edit BGG rejected is shown as saved and silently reverts at the next refresh | M | C (body shape S) | `data/BggRepository.kt` | Check for an error value before accepting | S | unit test of the check | Fixed and verified for the check; BGG answer shape unconfirmed |
| B3 | OkHttp responses left open in `login`, `searchGames`, `getPlays`, `BggImageCache.downloadImage` | Leaked connections, warnings | L | C | same | `use {}` | S | compile | Implemented; runtime verification blocked |
| B4 | Cookie store is a plain map mutated from several threads; `loadForRequest` returns the live list | Rare spurious failure of a post or edit | L | S | `data/BggRepository.kt` | Synchronise, return a copy | S | compile | Implemented; runtime verification blocked |
| B5 | Debug HTTP log prints `Cookie`, `Set-Cookie` and `Authorization` headers; debug APKs are attached to releases; password regex stops at an escaped quote | A shared logcat or bug report from a debug build contains a live BGG session | M | C | `data/BggApiClient.kt`, `data/BggRepository.kt`, `data/BggLogRedaction.kt` | Redact the three headers, fix the regex | S | unit test of redaction | Fixed and verified (regex); header redaction by code |
| B6 | `fetchCollection` / `fetchWishlistGameItems` do not URL-encode the username and read BGG's HTTP 200 `<errors>` document as an empty collection | Odd usernames query wrongly; an error is cached as "0 games" for 24 h | L | C | `data/BggApiClient.kt` | Encode, throw on `<errors>` | S | compile | Implemented; runtime verification blocked |
| B7 | `fetchThingDetails` discards every finished batch when one fails; no 429 / 5xx retry in `BggApiClient` | One busy answer loses a refresh's enrichment | L | C | `data/BggApiClient.kt` | Deferred D3 | M | - | Deferred, D3 |

### Google Sheets and CSV

| ID | Finding and evidence | User impact | Sev | Conf | Files | Fix | Eff | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S1 | Sync loops shift the row map before `insertRowAfterHeader()`; a failed insert leaves every later write one row off. `allRows[rowIdx]` is read after rows moved | One network error mid-sync writes each following game into its neighbour's row; the protected "language" check reads the wrong row | H | C | `SyncViewModel.syncCsv`, `syncCollectionToSheet` | Shift only after a successful insert; look up existing row contents by game id | S | code read, compile | Implemented; runtime verification blocked |
| S2 | CSV import never checks the file for an `objectid` column; a semicolon file, an `.xlsx`, or a BOM before `objectid` make every id blank, and each line inserts an empty sheet row | The sheet fills with blank rows and the log says "N new" | H | C | `data/CsvParser.kt`, `SyncViewModel.syncCsv` | Strip BOM, detect delimiter, stop before writing when there is no id column, skip rows with no id | S | unit tests | Fixed and verified |
| S3 | `CsvParser` split the file by line before parsing quotes | A comment with a line break in BGG's export becomes a junk row | M | C | `data/CsvParser.kt` | Parse the whole text with one state machine | S | unit tests | Fixed and verified |
| S4 | `connectExistingSpreadsheet` builds the client with the default tab name `GAMES` before it knows the sheet's first tab | Connecting any sheet whose tab is not called GAMES fails, including the sheet the app itself creates ("Collection") on a new phone | H | C (API answer S) | `SyncViewModel.connectExistingSpreadsheet`, `data/GoogleApiClient.kt` | Read the details first and use the first tab; quote tab names in ranges | S | code read, compile | Implemented; runtime verification blocked |
| S5 | A failed BGG or Sheets fetch during refresh is logged as INFO when a cache exists, then "Done"; `lastSyncedAt` is stamped at the start of every action | A refresh that fetched nothing shows a green "Done" and "finished"; the next automatic refresh is skipped for 4 hours | M | C | `SyncViewModel.kt` | Log the fallbacks as errors; stamp `lastSyncedAt` only after a refresh without errors | S | code read, compile | Fixed and verified (emulator) |
| S6 | `SyncConfig.COL_SHARE_URL = 24` / `COL_QR_IMAGE = 25` are used when the sheet has no `drive` / `qr` header; in the default layout those indexes are `sleeves` and `drive` | "Create Drive folders" on a sheet without those headers overwrites columns Y and Z of every row | M | C | `SyncConfig.kt`, `data/GoogleApiClient.kt` | No index fallback: stop with a message when the headers are missing | S | code read, compile | Implemented; runtime verification blocked |
| S7 | `entry()` does read-modify-write on the log from several threads; `suppressLog` is one global flag | Lost log lines; a user action started during the silent startup refresh logs nothing | L | C | `SyncViewModel.kt` | Atomic update now; the global flag is deferred D5 | S | compile | Implemented (atomic log); global flag deferred, D5 |
| S8 | No `UserRecoverableAuthIOException` handling; only 429 is retried; `Thread.sleep` backoff ignores Stop | Revoked consent shows a raw error with no way to re-grant | M | C | `data/GoogleApiClient.kt` | Deferred D2 (needs a device and a Google account to test) | M | - | Deferred, D2 |
| S9 | The snapshot written at the end of a refresh is built from the list read at its start | A status edit saved during a refresh is reverted locally until the next refresh | L | C | `SyncViewModel.kt` | Deferred D6 | M | - | Deferred, D6 |

### Android platform, Compose, widgets

| ID | Finding and evidence | User impact | Sev | Conf | Files | Fix | Eff | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A1 | `MainActivity.onCreate` handles the launch intent on every recreation | After a widget cold start, rotating the phone on a half-filled Log Play form wipes the form and reopens the scanner | H | C | `MainActivity.kt` | Handle the launch intent only when `savedInstanceState == null` | S | code read, compile | Fixed and verified (emulator) |
| A2 | `ChallengeNotificationWorker.computeProgress` returns `Int.MAX_VALUE` for "Play unplayed owned games" | A false "Challenge complete!" notification the day after creating one | H | C | `data/ChallengeNotificationWorker.kt` | Skip this type in the worker | S | code read, compile | Fixed and verified (emulator) |
| A3 | The search-field camera does not clear a held scan result; `ScanScreen` forwards to Log Play as soon as `extractedPlay` is non-null | After "Choose another game" the camera button bounces straight back to the old form | M | C | `ui/app/AppShell.kt` | Clear the held scan before opening the scanner | S | code read, compile | Implemented; runtime verification blocked |
| A4 | `onNewIntent` ignores `ACTION_VIEW`; nothing calls `handleDeepLink` | A play-import link or QR opened while the app is running does nothing | M | C (launch flags S) | `MainActivity.kt`, `AppShell.kt`, `AppViewModel.kt` | Forward the intent to the NavController | S | code read, compile | Fixed and verified (emulator) |
| A5 | Draft workers delete the staged rulebook in `finally`, also when the work is stopped and will be re-run | A draft interrupted by a network drop fails silently on retry | M | C | `GuideDraftWorker.kt`, `ScoreSheetDraftWorker.kt` | Keep the file when the worker is cancelled | S | code read, compile | Implemented; runtime verification blocked |
| A6 | Widgets are only refreshed by their own 5-minute alarms, which are never cancelled; no `onDisabled` | Widgets show old data after logging a play; alarms keep waking the app after the last widget is removed | M | C | `ui/widget/*.kt`, `AppViewModel.kt`, workers | Refresh widgets after play changes; cancel the alarm in `onDisabled` | M | code read, compile | Fixed and verified (emulator) |
| A7 | Collection filters, sort and search are plain `remember`; a scroll-to-top effect runs on first composition | Filters reset on rotation and on tab switch; saved scroll position is thrown away | M | C | `ui/collection/CollectionScreen.kt` | `rememberSaveable`, skip the first run of the effect | S | compile | Fixed and verified (emulator) |
| A8 | Progress notifications share one `PendingIntent` request code | With two drafts running, tapping one opens the other game | L | C | `data/BackgroundNotifications.kt` | Per-notification request code | S | compile | Implemented; runtime verification blocked |
| A9 | Challenge notification intent uses `CLEAR_TASK` | Tapping it destroys a half-filled form | L | C | `data/ChallengeNotificationWorker.kt` | Use the shared open-app intent | S | compile | Fixed and verified (emulator) |
| A10 | 1x1 widget: scan button has no label and is 44dp | Screen reader reads nothing | L | C (TalkBack unverified) | `ui/widget/SessionsWidget.kt` | Label, 48dp | S | compile | Implemented; runtime verification blocked |
| A11 | Lint errors: `notify` without a permission check lint can see | Lint fails, hiding new problems | L | C | `BackgroundNotifications.kt`, `ChallengeNotificationWorker.kt` | Explicit check / catch `SecurityException` | S | `:app:lintDebug` | Fixed and verified (lint passes) |
| A12 | `StatsWidget` shows "0 / N" for streak and unplayed challenges | Wrong progress on the widget | L | C | `ui/widget/StatsWidget.kt` | Leave those types out of the widget | S | compile | Implemented; runtime verification blocked |

### Scan, Gemini, security and privacy

| ID | Finding and evidence | User impact | Sev | Conf | Files | Fix | Eff | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| G1 | `extractScores` keeps no `Job`; leaving the scan does not cancel it | A scan the user walked away from lands later in another game's form and can switch the game | M | C | `AppViewModel.kt` | Track and cancel the scan job; ignore a result from a cancelled scan | S | code read, compile | Fixed and verified (emulator) |
| G2 | `SecurePreferences` creates `EncryptedSharedPreferences` in its constructor with no failure handling; no `dataExtractionRules` | If the keystore key is lost (device transfer, OEM bug) the app and its workers crash on every start | H | C code, S trigger | `data/SecurePreferences.kt`, manifest | Recreate the file on failure; exclude it from backup and transfer | S | compile, lint | Implemented; runtime verification blocked |
| G3 | The image sent to Gemini ignores EXIF orientation | Portrait photos reach the model sideways: worse reads, more retries | M | C code, S effect | `data/GeminiRepository.kt` | Rotate by EXIF after decoding | S | compile | Implemented; runtime verification blocked |
| G4 | QR / deep-link payloads are inflated with no size cap on the main thread | A crafted link can freeze or kill the app | M | C | `PlayShareSerializer.kt`, `SessionShareSerializer.kt` | Cap input and inflated size | S | unit tests | Fixed and verified |
| G5 | Scan photos (`score_*.jpg`, `gallery_score_*.jpg`) are never deleted from the cache | Score sheet photos pile up | L | C | `ui/scan/ScanScreen.kt`, `MainActivity.kt` | Sweep old scan files at start | S | compile | Implemented; runtime verification blocked |
| G6 | Shared guides and sheets keep `sources`, which holds the picked PDF's file name | A personal file name can end up in a public pull request | L | C | `data/contribution/Contributions.kt` | Drop sources from the payload | S | unit test | Fixed and verified |
| G7 | An image that cannot be decoded throws an NPE whose text is shown to the user; a JSON `null` score marks a good answer malformed and triggers retries | Confusing error; avoidable Gemini requests | L | C | `data/GeminiRepository.kt` | Null check with a clear message; tolerant score read | S | compile | Implemented; runtime verification blocked |
| G8 | `logGemini` and the chronicle generator log request and response text in release builds | Player names and quotes in logcat | L | C | `GeminiRepository.kt`, `GeminiChronicleLineGenerator.kt` | Log only in debug builds | S | compile | Implemented; runtime verification blocked |
| G9 | `READ_MEDIA_IMAGES` is declared but pickers use `GetContent` | Possible Play policy question (photo permission) | L | S | manifest | Investigate use; see final status | S | grep, lint | Fixed and verified (permission removed) |

## Batches

Each batch ends with `:app:compileDebugKotlin` and `:app:testDebugUnitTest`.

1. **Play data safety** - P1, P2, P3, P4, P5, P7. Outcome: no refresh, import or identical play can
   lose or hide a play. Steps: Result-returning refresh; page failures fail the fetch; move the merge and
   prune rules into a pure `model/PlayMerge.kt` with tests; guard date parsing. Accepted when the new
   tests cover: twin unposted play stays visible, two BGG twins both stay, prune ignores plays posted
   during the fetch.
2. **Backup** - P6, P9, part of P8. Outcome: a bad file never crashes or half-applies; missing sections
   are left alone; export off the main thread. Depends on nothing. Tests on `BackupSerializer`.
3. **Sheets and CSV** - S1 to S7. Outcome: no blank or shifted rows; connect works for any tab name;
   failed refreshes say so. Tests on `CsvParser`.
4. **BoardGameGeek** - B1 to B6. Tests for the merge rule, the play-save error check and log redaction.
5. **Android platform** - A1 to A12.
6. **Scan, security, privacy** - G1 to G9, P7 import validation.
7. **Final verification** - compile, unit tests, lint, `assembleDebug`, diff review, `AGENTS.md` update.

## Deferred (not blocking)

- D1. Games un-owned on bgg.com stay on the Owned shelf. Changing it contradicts the documented rule
  that the status sync does not touch ownership (sheet-only games); needs a product decision.
- D2. S8: re-consent flow for revoked Google access and 5xx retries. Needs a device and Google account.
- D3. B7: partial results and 429 / 5xx retry for thing-detail batches.
- D4. P8: session titles and sleeve inventory in the backup (format version bump, restore path).
- D5. S7: per-run "silent" log flag instead of the global `suppressLog`.
- D6. S9: carry over edits made during a refresh into the final snapshot.
- D7. Editing a play while its background post is in flight can lose the edit (suspected, 1-3 s window).
- D8. Session QR import drops the session title; importing the same QR twice duplicates plays.
- D9. Rulebook drafts hold a PDF up to 14 MB as base64 in memory per parallel model (suspected OOM risk
  on small heaps); Gemini API key travels in the URL query (no leak found).
- D10. `AppViewModel` (3,900 lines) and `SyncViewModel` splits, as `AGENTS.md` already lists.

## Progress log

- Baseline recorded (see table above).
- Batch 1 (play data safety): `model/PlayMerge.kt` holds the merge, match and prune rules as pure
  functions; `AppViewModel` uses them; `BggRepository.getPlays` fails on any failed page;
  `refreshBggPlayCache` returns failures. `PlayMergeTest` (9 tests).
- Batch 2 (backup): `BackupSerializer.import` reads everything before applying anything and returns
  null for missing sections; `AppViewModel.importData` reports the outcome; export runs on IO.
  `BackupImportTest` (7 tests).
- Batch 3 (Sheets and CSV): `CsvParser.parseText`; id-column check and blank-id skip in `syncCsv`;
  insert-then-shift in both sync loops; connect uses the first tab; quoted tab names; errors for failed
  fetches; `lastSyncedAt` only after a clean refresh. `CsvParserTest` (8 tests).
- Batch 4 (BoardGameGeek): `collectionMergeTarget`, `bggPlaySaveError`, header redaction, cookie jar
  locking, closed responses, encoded usernames, `<errors>` check. `CollectionMergeTest` (5),
  `BggResponsesTest` (3).
- Batch 5 (Android): launch intent handled once; deep link on new intent; scan camera clears the held
  scan; challenge worker skips the unplayed type; draft workers keep the PDF when stopped; widgets
  refresh on play changes and cancel their alarm; collection filters saved; notification fixes.
- Batch 6 (scan, security, privacy): scan job cancellation; recoverable encrypted preferences and
  `data_extraction_rules.xml`; EXIF rotation; bounded share decoding and validation; old scan photos
  swept at start; sources dropped from contributions; Gemini logs in debug builds only; unused
  `READ_MEDIA_IMAGES` removed. `ShareCompressionTest` (4), one more `ContributionPayloadTest`.
- Version bumped to 6.7.2 (672). `AGENTS.md` and `play-store/PLAY_RELEASE.md` updated.

## Final verification (after all batches)

| Check | Result |
| --- | --- |
| `:app:compileDebugKotlin` | passes |
| `:app:testDebugUnitTest` | passes, 169 tests in 27 classes (132 before; 37 new) |
| `:app:lintDebug` | **passes**, 0 errors (2 before), 139 warnings |
| `:app:assembleDebug` | passes, `app/build/outputs/apk/debug/board-flow-debug.apk` |
| `node --test relay/test/relay.test.mjs` | passes, 3 tests (relay not changed) |
| Emulator run | done on 2026-12-13, Android 16 (API 36), fake data and no live services; see "Emulator run" |
| Release (R8) build | builds with the debug key, installs over the debug app with its data, main screens open without a crash |

## Final status

Meaning of the status column:

- **Fixed and verified**: the changed rule is covered by a unit test that fails on the old behaviour, or
  by a check that was run (lint).
- **Implemented; runtime verification blocked**: the change compiles, was re-read against its callers
  and passes lint, but its effect was not exercised: most need BGG, Google or Gemini with a real account.
- **Fixed and verified (emulator)**: the behaviour was checked in the running app.
- **Deferred**: not done, with the reason in "Deferred".

Known limits of what was fixed:

- L1 (P4). The one-to-one rule relies on the first play's local row holding its BGG id, which is the
  case for plays posted from this device. If the first play exists only on BGG (logged on the website,
  or after a reinstall) and an identical play is then logged offline, it is still taken for the posted
  copy. Telling those apart needs a stored link between a local play and its BGG id (`AGENTS.md`
  already lists "stronger explicit sync identity" as a refactor target).
- S1. A timeout on a row insert that Google did apply still leaves the row map one off for the rest of
  that run; re-reading the sheet after a failed insert would close it.
- S5. The silent startup refresh now leaves `lastSyncedAt` alone when a step failed; it still logs nothing.
- A5. When a draft's rulebook file is gone on a re-run, the worker still fails without a notification.
- B2. `bggPlaySaveError` treats a JSON `error` value as a refusal. The success shape is from the
  existing parser; the refusal shape could not be confirmed against BGG here.

## Emulator run (2026-12-13)

The first version of this document said no `adb` or emulator was available. That was wrong: both are in
the Android SDK (`sdk.dir` in `local.properties`), only not on `PATH`. The checks were then run on a
throwaway emulator with invented plays and accounts, offline or behind a proxy that never answers.

Defects the run found, now fixed and retested:

- **G1 was only half fixed.** The top bar arrow cancelled a scan, the system Back gesture did not, so the
  answer could still land in the next form. Back now goes through `leaveScan()`. Cancelling also aborts
  the request; before, the photo upload ran on for up to 60 seconds.
- **A6 did not work while a widget was live.** `updateAll` only redraws a running Glance session with the
  data it loaded earlier, so a saved play did not show. The content now reloads on a data version.
- **P1 no longer crashed, but failed silently** when the Journal already had plays. It now says so.
- A stale incremental build showed "v6.7.1" in Settings: Kotlin had inlined the old version. Not a source
  defect; run `:app:compileDebugKotlin --rerun` (or a clean build) after a version bump.

Passed: P1, P4 (two identical plays on one day both stay, also after a restart), P6 (CSV and damaged
backup refused, good one restored), P9, S5, A1, A2, A4, A6 (update and alarm cancelled on removal), A7,
A9, G1.

Still to check by hand, because they need a real account, key or paper sheet:

1. Posting, editing and deleting plays on BGG, including the queued second play going out (P4).
2. Sheets: connect a sheet whose tab is not named GAMES; import a semicolon CSV and one without
   `objectid`; create Drive folders (S2, S4, S6).
3. Gemini: a portrait photo reads as well as a landscape one (G3); "Choose another game", then the
   camera button (A3); two rulebook drafts at once, and one interrupted by a lost connection (A5, A8).
4. TalkBack on the 1x1 widget (A10).
