# finance

A self-hosted personal finance tracker. Syncs transactions on demand from SimpleFIN, categorizes them with merchant-match rules, and tracks monthly budgets — built from scratch, owned end to end.

**Stack:** Spring Boot 4.1 (Java 25) · Spring Data JPA / Hibernate · Liquibase · PostgreSQL · React + Vite + TypeScript · Docker · `pg_dump` → NAS.

> **Persistence & migrations:** Spring Data JPA (Hibernate as the provider) for the data layer; **Liquibase** owns the schema. Keep Hibernate in validate-only mode (`spring.jpa.hibernate.ddl-auto=validate`) so Liquibase is the single source of truth and Hibernate never silently alters tables — entities and changelog stay in lockstep, and a mismatch fails fast at startup. Changelogs live in `api/src/main/resources/db/changelog/`.

---

## Scope

Deliberately narrow for phase 1. The discipline is: build the spine that handles *your* real RBC + Amex data correctly, ship it, use it, then add the nice-to-haves.

### Phase 1 (this build)
- SimpleFIN ingestion: pull accounts, balances, and **posted** transactions directly (no Firefly, no aggregator middleware)
- CSV import as a fallback source: per-format parsers (Simple, Amex CA, RBC, PC Financial) feeding the *same* pipeline (dedup, rules, review) — backup for sync outages and for backfilling history older than SimpleFIN's ~90-day window
- Google sign-in (OAuth2/OIDC) with an email allowlist, so the app can be exposed publicly via Cloudflare
- Accounts dashboard: balance pulled straight from the bank and displayed — no reconciliation
- Transactions list with filters
- Categories + category groups (Home, Kid, Car, …)
- Monthly budgets: enter income, allocate across expense categories, see planned vs spent
- Rules engine (simple): merchant **contains** match → recategorize, with an auto-approve toggle
- Review queue for everything not auto-approved
- Soft dedup with a restore UI
- Splits (manual amounts)
- Per-transaction "exclude from budget" flag
- Webhook notifications (Discord)
- Automated Postgres backup to NAS

### Phase 2 (built)
- **Transfer / CC-payment matching** and **refund matching** — see the Matching section.
- **Awaiting-refund flag** — exclude a known-future-refund purchase from the current budget.

### Explicitly deferred (phase 2+)
- Complex rules (AND/OR, amount/account conditions, multiple actions)
- Pending transactions (ignored entirely — posted only)
- Net worth chart (not wanted)
- **MCP server (bring-your-own-AI):** a read-only MCP server in front of the Postgres — tools to query transactions, budget status, and balances — so Claude (or any MCP client) can answer "what did I spend on dining this month" against real data. This is the one feature where building your own beats every commercial option in Canada: Era productizes exactly this but is locked to US aggregators, while you own the data layer and SimpleFIN covers your banks. Small addition once the core data model and the shared query predicates exist — it reuses them directly.

---

## Pre-flight (do before any code)

**SimpleFIN coverage: ✅ confirmed.** RBC, Amex CA, PC Financial, and Wealthsimple — all four institutions in use — are supported. The sync premise holds; no CSV fallback needed. Sign up at https://beta-bridge.simplefin.org/ (~$15/yr).

**Capture real payloads (now the actual first step).** Once connected, save a few raw SimpleFIN `/accounts` JSON responses to `fixtures/`. You'll build dedup, date handling, and tests against your actual data shapes — including the date/timezone formats, which stop being a guessing game once you have samples. Note any per-institution quirks: PC Financial and Wealthsimple may shape descriptors or transaction ids differently than the big banks, and that's exactly what the dedup key and merchant-match rules need to be robust against.

---

## Data Model

Signed amounts throughout: **negative = outflow, positive = inflow** — matches SimpleFIN natively (debits arrive negative), so no sign juggling on import.

```
Account
  id, simplefin_id (unique), name
  import_ref (unique)  # stable key CSV imports match on; `name` is free to rename
  type (checking | savings | credit_card | loan | cash)
  currency
  balance              # pulled from bank, stored as-is for display
  balance_date         # as-of timestamp from SimpleFIN
  website              # optional; used to fetch a favicon for display
  logo_url             # resolved icon URL (favicon), for easy identification
  merged_into_id       # nullable self-FK — source card folded into a canonical account (hidden; txns reassigned)
  hidden, archived
  last_synced_at

CategoryGroup
  id, name, sort_order, icon, color

Category
  id, group_id, name, icon
  is_income (bool)     # income vs expense
  alert_threshold      # optional; monthly spend over this fires a yellow Discord alert
  track_pace (bool)    # in the home page's spending pace chart; off by default, ignored on income
  sort_order, archived

Merchant                 # canonical merchant, distinct from the raw bank descriptor
  id, name (unique)
  icon                 # optional emoji, shown when there's no website logo
  website              # optional; used to fetch a favicon
  logo_url             # resolved icon URL (favicon), for easy identification

Transaction
  id, account_id
  source               # 'simplefin' | 'csv'
  simplefin_id         # nullable; the SimpleFIN transaction id (null for CSV rows)
  dedup_key            # simplefin: id + ':' + posted_ts  |  csv/no-id: content hash (account+date+amount+merchant)
  posted_at            # timestamp ('posted' from SimpleFIN, or parsed date column from CSV)
  amount               # signed; negative = outflow
  merchant             # raw descriptor (SimpleFIN payee/description, or CSV merchant column)
  merchant_id          # nullable FK — canonical Merchant once resolved (by a rule or manually)
  description          # optional cleaned/normalized form
  category_id          # nullable — everything lands uncategorized
  needs_review (bool)  # in the review queue
  excluded_from_budget (bool)
  awaiting_refund (bool)  # known-future refund — excluded from the current budget
  is_split (bool)      # this is a split PARENT
  split_parent_id      # nullable FK — set on split CHILDREN
  is_dedup (bool)      # quarantined duplicate
  matched_with_id      # nullable self-FK — paired transfer/refund leg
  match_type           # 'transfer' | 'refund' | null
  notes, currency
  import_run_id

MatchSuggestion          # medium-confidence pair awaiting Confirm/Reject
  id, leg_a_id, leg_b_id, type ('transfer'|'refund'), dismissed (bool), created_at

Rule
  id, name
  merchant_match       # substring, matched case-insensitive against merchant
  category_id          # target category for the recategorize action
  merchant_id          # nullable — also associate the txn to this canonical Merchant
  auto_approve (bool)
  priority             # explicit override; ties broken by longest match (see Rules)
  enabled (bool)
  last_matched_at, match_count

Budget
  id, month (YYYY-MM), category_id, planned_amount
  UNIQUE(month, category_id)

Tag                      # free-form label, orthogonal to categories
  id, name (unique, case-insensitive match)
TransactionTag           # join table: transaction_id + tag_id

SavedFilter              # named, shared transactions filter (household)
  id, name (unique)
  from_date, to_date
  account_ids, merchant_ids, category_ids   # comma-separated id lists (no FKs, survive deletes)
  tags                 # comma-separated tag names
  review               # nullable bool

ImportRun
  id, source           # 'simplefin' | 'csv'
  started_at, finished_at, status
  file_name            # for CSV runs
  new_count, dedup_count, error_count, account_count

MerchantLookup           # remembered merchant discovery answer per statement text
  id, descriptor_key (unique), outcome (IDENTIFIED | NOT_FOUND)
  merchant_id          # nullable FK (ON DELETE CASCADE) — set when identified
  reason, looked_up_at

AmazonOrder              # from the browser extension (see "Amazon order details")
  id, order_number (unique), marketplace, ordered_on, total, currency, imported_at
AmazonOrderItem
  id, order_id, position, title, quantity, unit_price   # pre-tax, as the invoice lists it
AmazonCharge             # one card charge Amazon lists for an order
  id, order_id, charged_on, amount (positive), card_label, card_last4
  transaction_id       # nullable FK (ON DELETE SET NULL) — the bank row it became
  manual (bool)        # hand-linked or hand-unlinked; the matcher leaves it alone
```

