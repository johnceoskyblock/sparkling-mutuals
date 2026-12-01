## v5.1.0 — Safari Party Finder

### All editions

- **Safari Party Finder.** Open `/sm partyfinder` or **Party → Interactions → Safari Party Finder**. Browse one shared listing pool across all editions, or open a separate creation screen to list a party for up to four players. Choose Unique, Full Clear, Sparkle Checks, or a Doomspiral or Wumpa Sparkle Warp party, with an optional Hotspot checkbox. Successful creation returns you to the party browser.
- **Join directly from Finder.** Listed hosts automatically invite applicants, and a Join request can accept the matching host’s invite as soon as it arrives. Once Hypixel confirms membership, the mod applies the listed mode and Hotspot setting. Finder also avoids repeating background party-lookup timeout messages for confirmed solo players.
- **Joining-player Safari cards.** Confirmed new members of a Finder party show their `/sparkling` card in local chat by default. Change this under **Party → Interactions → Show joining player's Safari card**.
- **Party sync and Hotspots.** Shared Safari sync now uses the Sparkling Mutuals primary service. Shared progress and assignments require clients on the same service. Hotspot reports now recognize the ♲ marker before a player's rank in party chat.
- **Miria reward tracking.** Open Miria’s reward summary once to establish your count. The mod remembers it per SkyBlock profile and adds one after an observed contest ends with at least 50 points. Confirmed individual claims and Bulk Claim update the count, and reopening the summary refreshes it from the server. The warning starts at 26, with a persistent reminder at 28. Move and resize the reminder in `/sm gui`.
- **Full rewards entry protection.** At 28 unclaimed rewards, the mod alerts your party. A leader using this update holds Safari entry in Torrhus while a current party member’s rewards are full. Claiming rewards clears the hold, and the leader can override it by holding Shift.

### Standard

- Safari entry guards now cover party readiness, kick reports, downtime, and contest tickets as well as full Miria rewards.

### Updater

- **Choose an update channel.** Full defaults to **Normal Release** and can opt into **Beta Release** from the update page. The choice is saved separately from Auto Update. Switching channels clears a queued update and waits for a newer compatible build.

### Service notes

- Finder signs a one-use challenge with Minecraft profile proof. The service receives neither your Minecraft access token nor your private key. Finder uses HTTP for joins until the live Worker advertises WebSocket join support. The faster socket path has been tested locally and requires a separate Worker rollout.

### Downloads

GitHub provides Standard, Full, and Full No Auto Update for Minecraft **26.1.2**, **26.2**, and **26.3**. Install one JAR with the matching `+mc` suffix. The Standard filename has no edition suffix. The release workflow also publishes the verified Standard builds with Standard-relevant notes to Modrinth.
