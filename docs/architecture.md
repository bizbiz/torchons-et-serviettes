# Architecture — overview of Torchons & Serviettes

French version: [`architecture.fr.md`](architecture.fr.md).

Torchons & Serviettes is a collaborative household-chores app for a household of two or more
members, with gamification and fair-share. This document is the map: the layers, the API
surface, the recurrence and urgency rules, the client/server deployment order and the device
model. Each section points to the detail.

## Architecture

- **Backend** FastAPI (Python): REST API, offline sync and JWT authentication.
- **Android** native Kotlin: Jetpack Compose, Room and Retrofit.
- **Database** PostgreSQL 16: UUIDs everywhere, soft deletes and a `change_log` for sync.
- **Contexts**: a task carries several of them. They replaced categories and rooms, which
  were dropped from the database. Visibility rules, two flags and suggestions:
  [`contexts.md`](contexts.md).
- **Solo task** (a single assignee): visible to that person only, whoever created it. Every
  route or `/sync` operation that reads or writes a task, or a row pointing to one, goes
  through `visible_tasks` / `visible_to` (`backend/app/utils/scoping.py`);
  `tests/test_solo_task_privacy.py` sweeps every GET route.
- **Completion notifications**: through REST (`send_completion_event`) and through `/sync`
  (`send_sync_completions`, one per member and per call). The app validates through `/sync`.
- **Notification channels**: each push names its Android channel (`channel_id`, ids in
  `services/push_channels.py`, recreated by the app at startup in
  `notifications/NotificationChannels.kt`): 9 channels in 3 groups (reminders, household
  activity, requests). An id that changes changes on both sides. Each type has its `notif_*`
  switch in `user_settings`, set from the « Notifications » screen.
- **"To do today"** (delegations): a member hands a task to other members who see it. Written
  through `/sync` (table `task_delegations`: `INSERT` `{"task_id", "recipient_ids"}`, `DELETE`
  to cancel, author only), read by `GET /delegations`; any completion dated on or after its
  day settles it. Grouped notification after 5 quiet minutes and reminders at 12/16/20 h
  Paris time, state kept in the database (`services/delegation_push.py`). Core feature
  (since 2026-11-18): no household switch, always on. Only the personal reminders switch
  remains. Spec: [`plans/a-faire-aujourdhui.md`](plans/a-faire-aujourdhui.md).
- **Cache and offline**: the app is offline-first; the rules for the Room cache, refresh and
  derived state are in [`cache-conventions.md`](cache-conventions.md).
- **Modules and progressive discovery**: a two-level registry (core and modules), described
  in [`module-registry.md`](module-registry.md).

## API

Base: `/api`.

| Group | Routes |
|-------|--------|
| Auth | `GET /auth/me`, `/auth/users` — tokens issued by `/onboarding`, `/pairing`, `/recovery` |
| Tasks | `GET/POST/PUT/DELETE /tasks` |
| Contexts | `GET /catalog/contexts` (categories and rooms: legacy shim) |
| Completions | `POST /tasks/{id}/complete`, `GET /completions` |
| Sync | `POST /sync` (`tasks`, `task_completions`, `user_settings`, `task_delegations`) |
| To do today | `GET /delegations` (writes through `/sync`) |
| Gamification | `GET /leaderboard`, `/streaks`, `/stats/*` |
| Fair-share | `GET /fair-share/status`, `/fair-share/history`, `GET/PUT /fair-share/config` |
| Notifications | `POST/DELETE /notifications/register` |
| Devices | `GET /devices`, `POST /devices/register`, `/devices/{id}/revoke` |

## Recurrence

A task's recurrence is a JSONB object. Five types are live:

- `{"type":"interval","every_n_days":3}`
- `{"type":"monthly_variable","days_per_month":{"1":30,...}}` — 12 months, 1 to 365 days.
- `{"type":"uncertain"}` — inferred cadence, no due date shown.
- `{"type":"calendar","months":[5],"day":15,"grace_days":0}` — anchored on the calendar, not
  on the last completion: no drift. See [`contexts.md`](contexts.md) § Calendar recurrence.
- `{"type":"anniversary","every_n_months":12}` — anchored on the first living completion
  (`first_completed_at`), same section. The list of types is `LIVING_RULE_TYPES` on the
  backend and `RecurrenceTypes.LIVING` in Kotlin, guarded by a test.