---

## The flag semantics (get these exactly right from commit 1)

Every subtle bug in this app comes from one of these flags being mishandled in one of the two places it matters: **the transaction list** and **the budget sum**. The table is the spec — implement it as a shared query predicate, not ad-hoc `if`s scattered around.

| Flag | Shows in transaction list? | Counts in budget? | Notes |
|---|---|---|---|
| normal | ✅ | ✅ | |
| `is_split = true` (parent) | ❌ | ❌ | Replaced by its children. Visible only inside the split-detail UI. |
| `split_parent_id != null` (child) | ✅ | ✅ | Behaves like a normal transaction; has its own category. |
| `excluded_from_budget = true` | ✅ | ❌ | Still appears in lists **and** category summaries — just not in budget math. Set on both legs of a matched transfer. |
| `awaiting_refund = true` | ✅ | ❌ | Manual flag for a purchase you expect to be refunded later — drops out of the current budget immediately. |
| `is_dedup = true` | ❌ | ❌ | Hidden from normal lists; visible in the Duplicates review UI; restorable. |
| `needs_review = true` | ✅ | ✅ if categorized | Appears in review queue too. Uncategorized → counts toward no category line. |

Two predicates fall out of this, used everywhere:

```sql
-- Default transaction list
WHERE is_split = false AND is_dedup = false

-- Budget "actual spent" for a category in a month
WHERE category_id = :cat
  AND posted_at >= :monthStart AND posted_at < :monthEnd
  AND is_split = false
  AND is_dedup = false
  AND excluded_from_budget = false
  AND awaiting_refund = false
```

Splits never double-count because the parent (`is_split=true`) is excluded and only the children carry categories. That's the whole trick.

---

## SimpleFIN Ingestion

SimpleFIN is a thin JSON API — claim a setup token once, exchange it for a long-lived access URL, then `GET <access_url>/accounts` returns accounts (with balances) and their transactions. No need for any intermediary; the Spring Boot app calls it directly.

**Implemented** in `simplefin/`: `SimpleFinClient` (claim + `fetchAccounts`, over the shared Apache-HttpClient `RestTemplate`), `SimpleFinSyncService` (`setup`/`sync`, the pipeline below), and `SimpleFinController` (`POST /api/simplefin/setup`, `GET /api/simplefin/status`, `POST /api/simplefin/sync`). The access URL is stored only in `simplefin_connection` — never returned by any endpoint or logged. **There is deliberately no scheduled sync:** the banks have to be re-authenticated at the bridge by hand before a sync can work, so an unattended daily run only failed. "Sync now" starts from the **furthest-behind account's watermark** (`accounts.synced_through`) rather than a fixed lookback — see "Per-account sync health" below (the `simplefin_id` dedup makes the overlap free); `POST /api/simplefin/sync?from=&to=` forces a custom range (used for the initial backfill and the Imports-UI range picker). `GET /api/simplefin/status` also returns `bridgeUrl` — the access URL's **origin only** (credentials and path stripped, derived in `SimpleFinStatus.of`) — which the Imports page's "Open bridge" button links to in a new tab for re-auth. **Deliberately a link, not an embed.** An iframe version was built and reverted: the bridge frames fine (no `X-Frame-Options`, no `frame-ancestors`), but its sign-in is a passkey, and WebAuthn is scoped to the top-level origin — the ceremony cannot complete in a cross-origin frame at all, so no cookie or header tweak rescues it. `fetchAccounts` sends `start-date` (and optional `end-date`) since the bridge omits transactions without a start date. Bridge-side per-connection problems (the payload's `errors` array, e.g. "Auth required") are logged, counted on the `ImportRun`, and returned by the sync call together with the accounts whose data is more than 48 hours old, each with how far it reaches (`SimpleFinSyncDto`), which the Imports page shows as a warning — a dead bank connection must never fail silently. The texts are not stored; the import history keeps only the `PARTIAL` status and the issue count.

### Sync flow (on demand)
1. `GET /accounts?start-date=<epoch>` with the stored access URL.
2. For each account → upsert; update `balance`, `balance_date`, `last_synced_at`.
3. For each transaction in the payload:
   - **Skip if pending.** Posted-only. (SimpleFIN flags pending; drop those.)
   - **Skip if below the import floor** (`common/ImportCutoff`, `finance.import.min-posted-date`) — applies to the "Sync now" window only, so the boundary day can't leak pre-cutoff history. Imports with an operator-chosen range (CSV upload, explicit `from`/`to` range, manual entry) bypass the floor: the operator chose the range, and silently dropping their rows reads as a bug rather than a guard.
   - Build `dedup_key = simplefin_id + ':' + posted_ts`.
   - **Dedup decision** (see below).
   - If new → insert, `category_id = null`, `needs_review = true`.
4. Run the rules engine over the newly inserted transactions.
   - Rows no rule matched go to merchant discovery after the sync commits (see "Merchant discovery").
5. Fire notification events (needs-review count, large transactions, budget thresholds, import summary).
6. Write the `ImportRun` row.

SimpleFIN Bridge rate-limits to ~24 requests/day, so manual syncs are comfortably within budget; don't poll hot.

### Per-account sync health
A fixed sync window silently loses data, and did: an Amex connection sat dead at
the bridge for a week, and by the time it was re-authenticated the rows it had
been holding were already older than the 7-day lookback — so they were never
requested again and the gap was permanent. Two causes, both fixed:

- **`SUCCESS` meant "the run finished", not "the data arrived".** A run that
  couldn't reach every account is now `PARTIAL` (`ImportStatus`), so a dead bank
  connection can't hide behind a green row in the import history.
- **The window is a watermark now, not a lookback.** Each account carries
  `synced_through` — the bridge's `balance-date`, i.e. when it last genuinely
  reached *that* bank. A dead connection keeps answering with a stale one, so the
  watermark pins, and the next sync starts from the furthest-behind account and
  reaches back over the whole outage. A reconnect self-heals, with no manual
  range import. `last_synced_at` ("we asked") stays separate from
  `synced_through` ("the data is good") precisely because the first remains true
  while a connection is dead.
- **"Stale" is judged against now, not against the window.** After every sync
  (whether "Sync now" or a range import) an account is listed as stale when its
  `synced_through` is null or more than 48 hours old (`SimpleFinStatusDigest.STALE_AFTER`,
  shared with the health check). Judging against the window start missed a bank
  that silently stopped delivering: "Sync now" starts at the furthest-behind
  watermark, so that account always sat inside the window until it was 40+ days
  behind. Each entry says how far the data reaches ("Amex Cobalt (data through
  Dec 12)", or "(never synced)"; dates in America/Vancouver), and any stale
  account makes the run `PARTIAL`.

