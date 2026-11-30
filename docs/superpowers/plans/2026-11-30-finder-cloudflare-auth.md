# Cloudflare-only Finder identity implementation

> Native execution in this chat; preserve existing command fix. Do not publish, release or deploy production from this plan alone.

Approved design: [Finder authentication entirely on Cloudflare](../specs/2026-11-30-finder-cloudflare-auth-design.md). User approved design in call_d48c7a84cedd41e0b2221ed1f7c93718. Baseline8583b20, worktree work/honeybug-always-on-20261128, branch fix/party-finder-command-20261130. All nine command-fix builds passed; receipt outputs/finder-bugs-20261130/command-validation.json.

## 1. Verify identity from signed public material

Files: backend/cloudflare-primary/src/finder-identity.js, finder-service-keys.json, test/finder-identity.test.js. Reuse certificatePayload, verifyMinecraftCertificate and verifyRsaSha256 from crypto.js.

Interface: verifyFinderIdentity(body, challenge, now, trustedKeys=SERVICE_KEYS) returns Promise<{id,name,expiresAt}>. Challenge is {id,nonce,origin,expiresAt}; body is {uuid,name,challengeId,expiresAt,publicKey,keySignature,propertyValue,propertySignature,proof}. trustedKeys exists only as a test seam, never a request/env override. Store provenance and SHA-256 for the official public keys fetched30November in the public key file.

- [ ] Add failing tests: positive synthetic certificate/property/proof with injected test roots; real signed public-profile fixture; reject forged roots/signatures, changed UUID/name/origin/challenge, invalid RSA, expired certificate/challenge, property age>30min/future>2min, malformed/oversized fields. Synthetic roots must fail against default production roots.
- [ ] Implement strict field bounds and fixed versioned proof payload: `SM-Finder-Profile-v1`, origin, challenge ID, nonce, normalized UUID, canonical name, decimal certificate expiry and lowercase SHA-256(propertyValue), joined by newline. Verify property UUID/name matches certificate/claim before issuing a result. Returned expiry=min(now+10min,certificate expiry,property timestamp+30min).
- [ ] Run `node --test test/finder-identity.test.js`; require every test green, with red evidence saved first. No account private key or access token in tests/logs.

## 2. Add a negotiated Finder-only authentication route

Files: backend/cloudflare-primary/src/finder.js, finder-auth.js; test/finder-runtime.mjs and its test-only fixture.

- [ ] Write failing runtime tests for `/auth/start` with method=`profile-key-v1`, a one-use `/auth/profile` challenge, wrong method, replay, expiry, bounded bodies and unchanged legacy/session + sync routes.
- [ ] Add a separate `finder_profile_challenges` table. New-method start returns {challengeId,nonce,origin,expiresAt}; expiry60s. Atomically consume on finish before async verification. Preserve existing `/auth/start` and `/auth/finish` for older clients; never authorize with a claimed UUID fallback.
- [ ] Call verifyFinderIdentity; save only canonical verified identity and bounded expiry. Extend issueToken(self,secret,origin,now,expiresAt=now+600000) to enforce the approved expiry. Keep existing Finder namespace/key, rates, one-account sockets and ownership unchanged. Only new authentication bodies may use16KiB; all other request caps stay4096bytes.
- [ ] Classify absent/expired proof vs upstream-unavailable errors accurately. Do not log full request data, keys, proofs, properties or tokens. Run unit tests, `npm run test:finder`, `npm run test:runtime`; old clients remain fail-closed when their upstream is blocked.

## 3. Produce the proof inside Minecraft

Files: src/main/kotlin/net/johnceo/sparklingmutuals/partyfinder/FinderIdentity.kt and FinderTransport.kt, shared tests under src/test/.../partyfinder. Small failure-label helper if necessary.

Interface: pure FinderIdentity proof-payload/body helper accepts public certificate fields, signed property, challenge and a signing callback; it never exposes a private key. Transport obtains ProfileKeyPair using Minecraft's key manager, invokes SHA256withRSA signing locally and uses the same payload as task1.

- [ ] Failing tests for exact JavaScript/Kotlin payload agreement, UUID/name mismatch, expiry, invalid origin/challenge, stale property, unsupported method and clear failure labels.
- [ ] Fetch the active account's signed public profile directly from Mojang with no bearer token, no redirects, bounded16KiB response and timeout. Access-token and private-key bytes must never enter Finder requests, logging or persistence. Obtain certificates through the game API, not account/key files.
- [ ] Use negotiated method without joinServer calls on this route. Bound async waits and suppress results on account/connection/generation changes. If signed keys/properties unavailable, show a useful failure and keep listing disabled. Keep the automatic invite/acceptance/roster guards.
- [ ] Run focused shared Finder/command tests on Full26.3, then verify compilation on the other targets. Settings-page opening remains direct; command opening remains queued.

## 4. Validate and prepare the local test build

- [ ] Run backend unit/Finder/sync runtime checks. Use an isolated preview to test Worker cryptography with pinned production roots and signed public material; synthetic acceptance fixtures must never be bundled into production.
- [ ] Run all nine configured builds and verifyReleaseMatrix. Save source/artifact digests, test counts and compact receipts; update docs/PARTY_FINDER.md, release notes, current handoff. Do not repeat unrelated backend deployments.
- [ ] Prepare a local compatible test JAR and a bounded real-account test procedure. A real positive certificate login, list/join flow and mixed-client gameplay remain required before claiming the authentication fix works in game. Installing into a closed instance can follow the existing request; closing any running game needs fresh permission.
- [ ] Present concrete verified result before requesting any production switch. No GitHub push/merge/release or live Worker deployment is included by default.

## Review focus

- Untrusted client roots must never authorize a forged certificate/property.
- Signed profile data alone is public: only challenge-bound possession of the certified private key authenticates its UUID.
- Each challenge must be consumed once, even with concurrent finishes or invalid proof.
- Credential expiry must respect BOTH certificate and signed-profile validity.
- Account switches and expired/missing keys must fail closed without breaking ordinary party sync.

Self-review: the four tasks cover the approved design; no new hosted service, secret rotation, bypass, game-session closure or publishing is inferred. Real-account validation requires user participation and remains an explicit acceptance gate, not a synthetic-test claim.