On normalization, `weekdays` and `custom` become `interval`, and `monthly` becomes `calendar`
(12 months). Old rows were converted by migration `d4ec241658ca`. `/sync` refuses any type
outside `LIVING_RULE_TYPES` (an `op_error` conflict).

## Urgency

A deterministic model based on `due_date` (there is no half-life any more). `due_date` is the
last completion plus the interval, or `created_at` if the task was never done. The state is:

- **Red**: `today > due_date`.
- **Orange**: `due_date - window <= today <= due_date`, with `window = floor(interval * 0.10)`
  (7 d gives 0, 30 d gives 3, 60 d gives 6), capped at 7 d for `calendar` and `anniversary`
  (backend and `TaskUrgencyCalculator.kt`).
- **Green**: everything else.

`tolerance` (STRICT / NORMAL / SOUPLE) changes neither the state nor "overdue". It only acts
as a priority tier for the home screen's "most urgent" picker: Strict tier, then Normal, then
Souple (cascade), then a fallback on flat Orange tasks. Sorting inside a tier is by
lateness / interval ratio, descending.

**Freeze during an absence.** A task freezes when at least one of its contexts requires being
on site and none says it keeps going without us, and only when the household has the freeze
on (`home_freeze_enabled`); a task with no context never freezes. The rule lives in
`backend/app/services/task_flags.py` and has an app-side copy, `util/AbsenceFreeze.kt` (the
"During an absence" sheet). Both are tested against the same table,
`shared/test-vectors/absence_freeze.json` (every combination of 0 to 2 contexts): changing the
rule means changing the table, and both suites fail until both sides follow.

**Which days freeze (decided 2026-12-12).** The freeze moves `today` back by the number of
`confirmed_absent` days in `presence_days` since the task's last validation
(`absent_days_since_last_completion`, `services/presence.py`). **A day with no row counts as
present**: before that date it counted as absent, and a household where nobody recorded presence
any more saw its on-site tasks pushed back without end (a 14-day sheets task done 10 days ago,
shown "in 13 days"). Every absence computation follows the same rule (task list, inferred rhythm
of an uncertain task, retard history). Three sources write presence:

- **Validating a task that freezes** writes the local day (Europe/Paris) of `completed_at` as
  present, source `completion` (`record_presence_from_completion`), through the completion API
  (solo or collective) and the `/sync` op (offline, possibly backdated). A `confirmed_absent` row
  of the same day becomes present: doing on site a task that requires being there proves
  presence. A row already present keeps its source. A future day is not written.
- **The home Wi-Fi** at opening (`POST /presence/checkin`): present for today.
- **The question "were you away?"**: at app opening, household freeze on and the Absences module
  on, `POST /presence/open-check` (Wi-Fi or not) creates the `RESOLVE_PRESENCE` prompt for the
  **last 30 days** (yesterday included) with no row after the last known day
  (`services/presence_question.py`): "We have not seen you at home from the 3rd to the 11th: were
  you away?". "Away" writes `confirmed_absent` (the freeze applies after the fact), "at home"
  writes present, "day by day" opens the calendar. Refusing settles nothing: the question comes
  back at the next opening. The Wi-Fi check-in creates the same prompt.

App side, at every opening: if the household freeze is on and the Wi-Fi name cannot be read
(location permission missing), a window explains why (absence detection); its switch, turned
off, cuts the freeze of the WHOLE household (`PUT /foyers/{id}`, admins only), left on it starts
the permission request, and a refusal brings the window back at the next opening. Validating a
task that freezes on a Wi-Fi that is not one of the member's home networks offers to add it
(`HomeNetworkSuggestions`); "no" is remembered on the phone, by network name.

**Points of a completion: bonus/penalty (app-side copy since 2026-12-14).** The server computes
the multiplier (`backend/app/services/bonus_malus.py`, `compute_multiplier`): a fixed bonus when
late past the tolerance's threshold, a ramped penalty when early, a 1-point floor, 0 for a task
with a single assignee. The app keeps a copy, `util/BonusMalus.kt`, so that the 💰 line and the
points ⓘ sheet stay right offline: `CompletionChecks.preview` asks the server and, without an
answer, computes from Room (pending completions included) and the cached household config
(`BonusConfigCache`, defaults until it has been read once). Both sides are tested against
`shared/test-vectors/bonus_malus.json`, like the freeze. For `monthly_variable`, the delay
(due date and cycle interval) is the one of the month of the LAST completion, on both sides
(decided 2026-12-14; `monthly_variable_days`, no jump at the month change; month absent: integer
mean). The server reads that month in UTC, the app's screens in the phone's zone: a completion
between local and UTC midnight on the last day of a month can differ.