`SyncWindow` owns the clamping and is pure, so it is tested without a bridge or a
database: it starts `MIN_OVERLAP` (2 days) *behind* the watermark, and never later
than `MIN_OVERLAP` before now. The step back from the watermark matters: the
watermark is when the bridge reached the bank, but Amex lands rows on the bridge a
day or two after the posted date they carry, so a window starting exactly at a
stale watermark permanently skipped every row dated on the last good sync's day
(Oct 2026: all of Oct 14 and Oct 22). At most

`MAX_LOOKBACK` (40 days, so one permanently dead account — a closed card the
bridge still lists — can't turn every sync into a full-history pull; kept under
the bridge's recommended 45 days, which it warns on even when met exactly), and a
7-day cold start when no account has a watermark yet. A merged-away account's
feed also advances its canonical's watermark: after a bridge reconnect rotates an
id, the new account is merged into the old one and carries all its transactions,
while the canonical keeps the dead id — without this it read as stale forever and
pinned the window at the ceiling (Amex Platinum, Jul–Sep 2026). Past the ceiling, backfill
with an explicit range import, or archive the account to drop it out of the
watermark entirely. The Accounts page shows each account's lag, flagged once it
exceeds three days.

### Dedup (soft, restorable)
The job isn't "are these similar" — it's "did this exact record come back on the next overlapping sync." Two tiers:

- **Has `simplefin_id`:** key is `id + posted_ts`. If it already exists → it's a literal re-import from the overlapping window → **skip silently**. (Don't quarantine these; every sync re-sends the transactions in the overlapping window — pure noise.)
- **Unknown `simplefin_id` but content hash collides with a live row:** a re-import under a **rotated id** — a bridge reconnect regenerates every account and transaction id. → **quarantine** (`is_dedup = true`, restorable), saved *with* the new id so the next sync skips it at tier 1. Each old transaction quarantines exactly once. Hashes are snapshotted before the run, so same-day identical legitimate charges within one payload all survive.
- **No `simplefin_id` (rare) / CSV:** fall back to a content hash of `merchant + amount + account + date`. If that collides with a recent transaction → **quarantine**: insert with `is_dedup = true` so it's hidden but restorable. This is the case your soft-dedup instinct is actually for — the genuinely ambiguous one.
- **Statement hash (both paths):** a second key over the RAW statement text (`ContentHashing.ofStatement` — lowercase, alphanumerics only) computed from the bridge `description` on SimpleFIN rows and from the CSV description on CSV rows. It bridges the gap the merchant hash cannot: SimpleFIN's payee is a derived pretty name ("Starbucks") while a CSV carries the raw descriptor ("STARBUCKS 8007827282 800-782-7282"). Either key colliding with a live row → quarantine. This is what lets one account ingest from **CSV and SimpleFIN simultaneously** without duplication (e.g. filling a stalled bridge feed from a bank export).
- **Cross-source date probing:** banks skew dates across sources — a CSV export carries the *transaction* date while the bridge reports the (1–2 days later) *posted* date — so statement hashes from OTHER sources are probed at ±2 days, while same-source comparison stays exact-day (keeping same-day identical legit charges safe within a source).
- **Hashes are keyed on the account ID, not the name.** Names get renamed and accounts get merged; a name-keyed hash silently stops matching afterwards (this produced real duplicates twice). A merge re-keys the moved rows under the canonical account, and `TransactionHashMaintenance` rebuilds any stale hashes at boot (idempotent, no-op when consistent).

**Deletion tombstones.** Deleting a transaction records its `dedup_key` in `deleted_transaction_keys`; both ingest paths silently skip tombstoned keys. Without this, deleting a SimpleFIN row still inside the sync lookback window would just resurrect on the next sync. Deleting a split parent deletes its children; a matched leg is detached first (transfer partner reverted, dependent refunds returned to review).

**Account-id rotation** is handled the same way at the account level: the bridge-reported name (`simplefin_name`, refreshed every sync) is stable across reconnects while the id is not. An unknown account id whose bridge name matches exactly one existing account whose old id vanished from the payload → the existing account **adopts the new id** (display name, type, logo, merges, transactions all preserved). Ambiguous matches fall back to creating a new account — resolve by manual merge.

Why this split matters with your data: you have **two ABC Fitness $31.49 charges on the same day, same card**, plus Netflix/Nord subscriptions that re-bill at identical amounts monthly. A naive `merchant+amount+account` key (no date, no id) would eat the second ABC Fitness charge and flag every subscription's second month as a dup. The `id + timestamp` key distinguishes "same record returning" from "real second identical charge." The quarantine-don't-trash model then makes the rare fallback misfire harmless.

A **Duplicates UI** lists `is_dedup = true` rows with a Restore action that clears the flag and runs them through the rules engine like a normal transaction.

---

## CSV Import (fallback source)

Same destination, same pipeline. A CSV row becomes a `Transaction` exactly like a SimpleFIN one — it flows through dedup → rules → review identically. CSV is a second *source*, not a second system. This is the whole reason it stays cheap.

### Why keep it
- **Sync outage insurance.** SimpleFIN down, token lapsed, an institution temporarily failing — you can still get data in.
- **History backfill.** SimpleFIN only serves ~90 days. To seed older history, export CSV from the bank and import it once.
- **Odd cases.** A one-off account you don't want to connect, or a manual correction batch.

### Flow
1. User uploads a file and picks its **format** (`POST /api/imports/csv?format=SIMPLE|AMEX|RBC|PC_FINANCIAL`). One hardcoded parser per institution — no user-defined field mappings (dropped from scope; the four parsers cover the banks in use).
2. The format's parser normalizes each row to a `ParsedTransaction` (account name, merchant, signed amount where negative = outflow, posted date).
3. Each parsed row → `source = 'csv'`, `simplefin_id = null`, account found-or-created by name (`import_ref`).
4. **Dedup** (see cross-source note below), then insert new rows `category_id = null`, `needs_review = true`.
5. Run the rules engine over the new rows. Fire events. Write the `ImportRun` (`source = 'csv'`, `file_name`).

### Undoing a run
An import can be wrong wholesale — the wrong file, or the right file over a date
range that shouldn't have been pulled in (lifting the import floor for CSV made
this easy to do by accident: one PC Financial export dragged in a year of
history). `ImportRunService.delete` therefore removes **every** row an
`ImportRun` produced — quarantined duplicates and split children included —
detaching matches first, then the run row itself. The Imports page hangs both a
"show transactions" and a delete off each history row, so the run can be
inspected before it's dropped.

Unlike deleting a single transaction, this deliberately **does not tombstone**
the dedup keys. A single-row delete means "I never want this row"; dropping a
whole run means the import itself was a mistake, and a later deliberate
re-import has to be able to bring those transactions back.

Parsing uses **Apache Commons CSV** — not hand-rolled — since bank CSVs are full of commas-in-descriptions and inconsistent quoting. A new institution = a new parser class + a `CsvFormat` enum value.

### Simplified CSV (bootstrap — built first)
Before the full `ImportSource`-mapped flow exists, there's a minimal importer to exercise the **rules engine** end to end. Fixed header `account,name,value`:
- `account` → find-or-create an `Account` by name,
- `name` → the transaction's raw `merchant`,
- `value` → the signed `amount` (`+12.34` inflow, `-12.34` outflow).

No date column, so `posted_at` defaults to import time. Each parsed row flows through the **same** ingest → rules → review path, then writes an `ImportRun`. This is the seam used to unit-test the rules logic against realistic merchant strings.

