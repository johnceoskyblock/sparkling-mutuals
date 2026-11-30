## v5.0.5-beta.1 — Safari Party Finder preview

**Experimental beta:** Finder is enabled on our primary backend. Real Minecraft authentication and a two-account Hypixel invite/acceptance flow still need gameplay validation. The latest stable release remains5.0.4.

### All editions

- Fixed `/sm partyfinder` closing immediately after chat submission. The screen now opens after chat has finished closing. Finder's live account-verification blocker is still being investigated; this command fix does not resolve backend authentication.

- Open **Safari Party Finder** under **Party → Interactions** or `/sm partyfinder`. Create/browse one shared pool across Standard, Full and Full No Auto Update, with a Hotspot checkbox and Unique, Full Clear, Sparkle Checks, Doomspiral Sparkle Warp or Wumpa Sparkle Warp options.
- Active Finder listings invite applicants automatically; an explicit Join request accepts that host's invitation automatically. The Finder never leaves another party for you. Confirmed Hypixel membership applies the listing's mode and Hotspot setting; Sparkle Warp listings do not enable unrelated entry/warp controls.
- **Show joining player's Safari card** defaults on. Confirmed new members of a Finder party show the existing `/sparkling` card in local chat; disable it under Party → Interactions. Duplicate roster refreshes and outdated lookup results are suppressed.
- Prepare shared party sync for our independent primary. Authentication and WebSocket endpoints move together; the existing backup and profile/market APIs stay separate. Mixed parties must use clients connected to the same primary. Existing SafariUtils builds still use the former service until Serkosea's final endpoint update.

### Hosting and validation

Finder uses separate storage and verified Minecraft-session authorization. UUID-only Safari sync tokens cannot control listings. No Minecraft access token is sent to our backend. Listings and pending reservations expire; mode edits invalidate pending requests. This preview does not add Finder features to SafariUtils.

Local automated/offline checks do not certify a real two-account Hypixel invite/acceptance flow, production capacity or Minecraft session-service proof exchange. Real gameplay checks remain pending. The already released ticket-reward reminder and other5.0.4 changes are retained.

### Distribution

- Full's update page now offers **Normal Release** (default) or **Beta Release**. Beta opts into published betas and newer normal releases; the selected channel is remembered independently of Auto Update. Changing channels clears an update already queued for restart. Downloads retain the existing Full/Minecraft, manifest and SHA-256 verification. A newer installed beta is not automatically downgraded when switching back to Normal Release. Standard and Full No Auto Update remain manual-update editions.

- Standard releases on Modrinth now include shared and Standard-relevant release notes. Full-only sections and the GitHub download table are omitted; existing published versions are not edited.

### Downloads

All three editions are supplied for Minecraft **26.1.2**, **26.2** and **26.3**. Install one matching JAR. Standard has no suffix before `+mc`; Full uses `-full`; Full No Auto Update uses `-full-no-auto-update`. Standard beta builds are published to Modrinth's Beta channel. This prerelease does not replace the stable update feed.
