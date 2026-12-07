# Safari Party Finder

Open `/sm partyfinder`, `/smpf`, or **Party → Interactions → Safari Party Finder**. Available in Standard, Full and Full No Auto Update. All editions share one SM listing pool, separate from SBO.

The command queues the screen opening until chat submission finishes. The settings button opens it directly and keeps the settings page as its Back destination.

The primary Finder supports signed profile proof. A real account has authenticated in an isolated test; live Hypixel listing and multi-player behavior still need verification. Finder never sends Minecraft access tokens or private keys to the Worker.

## Listing options

- **Hotspot party** checkbox.
- **Unique**, **Full Clear**, **Sparkle Checks**, **Sparkle Warp: Doomspiral**, or **Sparkle Warp: Wumpa**.

No enforced stat requirements, ticket restrictions or biome-role selection. Parties have up to four players. Browse and filter listings here. Select **Create / My Party** to choose a mode and Hotspot setting in a separate menu; a successful creation returns to the unfiltered browser. Existing listings can also be updated or removed there.

### Advisory requirements (isolated preview)

The private preview adds optional minimum Safari Level and Masterful Capture Balls, Eagle Pet and Majestic Belt requests. These describe the host's preferences; the backend does not verify stats or gear or reject joins for missing them. This addition is not deployed to production.

The `listing-requirements-v1` capability advertises support. Publish drafts and listing responses accept `minimumSafariLevel` as an integer from 1 to 2147483647, omitted for Any. `requiredGear` is an optional array of unique stable IDs: `masterful_capture_balls`, `eagle_pet`, `majestic_belt`. Omission or `[]` means no gear requirements. The backend returns IDs in that canonical order; nulls, unknown IDs, duplicates and invalid levels are rejected.

An unchanged heartbeat keeps the listing revision and reservations. Changing or clearing either requirement changes the revision and invalidates prior reservations, like a mode change. A legacy publish omitting both fields creates or resets an unrestricted listing; legacy joins remain supported. Requirements use the existing separate Finder JSON state and require no new namespace or migration. Socket and HTTP state return the same fields.

Join requests use the Finder WebSocket when the server advertises support; otherwise they use the existing HTTP path. If a socket request is unanswered, the HTTP retry uses the same reservation. A real matching invite from the requested host can be accepted while the request is pending or acknowledged, provided the party checks still pass. Automatic commands retain the shared 500 ms spacing.

Listing a party enables automatic invitations for applicants while that listing is active. Clicking **Join** authorizes automatic acceptance only of that host's invitation for the pending request. The finder never leaves another party for you. Pending invitations reserve seats for up to 60 seconds. Listings expire after 120 seconds without refresh. Closing the screen leaves an explicitly active listing/request running; **Remove listing** / **Cancel request** stops it. Disconnect/account changes stop the local session.

After Hypixel confirms the join and a fresh Mod API roster verifies the expected leader, the client selects the listed Safari mode and Hotspot setting. Both Sparkle Warp types select Sparkle Checks mode; their labels identify the intended Doomspiral/Wumpa run. The finder does not enable host warping, Safari entry or other automation, and it does not overwrite run hotspot assignments.

## Snapshot-led browsing (optimization preview)

The isolated optimization candidate advertises `finder-snapshot-events-v1` independently of requirements support. Full snapshots retain their existing shape and add `serverTime` (epoch milliseconds) plus `events: {heartbeatMillis: 15000, staleMillis: 45000, reconcileMillis: 60000}`. An authenticated socket accepts the existing text `ping` and responds with a full snapshot, including when its visible content version has not changed. Clients must count that response as liveness separately from content-version checks.

A client may reduce the five-second HTTP poll only after applying an initial socket snapshot and while the socket is fresh. Keep a bounded 60-second HTTP reconciliation, resume HTTP fallback on stale/disconnected sockets, and use jittered backoff and `Retry-After`. The server publishes listing/reservation expiry via a deduplicated alarm, so expiry does not depend on another browser polling. Unchanged host heartbeats persist expiry without incrementing the visible version or broadcasting unchanged content; real listing, roster, requirement and request changes still publish full snapshots. Older clients continue using HTTP and the existing endpoints. No listing delta frames or separate TTL endpoint are introduced.