### The one real wrinkle: cross-source dedup
A transaction can arrive **both** ways — SimpleFIN syncs it, and later you import a CSV that overlaps the same dates. CSV rows have no `simplefin_id`, so they can't match on the SimpleFIN key. Both paths must therefore **also** compute the content-hash key (`account + date + amount + normalized-merchant`), and dedup checks against *both* keys regardless of source:

- A CSV row whose content hash matches an existing SimpleFIN transaction → **quarantine** (`is_dedup = true`), restorable. Don't silently merge — the merchant strings often differ slightly between the SimpleFIN feed and the bank's CSV export, so treat it as "probably the same, let me confirm" rather than guessing.
- This is exactly the ambiguous case the soft-dedup model exists for. Lean on it.

Practically: store both `dedup_key` (source-native) and a always-computed `content_hash` column, and check incoming rows against existing `content_hash` values within a small date window. The earlier ABC-Fitness caution applies double here — same-day identical legitimate charges must survive, so the hash window is "flag for review," never "auto-drop."

---

## Rules Engine (phase 1)

Intentionally tiny. One condition type, one action, one toggle.

- **Condition:** `merchant` contains `merchant_match` (case-insensitive substring). Use *contains*, not exact — raw descriptors arrive like `AMZN MKTP CA*1A2B3` and `TIM HORTONS #4521` with per-charge tails, so exact matching would need a rule per variation.
- **Action:** set `category_id`, and optionally associate the transaction to a canonical `Merchant` (`merchant_id`).
- **Toggle:** `auto_approve`.

### Evaluation
For a given transaction, walk enabled rules by `priority` ascending, then **longest `merchant_match` first**, then id; **first match wins** (no chaining in phase 1). Specificity as the default tie-break is load-bearing: without it a broad rule silently hijacks a precise one — a `payment` rule stole `Bill Payment IC Premium Fina` from the `ic premium fina` rule written for it, purely because it had been created earlier. Keep all rules at the same `priority` (0) and let specificity govern; reserve `priority` for the rare case where the longer match is genuinely wrong.

**Matching stays case-insensitive by design.** The same merchant arrives with different casing per source — SimpleFIN's payee is title-cased (`Amazon`, `Costco`, `Payment`) while CSV exports are upper-cased (`AMAZON.CA*…`, `COSTCO GAS`, `PAYMENT RECEIVED`) — so a case-sensitive rule could only ever cover one source. Measured on real data: 12 high-traffic merchants (Amazon, Costco, Telus, …) appear in both casings, and flipping to case-sensitive would break 48 of 232 rules and drop 134 of 440 transactions out of categorization.
- Match + `auto_approve = true` → set category (+ merchant if set), `needs_review = false`.
- Match + `auto_approve = false` → set category/merchant (as a suggestion), leave `needs_review = true`.
- No match → stays uncategorized, `needs_review = true`.

### Retroactive apply (required)
Everything lands uncategorized and rules only fire on new transactions, so a rule written next week does nothing for the backlog. **`POST /api/rules/{id}/apply`** runs that one rule against all `category_id IS NULL` (and optionally all `needs_review`) transactions. Without this, the engine always feels one step behind and you re-categorize the backlog by hand — the exact toil you're killing. A few lines; high payoff.

> Phase 2 is where AND/OR conditions, amount/account triggers, and multiple actions go. The schema (`merchant_match` as a single string) will need to generalize to a conditions array then — fine, that's a migration, not a rewrite.

---

## Merchants

A transaction stores the **raw** descriptor the bank sent (`merchant` column, mapped as `merchantName` in code) — `AMZN MKTP CA*1A2B3`, `TIM HORTONS #4521`, etc. That string is what rules match against and it never changes.

Separately, a **`Merchant`** is the canonical, deduplicated payee you actually care about ("Amazon", "Tim Hortons"). A transaction optionally links to one via `merchant_id`. Linking happens three ways:

- **By a rule.** A rule's action can set `merchant_id` alongside `category_id`. When writing a rule you can pick an existing merchant or type a new name — the latter creates the `Merchant` on the fly (handled at rule-save time), so the engine itself only ever sets an existing `merchant_id`.
- **Manually**, from the transaction UI (phase 2+).
- **By merchant discovery**, when no rule matched (below).

**Unlinking matters as much as linking.** Once a rule attaches a merchant, the
lists show the canonical name, and the raw descriptor — the thing that reveals
*why* an over-broad rule fired — recedes into a tooltip. So the link has to be
removable: `PATCH /api/transactions/:id {"clearMerchant": true}` sets
`merchant_id` back to null and the row shows its statement text again. It takes
its own flag rather than a null `merchantId`, which already means "leave the
merchant alone" under PATCH semantics. In the UI it's the **Statement** option
in the edit modal's merchant picker, and the first entry (labelled with the raw
descriptor) in the list's inline merchant select.

**Logos for easy identification.** A `Merchant` (and an `Account`) can carry a `website`; the app resolves a favicon from it and stores `logo_url` so lists can show a recognizable icon. Phase 1 resolves the icon URL from a favicon service (`https://www.google.com/s2/favicons?domain=<host>`); downloading and caching the bytes is a later enhancement.

### Merchant discovery

When no rule matches an imported transaction, `discovery/` asks Claude, with web search, which merchant it is. If the answer is beyond doubt, the merchant is created (or an existing one reused) and linked. Off unless `ANTHROPIC_API_KEY` is set.

- **Trigger.** Every import: SimpleFIN ("Sync now", date range) and CSV. Manual entry is left out. `MerchantDiscoveryTrigger` takes the new rows `RuleEngine.categorize` returned no rule for (so not duplicates, not off-budget accounts), drops those paired as transfers once the whole import is done, and publishes an event. It is handled **after commit** on one background thread, so a lookup can't delay or fail an import.
- **Data sent.** The raw statement text, plus the source's payee name when it differs. Never the amount, date or account. Person-to-person and bank-internal text (e-transfers, transfers, bill and card payments, payroll, deposits, interest, fees, cash, cheques) is recognized locally by `MerchantlessDescriptors` and never sent, since it can contain people's names.
- **The call.** `POST /v1/messages` over the `slowResponseRestTemplate` bean (5-minute response timeout). The answer arrives as the input of a strict `report_merchant` tool, because the API refuses structured output together with web search citations.
- **Gate** (`MerchantGate`, pure). The model saying "found" is not enough: the website's host must be the host, a parent or a subdomain of a page the searches of that same lookup returned. A wrong link is worse than none. A page on a social or directory platform (Facebook, Yelp, Google and so on) is refused too, since it is not the merchant's own site; a bare platform front page is still accepted.
- **Linking.** An existing merchant is reused by name (ignoring case), then by website host when exactly one merchant has it; otherwise one is created. The update only touches rows whose merchant is still empty, so an edit the user made meanwhile wins. Category and `needs_review` stay as they were, and no rule is created.
- **Memory** (`merchant_lookups`). One row per normalized descriptor (lowercase, single-spaced, digit runs of 3+ removed): `IDENTIFIED` with its merchant, or `NOT_FOUND` with the reason. Either way that text is never looked up again. A failed call (HTTP error, timeout, refusal, broken search, or a `found` answer with no search behind it) is not stored, so the text is tried again when it next appears on a new transaction.
- **Corrections.** Clearing or changing a transaction's merchant updates the remembered answer for its text, so the same wrong merchant isn't linked again on the next charge.
- **Cost controls.** Identical descriptors in one import are looked up once, with at most 3 searches each. An import spends at most `FINANCE_DISCOVERY_MAX_LOOKUPS` API lookups (default 100); remembered answers are applied first and don't count, and the log says how many descriptors were left out. Any 4xx, an overloaded API or a failed connection ends the run after one warning, since every other lookup would fail the same way.