## Sync ordering

A client that emits a **new type** of `/sync` operation requires the matching server handler
to be deployed **before** the APK that emits it. Otherwise the server rejects the operation
and the client stays stuck in its retry queue. An addition therefore ships server first; a
removal ships the APK first.

**Version gate**: the server can pull an APK version out of circulation
(`MIN_APP_VERSION_CODE`, a 426 response on data routes, a terminal screen in the app). It is
inactive while the threshold is 0. Raising a threshold blocks every phone below it at once,
and APKs are sideloaded: the activation order is not negotiable.
Detail: [`version-gate.md`](version-gate.md).

**What runs where**: the `version` field of `/api/health` is a hand-copied string; it has
lied in both directions. What identifies the served code is `code_fingerprint`, a sha256 of
the executed `.py` files, computed at boot (`backend/app/utils/code_fingerprint.py`) and
recomputable from a git ref with `scripts/fingerprint_of_ref.py`.
`bash scripts/deployed_versions.sh` compares the two for each environment.

**Deploying**: production is deployed with `gh workflow run deploy.yml -f confirm=deploy` (code
of `main`, proposed, never run on its own); a test environment may receive the working tree, so
uncommitted code runs. Verifying what runs, measured pitfalls and reading a trace from the
minified APK: [`self-hosting.md`](self-hosting.md).

**`/sync` contract** (since v0.48.0):
- an op already processed is recognised by its `client_op_id` (`processed_ops`) and gets the
  same answer; `dropped: true` says the server acknowledged it without writing anything (a
  dropped duplicate completion), and the app then removes its local row;
- a task edit is stale (`stale_update`) only against a change by ANOTHER writer made after it
  was queued, never against ops of the same device (`backend/app/api/sync_stale.py`);
- only fields that actually change are written and journaled, with their previous value; a
  save with no change creates no `change_log` row (`services/task_update_diff.py`);
- the pull cuts at 500 rows and answers `has_more`; its cursor is the last row scanned;
- `server_version` is numbered `MAX + 1` and retried on collision inside a savepoint
  (`utils/changelog.py`): versions follow commit order;
- replayable "set my value" writes (votes, presence, modules…) take a transaction-scoped
  advisory lock (`utils/row_lock.py`), per task for votes.

## Devices

The JWT has no `exp`, and that is deliberate: a household app does not ask for a code every
week. What makes it revocable is the `devices` table: every authenticated call checks that the
token's device is not revoked.

Two rules not to break:

- **`device_id` lives in a DataStore excluded from Android Auto Backup**
  (`res/xml/data_extraction_rules.xml` and `full_backup_content.xml`, both together, `minSdk`
  being 26). Putting it back in `torchons_prefs` would make two phones restored from the same
  backup share one identity, and the failure is silent.
- **Adopting a fresh identity only applies to an UNKNOWN `device_id`, never a revoked one**,
  otherwise a cut-off phone would hand itself access again.

Decisions, measurements and pitfalls: [`appareils.md`](appareils.md).

## Error codes

Every response with status >= 400 carries the header `X-Error-Id: E-7K3QX` (`E-` plus 5
characters of `23456789ABCDEFGHJKMNPQRSTVWXYZ`, random). A JSON object body also gets
`"error_id"` with the same value; existing keys (`detail`, `code`) are unchanged. This covers
`HTTPException`, `LocalizedHTTPException`, 422, the 426 of the version gate and unhandled
exceptions, which answer `{"detail": "internal_error", "error_id": ...}` (no trace, no message).
Implementation: `ErrorIdMiddleware` in `backend/app/utils/error_ids.py`, outermost.

Each error writes one log line `request_error error_id=E-7K3QX status=404 method=POST
path=/api/... user_id=<uuid or -> detail=...` (WARNING for 4xx, ERROR with traceback for 5xx).
No body, token or header is logged; validation errors keep location and type only.

To find a code from a user's screenshot: `journalctl CONTAINER_NAME=ts_api_prod | grep E-7K3QX`
on the prod server, `docker logs ts_api_beta 2>&1 | grep E-7K3QX` (via `ssh fanless`) for the
beta. Prod logs go to journald, so they survive a deploy and are kept 16 days at most;
`docker logs` only shows the current container, which every deploy recreates.
