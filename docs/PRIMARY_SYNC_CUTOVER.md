# Pending primary party-sync cutover

Serkosea supplied the current primary backend for hosting on our account. The independent Worker is deployed and its local/synthetic checks passed. See [deployment details](../backend/cloudflare-primary/LOCAL_DEPLOYMENT.md) for exact endpoints, ownership and limitations.

The prepared client changes only the primary UUID-session issuer and v3 sync socket. Provider restoration must use the new pair. Independent backup routing and token issuance stay unchanged; profile and market API calls keep their existing service. All three editions and Minecraft targets use the shared transport.

Published5.0.4 and the main installed instance remain on the previous primary. Do not publish or install this local client change as a completed cutover until SafariUtils is ready and a mixed-mod test is coordinated. Test discovery before ticket use in both hosting directions, catch-before-join suppression, nests/coins, assignments, reconnect and new visits in reused lobbies. No live Hypixel test is claimed by the hosted synthetic checks.

The handoff's README timing proposal disagrees with its tested hotspot source. Keep immediate all-ready allocation, otherwise a 30-second fallback and 250ms late batches. Finder is not provided by this handoff and remains a separate future deployment.