Descriptors left out by the cap or by a stopped run are not queued: they are looked up when the same text arrives on a later import.

---

## Setup CRUD (architecture rule)

The setup pages (Accounts, Merchants, Categories, Category Groups, Rules) must **not** expose Spring Data repositories over HTTP. Every entity has its own repository annotated `@RepositoryRestResource(exported = false)` (and `spring.data.rest.detection-strategy=annotated`, so nothing is auto-exposed), and a thin `@RestController` per entity exposing exactly the endpoints needed — list (`GET`), create (`POST`), update (`PATCH`). Controllers speak DTOs, never raw entities. This keeps the HTTP surface deliberate and reviewable.

**Entity ↔ DTO mapping is MapStruct** (compile-time, no reflection), one `@Mapper` per entity sharing `common/MapStructConfig` (`componentModel = spring`, unmapped targets ignored). The pattern:
- `toDto(entity)` flattens relations to ids + display names (e.g. `category.id`/`category.name` → `categoryId`/`categoryName`).
- `toEntity(dto)` builds a new entity **via the Lombok builder**, so `@Builder.Default` values apply; it ignores `id`, server-managed fields, and relations.
- `update(@MappingTarget entity, dto)` with `nullValuePropertyMappingStrategy = IGNORE` gives PATCH semantics for free (null fields left untouched).
- Controllers still own what mappers can't: resolving relations (group/category/merchant lookups) and derived fields (favicon `logoUrl`).

MapStruct coexists with Lombok via the `lombok-mapstruct-binding` annotation-processor path (ordered Lombok → binding → MapStruct), required because JDK 23+ only runs processors declared on `annotationProcessorPaths`.

---

## Splits

UI takes a parent transaction and lets you enter N rows of `(amount, category)`. No auto-calculation — you type the amounts (a running "remaining" helper is nice but optional).

On save:
- Set parent `is_split = true`.
- Create one child Transaction per row: same `account_id`, same `merchant`, same `posted_at`, `split_parent_id = parent.id`, its own `amount` and `category_id`.
- Parent vanishes from lists and budget (per the flag table); children behave normally.

Optionally validate that child amounts sum to the parent amount, but don't enforce — you might legitimately want to split a refund differently. A soft warning beats a hard block.

---

## Matching (refunds & transfers)

Two transactions are *paired* into one logical event. Both kinds are detected by `match/MatchingService` after the rules engine on every ingest (CSV + SimpleFIN), plus a manual **scan** for the backlog. High-confidence pairs are applied automatically; weaker ones become a `MatchSuggestion` for the Matches page. A pair is stored as `matched_with_id` + `match_type` on both legs; **unmatch** unlinks them and returns both to review.

Ingest matching is **bidirectional**: a new inflow searches back for its purchase, and a new outflow lets already-ingested unmatched inflows claim it — so payload order (refund arriving before its purchase) never loses a match. Same-account refund evidence outranks a weak cross-account transfer coincidence; only a *high-confidence* transfer preempts the refund check. All candidate ordering is deterministic (chronological with id tiebreaks), so re-running a scan is idempotent.

### Transfers (incl. credit-card payments)
- **Detect:** opposite signs, equal `|amount|`, two *different* accounts, posted within ±5 days, and neither already matched.
- **Auto** when there's a payment signal — the inflow leg's account is a credit card, or a descriptor contains `payment`/`transfer`/`e-transfer`/etc. Otherwise → suggestion.
- **Category by where the +cash lands:** inflow account is `CREDIT_CARD` → **Credit Card Payment**, else **Transfer**.
- **Effect:** both legs `excluded_from_budget = true`, `needs_review = false` (internal money movement, never spend).

### Refunds (partials allowed, one-to-many)
- **One-to-many:** a purchase can be refunded by several separate refunds (a multi-item order refunded item-by-item). Each refund points at the purchase (`matched_with_id`); the purchase stays *open* (`matched_with` null) and a new refund matches only against its **remaining** un-refunded amount (`-purchase − Σ matched refunds`).
- **Detect:** an inflow on the **same account** + **same merchant** as an earlier purchase, `refund ≤ remaining`, within ≤90 days.
- **Target choice** when several purchases fit: exact-remainder match first, then exact-original-amount, then nearest preceding date (id tiebreak). Open suggestions **soft-reserve** their amount against the purchase, so multiple refunds spread across plausible purchases instead of all piling onto the largest one.
- **One open suggestion per refund:** a better target *replaces* the refund's existing suggestion (purchases can still carry several — one per refund). A dismissed pair is never re-suggested, and its candidate is skipped so the runner-up can surface.
- **Auto** on exact amount + same canonical merchant; partial/looser → suggestion.
- **Guarded apply:** confirming re-validates against the purchase's *hard* remainder (409 if stale), manual refund matches are validated the same way (400), and every apply prunes sibling suggestions that no longer fit the new remainder — a purchase can never be over-refunded.
- **Effect:** the refund inherits the purchase's `category_id` so the `+` nets the `−` in that category — *unless* the purchase is `awaiting_refund`, in which case **both legs are excluded** (a known refund that should never have counted), and the flag resolves.

### Institutions
A grouping layer above accounts — the bank/provider (`institutions`: name, website/logo, `off_budget`). Accounts link via `accounts.institution_id`; the Accounts page groups rows by institution. Toggling an institution's off-budget flag **cascades to all its accounts** (each with the account-level apply-backwards semantics below); the account-level flag remains the source of truth for ingest, so per-account overrides stay possible.

### Off-budget accounts
An account can be flagged **off-budget** (`accounts.off_budget`, toggled on the Accounts page) for money that should never touch the household budget (personal throwaway accounts). Its transactions land `excluded_from_budget = true`, `needs_review = false`, and **uncategorized** — rules are skipped, and the UI shows the category cell blank rather than "Uncategorized". Any of it can be overridden per transaction. **Enabling applies backwards**: existing rows leave the budget, are marked reviewed, and lose their category (matched transfer legs keep their pairing and category). Disabling is not retroactive — new transactions simply flow through rules/review again.

### Adjustable posting dates
`posted_at` is operator-adjustable (edit-modal date picker, or a rule action): it drives display order and the **budget month**. The source-reported date is pinned in `source_posted_at` at ingest and never edited — dedup hashes key on it, so moving a transaction between months can never cause a re-import to duplicate it. A rule can set **shift to next month** (`rules.shift_to_next_month`): matched transactions move to the 1st of the following month (month-end charges that belong to the next budget, e.g. daycare). The shift applies once per transaction — a row whose `posted_at` already differs from `source_posted_at` is never shifted again.

### Awaiting-refund flag
Manual, set on the Categories/transaction UI ahead of the refund: a purchase you *know* will be refunded weeks/months out. It sets `awaiting_refund = true`, which the budget predicate excludes — so it drops out of the current month immediately, without waiting. When the matching refund finally lands, the refund step (above) excludes both legs and clears the flag.

