-- Additive query performance indexes for encrypted and legacy ledger access paths.
-- Safe to run on both pre-cutover and post-cutover databases (requires workflows.processing_retry_after
-- from 006_isolate_scheduled_workflow_failures.sql or 009_financial_encryption_cutover.sql).
--
-- Production rollout note: on large live tables, execute each statement individually with
-- CONCURRENTLY outside a transaction block to avoid blocking concurrent writes with SHARE locks.
-- Once verified, idx_transactions_user_active_date and workflows_next_run become redundant
-- prefixes and may be dropped in a separate contraction migration.

-- POST /api/transactions deduplication joins public.transactions via entry.id::text = encrypted.record_id
-- (and cutover orphan cleanup joins source.id::text = payload.record_id). uuid::text uses immutable
-- uuid_out and is bijective with the primary key, turning O(N user rows) scans into O(log N) lookups.
create unique index if not exists idx_transactions_id_text
on public.transactions ((id::text));

-- GET /api/transactions cursor pagination, date-range listing, and full-history reads order by
-- (date desc, created_at desc, id desc) on active rows. Including created_at and id removes
-- Incremental Sort and row-filter scans across tied timestamps, and allows Index Only Scans
-- for calculateEncryptedBalanceSnapshot and hydrate id collection.
create index if not exists idx_transactions_user_active_order
on public.transactions (user_id, date desc, created_at desc, id desc)
where deleted_at is null;

-- loadLatestBalanceAlert (GET/POST /api/bank-imports/reconcile) queries pending alerts for a
-- specific transaction_id ordered by (created_at desc, id desc) limit 1.
create index if not exists idx_balance_reconciliation_user_pending_tx
on public.balance_reconciliation_alerts (user_id, transaction_id, created_at desc, id desc)
where status = 'pending';

-- GET /api/bank-imports/reconcile?includeHistory=true reads all alerts for a user ordered by
-- created_at desc without filtering on status.
create index if not exists idx_balance_reconciliation_user_created_at
on public.balance_reconciliation_alerts (user_id, created_at desc);

-- Global scheduled-workflow polling (POST /api/internal/scheduled-workflows) filters by
-- next_run_at and processing_retry_after and orders by (next_run_at, id) limit 1.
create index if not exists idx_workflows_next_run_id
on public.workflows (next_run_at, id)
include (user_id, processing_retry_after)
where next_run_at is not null;

-- Per-user workflow catch-up (GET /api/workflows/events) scopes the same candidate lookup by
-- user_id, preventing scans over other users' retrying or overdue workflows.
create index if not exists idx_workflows_user_next_run_id
on public.workflows (user_id, next_run_at, id)
include (processing_retry_after)
where next_run_at is not null;
