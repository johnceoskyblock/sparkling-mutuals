# Hotspot fallback announcer implementation plan

**Goal:** Implement the approved v6 handoff in both providers, locally only.

**Architecture:** Keep actual leader and immutable assignments separate from the per-run announcer. At first assignment notice readiness (existing 2s grace), freeze a confirmed eligible sender: retain previous eligible announcer, otherwise prefer current leader, otherwise deterministic UUID. Preserve legacy leader-only authority when no negotiated sender exists; reserve a connected legacy leader to prevent competing announcements. Null stays null until next visit. Disconnects never reelect. Store sticky preference per exact roster/provider, not per lobby.

**Spec:** Shared outputs/v6-hotspot-announcer-handoff.md and main mod chat confirmation on Dec 13. Existing visit/run reconciliation defines visit continuity; no new entry heuristic. No production deployment, push, or mod checkout edits.

**Contract:** welcome hotspot-announcer-v1; optional boolean H hello canAnnounce; snapshots announcer UUID/null. Omission means legacy. False is a negotiated opt-out. Authenticated sender may only claim its own eligibility; leader remains the existing authenticated sender's leader declaration (not server-side Hypixel party verification). Ack permits elected sender for any assigned run:player ID. Client must gate Announce All and default notices and carry instructed evidence through existing failover bootstrap.

**Review focus:** hello order before grace; legacy leader joining after fallback selection; null/left/disconnected election; restart and cross-lobby continuity; imported assignments and notice acknowledgments.

- [x] Add primary and backup failing election/ack/restore tests.
- [x] Implement frozen election, welcome capability and recipient filtering in both providers.
- [x] Persist exact-roster sticky preference using existing bounded history storage.
- [x] Run all primary unit/Finder/runtime and backup typecheck/runtime tests; inspect diff.
- [x] Record exact compatibility, timing and provider failover limitations; notify main mod chat. No rollout.