### Tiers & control
- **Auto** (high confidence) — applied silently, shown with a `⇄ Transfer` / `↩ Refund` chip in the list.
- **Suggested** (medium) — the **Matches** page (Confirm applies it, Reject dismisses so it isn't proposed again).
- **Manual** — pair two transactions explicitly; **Unmatch** undoes any match.
Dedup/split rows are skipped; a manually-set or already-matched row is never auto-touched.

---

## Tags

Free-form labels on transactions, deliberately **orthogonal to categories**: mark a few rows (a trip, something to reimburse, anything worth finding later) without disturbing categorization or the budget. Tags are created implicitly by typing a new name in the transaction editor and matched case-insensitively, so `Trip` and `trip` stay one tag. `GET /api/tags` lists existing names for the editor's suggestions and the transactions-page filter; the filter is **any-of** (distinct-joined, so a row carrying several selected tags still appears once) and combines with every other filter. Saved filters carry their tag selection.

---

## Amazon order details

Amazon charges a card **per shipment, not per order** — one order becomes several bank rows, one bank row can cover parts of several orders, and the amount rarely equals any single item. SimpleFIN also strips the descriptor to a bare `Amazon`, so nothing on the bank side says what was bought. A **browser extension** fills that in.

- **Extension** (`src/main/resources/amazon-extension/`, Chrome MV3, installed unpacked). Downloaded from the Amazon page as a zip that `amazon/ExtensionPackager` builds on request, writing the app's own origin into the manifest's content-script match — so it only ever talks to this instance. `bridge.js` (on the app page) marks `<html data-ft-amazon-extension>` and relays a sync request; `background.js` always opens its own background Amazon tab and closes it afterwards (it never reuses one, since a user's open tab may be a page Chrome won't let the extension script); `scraper.js` runs *inside* that tab, so every request uses the user's own Amazon session. It first reads **Your Payments → Transactions** (`/cpe/yourpayments/transactions`, paged by a form POST carrying the widget state) back to the start date: every card charge with its date, card, amount and order number(s), pending ones included, refunds skipped. Then it walks the order history newest-first and reads each order's printable invoice (`/gp/css/summary/print.html`) for the order date, total and items (current invoices mark them with `data-component` attributes; older ones list `N of:` lines and their own charges, still read as a fallback). Cancelled orders — no total, no charge — are skipped. A sync also skips **settled** orders, which the app page sends along: already imported, charged in full (charges add up to the total) and every charge linked; their invoices aren't re-read and the import leaves them untouched. Parsing prefers those markers and text lines over CSS classes — Amazon's markup churns, the wording doesn't. The extension stores nothing and sends nothing anywhere; the app page posts the result to its own API.
- **Data.** `amazon_orders` (unique `order_number`) → `amazon_order_items` and `amazon_charges` (`charged_on`, `amount`, card last 4, `transaction_id` FK `ON DELETE SET NULL`, `manual`). Re-importing an order upserts it, keeps existing charges by key (so links survive) and drops charges Amazon no longer lists.
- **Matching** (`amazon/AmazonChargeMatcher`, pure): a charge links to an outflow of exactly its amount whose raw or canonical merchant reads as Amazon (`amazon`/`amzn`), posted 3 days before to 7 days after the charge date. Split children are never candidates (the parent is the charged row). Ties: an unclaimed row beats a claimed one, then the account carrying the card's last 4, then nearest date, then on/after the charge, then lowest id. A row already linked to a charge with the **same key** (date, amount, card) stays eligible — that's one card charge covering several orders, listed on each invoice; two identical same-day charges for two orders still land on two rows.
- **Manual control.** Linking by hand or unlinking sets `manual`, and the matcher never touches a manual charge again.
- **Use.** The transaction list shows the first item titles under the merchant (`TransactionDto.amazonSummary`; a split child shows its parent's). The edit modal lists the linked orders, their items and every charge of each order, and **Split by selected items** pre-fills the split editor with one line per chosen item, scaled from pre-tax invoice prices to the charge total (the last line absorbs rounding).

## Calculator

A desktop-only (not mounted below the `sm` breakpoint) scratch calculator in the app bar: any number of floating, draggable windows, each minimizable into a bottom-right tray that shows its current result. Windows float above modals, so one stays usable while splitting. `lib/calc.ts` is a small parser (never `eval`): `+ − × ÷`, parentheses, and handheld-style percent — `a ± b%` adds or takes off b percent *of a* (`200 − 15%` = 170, `+ 13%` for tax), elsewhere `b%` is `b/100`.

---

## Budgets

Monthly. Page mirrors the Monarch layout you sent: an Income section (planned vs actual) and expense **groups** containing categories, each row showing planned / actual / remaining.

- **Planned** comes from the `Budget` rows for that `month`.
- **Actual (expense)** = `-SUM(amount)` over the budget predicate above (negate so spend reads positive).
- **Actual (income)** = `SUM(amount)` over `is_income` categories, same predicate.
- **Remaining** = planned − actual.
- **Left to budget** = planned income − sum(planned expense).

Uncategorized transactions contribute to no category line by definition; surface a count somewhere so they don't silently distort your sense of the month.

**Past months are locked.** Every budget mutation (set planned, clear, copy previous/template, carry shortfall, add a one-time line) on a month before the current one is rejected with 400 "Past months are read-only". The budget page offers an explicit unlock (lock icon, behind a confirmation warning): it sends `unlocked=true` on those mutations, applies only to the month being viewed, and resets to locked whenever the month changes or the page reloads.

**Carrying a shortfall forward.** A button on the budget page pulls the *previous* month's planned shortfall (planned income − planned expenses, when negative) into this month as a planned expense on a **Budget Adjustment** category under *Financial* (created on demand). It keys on the plan, not actuals, so the figure is stable the moment that month is budgeted and doesn't drift as transactions land. The amount is **set, not added** — pressing twice is a no-op, and if the previous month later turns to a surplus the line is removed, so it always reflects the previous month as it currently stands.

**Budget template.** Any month (past ones included) can be saved as **the** budget template — a single template, one planned amount per category, held in `budget_template_entries` with the month it came from. Saving replaces the previous template. One-time categories and the Budget Adjustment line are left out, since both belong to their own month. The copy button on an editable month asks **Previous month** or **Template**; either one *replaces* the month's whole plan, unhides any category that gets an amount, and copying the template skips archived categories.

**One-time categories.** A category may carry `one_time_month` (YYYY-MM): it appears in that month's budget and nowhere else — not in other months, not in the Categories page — but stays selectable on transactions so the actual payment can be filed against it. For genuine one-offs (a single payment to a friend) that deserve their own budget line without permanently enlarging the category list. Created from the budget page.

**Hidden categories.** A category can be `hidden` (set only on the Categories page) to declutter the budget page — distinct from `archived`. Hidden categories are excluded from the budget summary (lines and totals) unless a **Show hidden** toggle is on (`?includeHidden=true`). Giving a category a planned amount **auto-unhides** it; setting the amount back to 0 does *not* re-hide it (hiding stays a manual Categories-page action).

---

## Accounts

Pull `balance` + `balance_date` from SimpleFIN and display them. That's the whole feature. No opening balance, no running-balance computation, no reconciliation — you explicitly traded all of that away by trusting the bank's number, which is the single biggest complexity cut in this design.

Group the dashboard like the screenshot: Cash, Credit Cards, Loans. Respect `hidden`.

### Spending pace

The home page opens with the current month's **expected versus actual** spending, so overspending shows up mid-month instead of after it. It covers only the categories flagged `track_pace` (the chart icon on the Categories page, off by default), because a fixed bill such as rent would make the line jump. `SpendingPaceService` loads the data and `SpendingPaceCalculator` holds the arithmetic:

- **Planned** = this month's budget rows of the tracked, non-archived expense categories. Hidden ones count; a one-time category counts in its own month only.
- **Expected by day d** = planned × d / days in the month.
- **Actual** = running net spend per posted day, using `COUNTS_IN_BUDGET`, so refunds lower it and the total equals the budget page's actual for the same categories (with *Show hidden* on).
- **Left per day** = (planned − actual) / days left including today, rounded down, never below 0.

Posted days and month boundaries are UTC, as in the budget. Only "today" comes from America/Vancouver, so the chart doesn't move to tomorrow in the evening. Anything posted after today in the month counts on today's point, which keeps the total equal to the budget page.

The caption shows how current the chart is, one date per account, because one date for all would hide a lagging card. It lists each on-budget, non-archived account with budget-countable spending in a tracked category this month up to today, with the date of its newest listed transaction of any kind, oldest date first. Rows posted after today are ignored there, so a future-dated entry can't make an account look current. The caption also shows the month's uncategorized outflows, which no category line includes.

---

## Notifications (Discord)

**Discord only — deliberately not configurable.** The earlier configurable-endpoint design (multiple endpoints, event subscriptions, raw/discord formats, a `WebhookEndpoint` entity) was dropped as over-built for a personal app. One Discord channel webhook URL, supplied via config (`finance.discord.webhook-url` ← env `DISCORD_WEBHOOK_URL`, never committed); blank disables notifications.

**What fires:**
- **Import summary** — after every import (`IngestService`): file, total imported, per-account breakdown, reviewed-vs-needs-review split.
- **Over budget (red embed)** — when categorized spend crosses a category's monthly budget, with the category, the month's spend, and the overflow amount.
- **Threshold reached (yellow embed)** — when monthly spend crosses a category's configured `alert_threshold`.

**SimpleFIN connection problems do not go to Discord.** They are shown on the Imports page, where they can be acted on: after a sync (see "SimpleFIN Ingestion") and from the "Health check" button (`POST /api/simplefin/health-check`), a live probe reporting the bridge's issues, any account whose balance feed is >48h stale, and the last sync's outcome. A healthy report is not proof: the bridge can report a connection as healthy while its auth is already dead, and the failure only surfaces when an import actually uses the connection.

Budget/threshold alerts are driven by `budget/BudgetAlertService.checkAfterSpend`, called from the ingest loop and from inline categorization; it alerts **only on the crossing** (compares spend before vs after the change) so it never re-alerts a category that was already over. All sent fire-and-forget over the shared Apache-HttpClient `RestTemplate` (wrapped in `CompletableFuture.runAsync`) so a slow/broken webhook never blocks ingestion.

---

## Authentication (Google sign-in)

The app is exposed publicly through a **Cloudflare tunnel**, so it needs its own auth. Spring Security `oauth2Login` with **Google** (OIDC), session-cookie based — no passwords stored, no user table.

- **Allowlist, fail-closed.** `auth/AllowlistOidcUserService` accepts a sign-in only if the Google email is in `finance.auth.allowed-emails` (`FINANCE_AUTH_ALLOWED_EMAILS`, comma-separated). Empty list ⇒ nobody gets in. This is the whole "multi-user" story for the household — Joao + Amanda, by email.
- **Profile-gated.** The Google client lives in `application-oauth.yml`, loaded only with `SPRING_PROFILES_ACTIVE=oauth`. Without it (local dev), no client is registered and `config/SecurityConfig` leaves everything open — so the app runs credential-free locally. With it, the whole app requires sign-in.
- **SPA-friendly.** `/api/**` returns **401** when unauthenticated (the SPA's fetch wrapper turns that into a redirect to `/oauth2/authorization/google`); browser page loads redirect to Google directly. `GET /api/me` exposes the signed-in account for the UI; `POST /logout` ends the session.
- **Behind Cloudflare.** `server.forward-headers-strategy=framework` so OAuth2 redirect URIs use the public https host, not the internal `http://localhost`. The Google OAuth client's authorized redirect URI is `https://<public-host>/login/oauth2/code/google`.
- **CSRF.** The Spring CSRF filter is off; a `SameSite=Lax` session cookie is the baseline (blocks cross-site cookie-bearing POSTs) — acceptable for a single-household app.

## Performance & scaling

The data set grows indefinitely on **one table only** — `transactions`. Everything else (accounts, categories, groups, merchants, rules, budgets) stays small and bounded. Tune for that asymmetry.

### Indexes (tuned to actual query shapes; not blanket-added)
Indexing has a write cost, and the import path is the write-heavy part, so each index is justified against a real query. On `transactions`:
- `(account_id)`, `(posted_at)`, `(content_hash)`, `(dedup_key)`, `(merchant_id)` — single-column, from the initial schema (FK navigation, recency sort, dedup lookups).
- **`(category_id, posted_at)`** composite — the budget "actual spend" query filters by category and a month range; the composite serves that range scan *and* category-only lookups (leading column). The spending pace queries (daily sums, uncategorized outflow) use it too; the per-account latest dates read one month off `(posted_at)`. Replaced the standalone `category_id` index.
- **Partial `(posted_at) WHERE needs_review AND NOT is_split AND NOT is_dedup`** — the review queue/count runs on every dashboard load; a partial index over just the review rows stays tiny as the table grows.

Deliberately **not** added (verified unnecessary at current scale): a "visible" partial on `posted_at` (the plain `posted_at` index already serves recency; split/dedup removes only a few rows) and a `category_id IS NULL` index (retroactive rule apply is a rare manual action — a scan is acceptable). Revisit with `EXPLAIN ANALYZE` once there's real volume.

### Second-level cache (in-memory)
Hibernate L2 cache via **JCache + EhCache 3** (in-process, `jakarta` classifier), enabled **only** for the small, read-heavy, rarely-changing reference entities: `Account`, `Merchant`, `Category`, `CategoryGroup`, `Rule`. These are read constantly (rule evaluation, FK navigation during mapping, dashboard) and change rarely — ideal cache candidates. `Transaction`, `Budget`, and `ImportRun` are **not** cached (write-heavy / unbounded; caching them would just churn).

Regions are **created explicitly, one per cacheable entity**, in `config/CacheConfiguration` — a `JCacheManagerCustomizer` builds each EhCache region (heap-bounded, TTL) and a `HibernatePropertiesCustomizer` hands that same `CacheManager` to Hibernate (`ConfigSettings.CACHE_MANAGER`). Region names are constants in `common/CacheRegions`; each entity opts in with `@Cache(usage = NONSTRICT_READ_WRITE, region = CacheRegions.X)` (non-strict is fine — these change rarely and don't need write locks). `hibernate.javax.cache.missing_cache_strategy=fail` makes a typo'd/uncreated region fail fast at boot rather than silently skip caching.

At current scale the practical win is modest (Postgres already keeps these tiny tables in shared buffers); the value grows under concurrent load and keeps repeated `findById` lookups off the DB. Add `hibernate.generate_statistics` to measure hit rates if needed.

---

## API Sketch (phase 1)

Implemented unless marked _(planned)_.

```
# CSV import
GET    /api/imports                       # ImportRun history
GET    /api/imports/:id/transactions      # what one run brought in (quarantined rows included)
DELETE /api/imports/:id                   # undo a run: drop its rows and the run
POST   /api/imports/csv?format=SIMPLE|AMEX|RBC|PC_FINANCIAL   # upload + ingest

# Accounts
GET    /api/accounts?includeMerged=false  # canonical/standalone (merged sources hidden)
POST   /api/accounts                       # manual create
PATCH  /api/accounts/:id                   # rename/hide/archive (import_ref preserved)
POST   /api/accounts/:id/merge {targetId}  # fold a source card into a canonical account

# Merchants / Categories / Category groups / Rules (per-entity controllers; repos not exposed)
GET/POST/PATCH         /api/merchants
GET/POST/PATCH         /api/categories
GET/POST/PATCH         /api/category-groups
GET/POST/PATCH         /api/rules
POST   /api/rules/:id/apply               # retroactive run over uncategorized

# Transactions  (visible rows only; newest first; paginated)
GET    /api/transactions?from=&to=&accountIds=&merchantIds=&categoryIds=&review=&page=&size=
POST   /api/transactions                  # manual single entry (source MANUAL; rules run if no category; never auto-matched)
GET    /api/transactions/summary?<same filters>   # count + net/inflow/outflow over everything the filter matches
PATCH  /api/transactions/:id              # categorize, link/create/clear merchant, approve, exclude-from-budget
POST   /api/transactions/:id/split        # split into (amount, category) children
POST   /api/transactions/:id/unsplit      # undo a split
GET    /api/transactions/duplicates       # quarantined dups
POST   /api/transactions/:id/restore      # un-quarantine + re-run rules
POST   /api/transactions/:id/unmatch      # unlink a transfer/refund pair
DELETE /api/transactions/:id              # delete outright (tombstoned — syncs/CSV re-imports never resurrect it)
GET/POST/PATCH/DELETE  /api/saved-filters # named shared filters

# Matching (transfers & refunds)
GET    /api/matches/suggestions           # medium-confidence pairs to review
POST   /api/matches/suggestions/:id/confirm
POST   /api/matches/suggestions/:id/dismiss
POST   /api/matches {aId,bId,type}        # manual pair
POST   /api/matches/scan                  # backfill existing transactions

# Amazon order details (fed by the browser extension)
POST   /api/amazon/import                 # upsert scraped orders (items + card charges), then match charges
POST   /api/amazon/rematch                # retry matching every unlinked, unpinned charge
GET    /api/amazon/orders                 # orders with items and charge → transaction links
GET    /api/amazon/transactions/:id       # orders behind one transaction (split child → its parent)
GET    /api/amazon/charges/:id/candidates # Amazon-looking outflows for a hand link
PUT    /api/amazon/charges/:id/transaction {transactionId}   # hand link (pinned)
DELETE /api/amazon/charges/:id/transaction                   # unlink (pinned unlinked)
GET    /api/amazon/extension              # shipped extension version
GET    /api/amazon/extension.zip?origin=  # the extension, its content script bound to that origin

# Auth (Google sign-in; active only with the "oauth" profile)
GET    /api/me                            # signed-in account (authenticated flag, email, name)
GET    /oauth2/authorization/google       # start sign-in
POST   /logout                            # end session

# Dashboard
GET    /api/dashboard/summary             # account groups, review count, budget alerts
GET    /api/dashboard/spending-pace       # current month: expected vs actual for the track_pace categories

# Budgets
GET    /api/budgets/:month/summary        # planned vs actual vs remaining, grouped
PUT    /api/budgets/:month                # set planned amounts (bulk upsert)

# Phase 2+ (planned): full-text search
```

---

## Backup (non-negotiable)

`prodrigestivill/postgres-backup-local` (or a plain `pg_dump` cron) writing to a NAS-mounted volume:

```yaml
backup:
  image: prodrigestivill/postgres-backup-local
  restart: always
  volumes:
    - /mnt/nas/finance-backups:/backups      # JoaoDrive or TerraMaster share
  environment:
    POSTGRES_HOST: db
    POSTGRES_DB: finance
    POSTGRES_USER: finance
    POSTGRES_PASSWORD: ${DB_PASSWORD}
    SCHEDULE: "@daily"
    BACKUP_KEEP_DAYS: "14"
    BACKUP_KEEP_WEEKS: "8"
    BACKUP_KEEP_MONTHS: "12"
```

Test a restore once before trusting it. An untested backup isn't a backup.

---

## Repo layout

```
finance/
├── README.md
├── docker-compose.yml                # api, db, web, backup
├── .env.example
├── fixtures/                         # real SimpleFIN payloads + sample bank CSVs for tests
├── api/                              # Spring Boot 4.1
│   ├── pom.xml
│   └── src/main/java/ca/joaoborges/finance/
│       ├── account/
│       ├── transaction/             # incl. dedup, split, exclusion logic
│       ├── ingest/                  # shared pipeline: dedup → rules → review
│       ├── category/
│       ├── budget/
│       ├── rule/                    # match + retroactive apply
│       ├── simplefin/               # client, on-demand sync, payload mapping
│       ├── csv/                     # per-format parsers (Simple/Amex/RBC/PC) → ParsedTransaction
│       ├── webhook/                 # dispatcher + discord formatter
│       ├── match/                   # transfer/refund matching: service, suggestions, controller
│       ├── discovery/               # Claude merchant lookup for rows no rule matched
│       ├── auth/                    # Google sign-in: allowlist user service + /api/me
│       └── common/                  # shared query predicates (the flag table!)
│   └── src/main/resources/
│       └── db/changelog/            # Liquibase changelogs (schema source of truth)
└── web/                             # React + Vite + TS
    └── src/
        ├── pages/  (Accounts, Transactions, Budget, Rules, Review, Duplicates, Import)
        └── lib/api.ts
```

---

## Build order

1. **Capture real SimpleFIN payloads** into `fixtures/` (coverage already confirmed). Grab a few bank CSV exports too. Build everything downstream against these.
2. Spring Boot skeleton + Postgres + Liquibase changelog for the schema above. Docker compose up.
3. SimpleFIN client + sync + the shared ingest pipeline (dedup → rules → review). Run against real payloads in `fixtures/`. This is the spine — get dedup right here, with tests, before building UI on top.
4. Transactions list + categorize action (the shared flag predicate lives here).
5. Categories + groups CRUD.
6. Rules engine + retroactive apply.
7. Budget page + summary math.
8. Splits + exclude-from-budget.
9. Duplicates UI + restore.
10. **CSV import** — per-format parsers feeding the same pipeline from step 3. Test the cross-source dedup case explicitly: import a CSV overlapping data already synced from SimpleFIN, assert the overlap quarantines rather than duplicates.
11. Webhooks + Discord formatter.
12. Backup service + restore test.

---

## Open decisions

1. ~~**Multi-user?**~~ **Resolved:** Google sign-in with an email allowlist (Joao + Amanda). No `owner` column or per-user data partitioning — it's a shared household view, gated by who can log in. See the Authentication section.
2. **Currency.** Amex sometimes posts USD. Phase 1 can assume CAD and store a per-transaction currency for later, or handle conversion now. Cheapest: store it, ignore it, revisit.
3. **Rule match scope.** Match on raw `merchant` only, or also a normalized form (strip trailing store/order numbers)? Normalizing makes *contains* rules even more robust — worth a small util.
4. **Large-transaction threshold.** One global number, or per-account? Start global.

---

## Status

🟢 Unblocked. SimpleFIN coverage confirmed (RBC, Amex CA, PC Financial, Wealthsimple). Next: capture real payloads into `fixtures/`, then scaffold the Spring Boot skeleton + first migration.
