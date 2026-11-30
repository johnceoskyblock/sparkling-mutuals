# Staged SM primary deployment

Worker: `sm-safari-sync-primary`, deployed 30 November 2026. Initial version: `2976bea2-2a67-4b86-8524-03ce9a22e988`.

- Health: `https://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/health`
- POST session: `https://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/auth/uuid/session`
- WebSocket: `wss://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/sync`
- Use `X-SafariUtils-Sync-Protocol: 3` and the existing bearer/player/roster/lobby headers.

This Worker has its own four SQLite namespaces, `sync-primary-v1` migration, rate-limit IDs 63011001–63011005, and three independently generated primary credentials. Secret values and recovery material are outside this repository. Preserve the supplied MIT license. The existing backup configuration, storage and keys are unchanged.

Run `npm ci`, `npm test` and `npm run test:runtime`. The 77 supplied tests and emulated runtime passed. Runtime fixtures bypass edge limiter bindings and use public fixture credentials. Hosted synthetic checks passed for health, real session issuance, TLS v3 reconciliation/replay, two-way Sparkling/objective relay, completion identity, reconnect and expansion. These do not certify actual mixed-mod Hypixel gameplay or sustained production capacity.

The original README contains stale hotspot timing prose. Executable code/tests use immediate allocation when all eligible attendees have reported, otherwise 30 seconds from first report, with 250 ms late batches. Preserve the tested code rather than adopting the older two-second/five-second proposal.

Deployment alone does not move existing clients. Published SM5.0.4 still uses Serkosea's former primary. The local migration changes SM's authentication and sync endpoints together, including restoration after provider reset. Serkosea must update SafariUtils session issuance and token caches by origin as well as its socket address. Keep unrelated profile/market APIs on their existing service. Coordinate both clients and test together before disabling his old sync route; directing half a party to each authority splits the party.

New primary rooms and fairness history start fresh; no active-state migration is supplied. Preserve client preferences and resubmit them normally. Keep the backup as a genuinely independent service; do not redirect its routing or completion-only paths to this Worker. Finder remains separate and unshipped. A UUID-claim sync session does not prove Minecraft account ownership for Finder listings.

Rollback before cutover requires no client change: keep the prior primary running and leave this new service isolated. Do not delete migrations, rotate existing keys or change the backup database. No GitHub publication, player installation or external message is part of this staged deployment.
