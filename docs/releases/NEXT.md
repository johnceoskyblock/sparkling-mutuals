## v5.0.4

### All editions

- **Unclaimed ticket rewards reminder:** Miria's reward summary now warns at 26/28 awards and keeps a full reminder on screen at 28/28, with one local chat notice per full transition. Open the summary to refresh the count after claiming. A new connection or profile needs a fresh observation; this tracks unclaimed rewards, not owned tickets.

- Added `/ticket [IGN]` to view Safari ticket counts using the same lookup as `!ticket`. Omit the name to check yourself; results appear only in your local chat.

- Honeybug's **Always On** option now also keeps its remaining nest markers visible when Honeybug checks are no longer required, including after biome completion. Confirmed punched/resolved nests stay hidden. Existing critter styles, biome controls and the main ESP switch still apply. Standard keeps its loaded-block and local-visibility checks.

- **Doomspiral Gambling** defaults to off on fresh installs.
- Use `!pb <type> best` to see the fastest saved PB for a boss or biome. Filter with `solo` or `duo` for bosses, or `solo` or `party` for Unique biomes. PB records migrate to Minecraft UUIDs and remove Doomspiral times below 31 seconds and other times below 25 seconds. Clients warped into an active Safari no longer record PBs from that visit.
- Use `!sparkling <critter>` in party chat to see each responding mod user's recorded personal Sparkling catches for that critter. Full names and shortcuts such as `!sparkling doom` work. Use `!sparkling player <IGN>` if a player's name matches a critter.

## Downloads

GitHub releases provide all three builds for Minecraft **26.1.2**, **26.2**, and **26.3**. The release workflow also publishes the verified **Standard** builds to Modrinth, one version per Minecraft target. Install one JAR with the matching `+mc` suffix.

| Edition | Filename suffix before `+mc` | Updates |
| --- | --- | --- |
| **Standard** | None | Manual downloads |
| **Full** | `-full` | Verified in-game downloads with a configurable Auto Update toggle |
| **Full No Auto Update** | `-full-no-auto-update` | Manual downloads |
