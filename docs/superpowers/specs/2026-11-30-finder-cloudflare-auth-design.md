# Finder authentication entirely on Cloudflare

Status: proposed design after approved feasibility spike, 30 November 2026. No production authentication change or deployment is authorized by this document itself.

## Intent and approaches

Keep Safari Party Finder, account verification and storage on the existing Cloudflare Worker, without adding paid hosting. The user chose this approach over an external Mojang-verification relay. Direct Worker hasJoined verification is currently unusable in the isolated remote preview (403); the Windows network receives the expected204 for the same synthetic unproved identity. A signed-certificate route avoids that outbound request. A bare claimed UUID/name is not an acceptable fallback.

## Protocol

1. Add an explicitly negotiated Finder profile-key method alongside the existing session method; leave party-sync authentication and wire protocols unchanged. The Worker issues a random one-use challenge valid for60seconds, bound to the Finder origin/method.
2. The client uses Minecraft's profile-key manager to obtain its Mojang-signed public certificate and sign the challenge inside the game. The private key stays in the game; never export or log it. All three cached Minecraft targets expose these APIs. If a valid certificate is unavailable, fail with a clear message rather than accepting a claimed identity.
3. The client fetches its public signed profile property directly from Mojang, verifies the returned UUID/name match the active account, and sends the signed property alongside the certificate and challenge proof. This request requires no access token. Minecraft access tokens remain with Mojang and do not go to our Worker.
4. The Worker verifies BOTH independent Mojang signatures against bundled, operator-trusted certificate/property roots, then checks that the property's UUID matches the certificate's UUID and its name matches the requested canonical account name. Never accept trust roots supplied by a client. Pin the current official public keys with provenance; unexpected rotation fails closed until an operator validates and updates roots.
5. The proof signs a versioned payload containing the exact Finder origin, challenge ID, nonce, UUID, canonical name, certificate expiry and SHA-256 of the signed property value. Reject replay, changed identity/origin, invalid signatures, expired certificates, and properties older than30minutes or more than2minutes in the future. No expiry grace for creating a new login. Token validity is at most10minutes and must not exceed certificate/property validity.
6. Keep the existing separate Finder token secret, namespace, ownership and reservation rules. Preserve the legacy session method for compatibility, but do not silently fall back to unverified identity. Keep the main/backup sync routing and credentials unchanged.

## Bounds and user behavior

Use bounded authentication bodies (at most16KiB), limited certificate/key sizes, bounded cryptographic work, existing IP/account/global limits and one-use challenge cleanup. No secrets, private keys, bearer tokens, full profile properties or challenge responses in diagnostics. Queue/cancel stale account and connection callbacks. Show authentication progress and distinguish unavailable verification, missing/expired keys and rejected proof instead of a raw error code. Listing must remain blocked until verification succeeds.

The existing local command fix is separate: both command trees enqueue Finder opening so ChatScreen teardown cannot close it immediately.

## Validation and rollout

The throwaway spike verified a real signed public UUID/name property using official public roots, rejected tampered/stale/future properties, tested synthetic challenge signatures, and confirmed a forged certificate is rejected by production roots. It did NOT prove successful real-account certificate authentication. No real account private keys/access tokens were read by the spike.

Implementation must add regression tests for challenge replay and identity/origin swaps, forged roots/certificates/properties, expired credentials, lower-body limits, account changes, old clients and unaffected sync. Run backend unit/runtime tests and the nine client builds. Then test a real account on an isolated local/Cloudflare preview before any production switch. Final gameplay acceptance includes listing, joining and both editions sharing the same pool.

Product code, implementation planning, pushing, production deployment, installing into a running instance and release publication remain governed by their applicable approvals. No new hosting account or paid service is needed for this design. Existing Cloudflare quotas still apply; this does not promise unlimited free capacity.