Finder admission counters use conservative durable block reservations; expiry cleanup is amortized. No-op mutations avoid state writes/broadcasts. Listing refresh still persists its updated TTL; this change does not make listings survive without confirmed refreshes. This candidate is not deployed to production and must pass private Full 26.3 and older-client integration before live rollout.

## Joining player cards

**Party → Interactions → Show joining player's Safari card** defaults **on**, independently of listing options. In a finder party, a newly confirmed teammate triggers the same local card as `/sparkling <player>`, including its existing biome hovers. Existing members are a baseline, duplicate roster refreshes do not repeat cards, and disabling the option does not queue cards for later. Leaving and rejoining can show a new card for that new join.

The card uses the confirmed member UUID and existing profile lookup/formatter; it never sends the card to party chat. Results are suppressed if the member leaves, the account/party changes, or the option is turned off while a lookup is pending. Profile/API availability has the same limitations as manual `/sparkling`.
## Backend and identity

Uses an independent `FINDER` Durable Object namespace in our primary Cloudflare Worker (`sm-safari-sync-primary`) under `/v1/party-finder/`. It does not activate the backup Safari coordinator while primary sync is healthy. Authentication verifies a one-use challenge using Minecraft's official session service; Minecraft access tokens go only to that service, never to our Worker. Finder credentials remain in client memory and have an independent token audience. Existing UUID-only sync credentials cannot manage public listings.

Hostnames, payload sizes, listings, requests, deadlines and network/account budgets are bounded. Only an authenticated owner can mutate a listing or acknowledge its requests. WebSocket state frames supplement bounded HTTP refresh. Chat/roster data must confirm actual Hypixel membership; the service cannot itself prove a claimed Hypixel party roster.

Finder was explicitly approved and enabled on the primary on30November2026. Further deployment changes must preserve the same ownership and namespace boundaries. Keep all four existing primary sync bindings and the `sync-primary-v1` migration. The Finder namespace appends `party-finder-v1` and uses a separate `FINDER_TOKEN_SECRET`; it does not replace sync storage or reuse its UUID-claim credentials. Never rotate the existing primary keys or remove migrations as part of this setup. The backup Worker and its preference schema repair remain untouched.

## Source

Behavior inspired by SBO's Safari Party Finder, reference commit `043075db8b1f735cfbc5adb4744dc5c495b68e4a`: <https://github.com/SkyblockOverhaul/SBO>. This is a new Kotlin/TypeScript implementation using SM UI components and its own protocol, not SBO's GUI framework, assets, API keys, service or listing pool. SBO license retained at [SBO-Apache-2.0.txt](../licenses/SBO-Apache-2.0.txt).

## Validation limits

Local automated tests cover reservations, duplicate requests, owner isolation, expiry, token audience, session challenges and join confirmation/mode mapping. They do not certify live multi-player Hypixel timings or the deployed service. A local build cannot publish/discover parties until the Worker feature is deployed and enabled. Test with two accounts: list, request, invite, acceptance, roster/mode switch, cancellation, host editing/removal, disconnect and full-party contention.

## Current integration status

The approved client is integrated with the independently hosted primary and preserves the released ticket reminder and5.0.4 changes. Both HTTP and Finder event sockets use `https://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/party-finder` (wss for events). Existing sync admission is not a prerequisite for browsing/creating parties; the Finder route has its own verified identity. Profile cards continue using the existing profile API and formatter.

The reference Finder modules were translated to JavaScript to match the supplied primary Worker. License/provenance: [Finder notice](../backend/cloudflare-primary/FINDER_LICENSE_NOTICE.md). Run `npm test`, `npm run test:runtime`, and `npm run test:finder` in that Worker. Runtime proof is replaced only by an explicitly test-only subclass; production imports never include that fixture or its test observation route. Real Minecraft proof exchange, two-account Hypixel flow and production load remain separate acceptance work.

The user approved deployment and enablement on30November2026. The live primary now has the Finder-only secret, separate namespace and enabled route gate, while preserving the four existing sync namespaces and keys. Production version9176f085-7646-40c9-95a4-9bd2f0881636 passed six hosted Finder checks plus nine hosted sync checks. Positive Minecraft proof and actual invite/acceptance still need a real-player test. No changes to SafariUtils are needed for the Finder feature. Serkosea's final endpoint update concerns compatibility with shared sync only.
