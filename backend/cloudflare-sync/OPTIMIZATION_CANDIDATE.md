# Standby optimization candidate (7 December 2026)

The candidate reserves counter allowance durably in bounded blocks before consuming slots from memory. Existing table keys, window boundaries and configured global/IP/account/auth ceilings are preserved. Eviction discards unused reservations conservatively; it cannot grant them twice. Expired counter cleanup is bounded and amortized. Unsupported routes/methods return before reaching the coordinator. This candidate includes the previously deployed transactional preference migration; do not replace that migration with the older fresh-install table constructor.

Alarm scheduling compares the durable deadline and serializes overlapping scheduling work. Routine messages do not rewrite an identical alarm; earlier allocation/lease deadlines still take precedence. No client protocol change is needed for these optimizations. Routine snapshot persistence and 30-second routing checks remain unchanged pending separate crash/replay and provider-continuity work.

Local workerd probes reduced 20 warm route checks from 80 to 23 SQL writes, and ten ordinary nest updates from ten SQL plus ten alarm writes to ten SQL and zero alarm writes. These are synthetic workload measurements, not a production capacity guarantee. Historical attachment-only budgeting in README is not an accurate description of all modern paths: retained snapshots and completion refresh timestamps can still update the persisted room. Do not remove those writes without preserving replay, caught evidence and last-reporter recovery.

Updated SM clients use our independent primary Worker. This backup remains a separate authority used only for failover; no provider routing or client visit semantics changed here. Primary and backup still share account-wide Cloudflare allowances.

Run `node node_modules/typescript/bin/tsc --noEmit` and `node node_modules/vitest/vitest.mjs run`. Optimization tests cover alarm write deduplication, quota reservations, migrated counter usage, expiry windows and concurrent requests. Existing runtime/migration tests remain required. Deployment and real mixed-client gameplay are separate approvals/acceptance work.
