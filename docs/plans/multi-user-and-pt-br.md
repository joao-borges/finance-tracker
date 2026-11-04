# Plan: multiple users + Brazilian Portuguese

**Status:** proposed (2026-11-02), not started. Waiting on the open questions at the bottom.

**Goal:** roll the app out to family members. Each person signs in with Google,
is added by hand to an allowlist in config (no self-registration), and has their
own data, fully separate from everyone else's. Still one running instance. The UI
is available in Brazilian Portuguese as well as English.

## 1. Multiple users: one Postgres schema per user

Each user gets their own schema (`tenant_joao`, `tenant_maria`, …) in the same
database, holding a full copy of every table. One app, one Postgres container.
On each request the app switches the connection to the signed-in user's schema,
so one user's queries can't see another user's tables.

**Why schemas, not a database per user:** isolation is just as good in practice,
there's one connection pool instead of N, and a single user can still be backed
up or restored with `pg_dump -n tenant_<id>`. A database per user would add a
pool and a datasource per user for no real gain.

### Config: the allowlist becomes a user list

Replaces `finance.auth.allowed-emails` / `FINANCE_AUTH_ALLOWED_EMAILS`. Lives in
a mounted `users.yml` (e.g. via `SPRING_CONFIG_ADDITIONAL_LOCATION`), because a
list of objects is awkward in env vars:

```yaml
finance:
  users:
    - email: joaoborges1@gmail.com
      tenant: joao
      locale: en
      discord-webhook-url: ...
    - email: someone@gmail.com
      tenant: maria
      locale: pt-BR
      seed-file: /seed/pt-br.json
```

Adding someone = add an entry and restart. On startup the app creates their
schema, runs the migrations and loads their seed data.

### Backend steps

1. **Pick the user's schema on every request.**
   - A `TenantContext` (ThreadLocal or `ScopedValue`) holds the current tenant.
   - A filter that runs after Spring Security maps the signed-in email to its tenant.
   - Hibernate multi-tenancy (`MultiTenantConnectionProvider` +
     `CurrentTenantIdentifierResolver`, registered through a
     `HibernatePropertiesCustomizer`) runs `SET search_path` on connection checkout
     and resets it on release.
   - **Fail closed:** no tenant → error, never a fallback to someone's schema.
   - Dev mode (auth off): an explicit `finance.dev-tenant` setting.
   - `AllowlistOidcUserService` reads the user list instead of the email set.
2. **Schema setup per user.**
   - Turn off Spring's automatic Liquibase run.
   - A startup `TenantMigrator` runs, for each configured user:
     `CREATE SCHEMA IF NOT EXISTS`, then the changelog with that schema as the default.
   - Check the changelogs for hardcoded `public.` references.
   - Keep `ddl-auto=validate`; at boot the resolver hands validation the first
     (owner's) tenant.
3. **Move the existing data.**
   - Back up with `pg_dump` first.
   - `ALTER SCHEMA public RENAME TO tenant_joao; CREATE SCHEMA public;`
   - Liquibase's `databasechangelog` moves along, so nothing re-runs.
4. **Background jobs run once per user.**
   - `SimpleFinScheduler` loops over users, setting `TenantContext` around each sync.
     Each user connects their own SimpleFIN token; `SimpleFinConnection` already
     lives in per-user tables.
   - `DiscordNotifier` posts to the webhook of the user whose import ran.
     Capture the URL before `runAsync`, because the ThreadLocal doesn't follow the task.
   - `DataSeeder` runs for each new tenant with that user's seed file.
   - The Amazon extension needs no change: it uses the browser's login session,
     so the tenant follows automatically.
5. **Cache.**
   - Hibernate's L2 cache keys include the tenant id. Prove this with a test:
     two tenants with the same row ids must not see each other's cached
     accounts or categories.
   - Any Spring `@Cacheable` app-level caches must include the tenant in their key.
6. **Isolation tests.**
   - Write as tenant A, read as tenant B → empty.
   - The scheduler covers every tenant.
   - A request with no tenant fails.
   - Migrating a new tenant creates the full schema.

## 2. Brazilian Portuguese

- **Frontend (bulk of the work, ~48 TSX files).**
  - `react-i18next` with `web/src/locales/en.json` and `pt-BR.json`.
  - Replace every visible string with `t("…")`.
  - Switch locale in antd `ConfigProvider` (`pt_BR`), MUI (`ptBR`) and dayjs (`pt-br`).
  - `lib/format.ts` (`formatDate` / `formatMoney`) uses the active locale instead
    of `undefined`. The currency stays the account's own.
- **Choosing the language.**
  - Each user's default comes from `users.yml`, exposed through `/api/me`.
  - A switcher in `UserMenu` can override it, saved in localStorage like the theme.
- **Backend strings.**
  - Discord messages, `BudgetPdfExporter` and `ApiExceptionHandler` errors move to
    `messages.properties` and `messages_pt_BR.properties` (Spring `MessageSource`).
  - The locale comes from the user's config.
- **User data isn't translated.** Category, merchant and rule names belong to each
  user. A Portuguese seed file gives family members Portuguese categories from day one.
- **CLAUDE.md:** change the "English-only" rule. Code stays in English; visible
  text comes from the locale files.

## Order

1. Multiple users first: the riskier change, and it touches data. Ships and
   deploys on its own.
2. Translation second: large but mechanical.

## Open questions

1. **Do family members bank in Brazil?** SimpleFIN covers mostly US and Canadian
   banks. If they bank in Brazil, they'd rely on CSV import with new parsers
   (e.g. Nubank or Itaú exports) and BRL amounts. This affects scope more than
   anything else here.
2. **Shared views?** Fully separate schemas mean nobody sees anyone else's data,
   e.g. no shared household budget for a couple. Two people could share one tenant,
   but there's nothing in between.
3. **Schemas vs separate databases:** confirm schema-per-user is acceptable.
4. **Delivery:** commit straight to `main` as before, or one PR for the whole effort?
