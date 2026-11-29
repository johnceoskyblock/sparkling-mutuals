# Personal and observed PBs

Boss and biome PBs use the run start seen by the recording client. A Doomspiral PB must be at least 31 seconds. Other PBs must be at least 25 seconds.

The client needs a Safari admission or personal hotspot announcement to record PBs. When Hypixel's party summon is followed by the player's Safari join notice, the visit is ineligible for PBs even if the player uses a ticket after arriving. The visit still counts toward Safari tracking.

## Boss classification

- Local Doomspiral is Solo if the player held at least four Soothing Incense simultaneously before their capture. Consuming incense does not erase this evidence. Reaching four after capture cannot upgrade the record. Otherwise the capture is Duo.
- Local Wumpa is Solo when all eight other Icy types have personal capture evidence; otherwise Duo.
- Observed Doomspiral is assumed Solo.
- Observed Wumpa is Solo when the named catcher has captured every other Icy type in this run. Captures by another player do not satisfy that player's prerequisites. Otherwise it is Duo.
- A new boss time improves only its classified bucket. Legacy unrestricted personal boss records remain in Duo. Legacy observed Doomspiral records migrate to Solo; legacy observed Wumpa records remain Duo because they have no prerequisite attribution.
- Ordinary and explicitly SPARKLING boss capture/reward messages support the same classification.

## Personal Unique biome PBs

Catch each spawned type personally. Bluebird, Parakeet, Macaw, Rockmite and Snoozle may be waived only when `uniqueUnavailable` positively proves they never spawned. Missing or unloaded entities alone are not proof. A type captured by a teammate is not an absent spawn and still requires a personal catch. Recheck after captures and absence-confirming scans, so the final proof can stop the timer without a new capture. A solo completion without loot shares does not create a separate Party Unique record.

## Observed unique biome PBs

Capture attribution is retained throughout the run, including the local player's identity. When the party first secures at least one of every biome type, the observed unique timer stops. Species positively proven absent use the existing unique-mode absence rules. Checks also run after scans that establish absence.

For each player with captures in that biome, store a Solo unique record if they were the only catcher and secured every available type. If any other player also captured a critter in the biome, store a Party record instead. Repeated scans do not advance the finished time. These records do not depend on a party biome-completion message and do not track observed Full Clear times.

## Commands

| Command | Result |
| --- | --- |
| `!pb doom`, `!pb wumpa` | Mod user's Solo boss PB. |
| `!pb doom duo`, `!pb wumpa duo` | Mod user's Duo boss PB. |
| `!pb doom IGN`, `!pb wumpa IGN` | Named player's observed Solo boss PB. |
| `!pb doom IGN duo`, `!pb wumpa IGN duo` | Named player's observed Duo boss PB. |
| `!pb forest IGN` | Named player's observed Solo unique Forest PB. Also accepts cavern, icy, haunted. |
| `!pb forest IGN party` | Named player's observed Party unique Forest PB. Also accepts cavern, icy, haunted. |
| `!pb <doom\|wumpa\|forest\|cavern\|icy\|haunted> best` | Fastest time for that target in the responding mod user's saved personal and observed PBs, with the player and category. |
| `!pb doom solo best` or `!pb doom duo best` | Fastest boss PB in the selected category. Also accepts Wumpa. |
| `!pb cavern solo best` or `!pb cavern party best` | Fastest Unique biome PB in the selected category. Also accepts Forest, Icy, and Haunted. |

Regular boss commands are available in Unique/Sparkle and regular biome commands in Unique/Full Clear. The `best` commands work in any mode. Named biome queries refer to observed Unique records. The unfiltered biome `best` lookup also includes personal Full Clear PBs. Autocomplete offers valid categories, `best`, and party player names.

For example, `!pb doom best` can return `Player with Best Doomspiral PB: JohnCEO at 0:42.150 (Solo)`.

When a named boss query targets the responding mod user, it returns their personal Solo/Duo PB, exactly as the unnamed command does. Other clients still return their observed record for that player; those records may differ because they did not witness every run. Older personal records do not need an observed entry to answer self-queries.

## Persistence

All categories persist in `sparkling-mutuals-pbs.properties` by Minecraft UUID, with the last known IGN used for display. Times below their category's minimum are removed when the file loads. After updating, the mod automatically resolves legacy player names in the background and keeps the faster time for each matching category. Name-only records are removed when Mojang confirms the IGN does not exist. Temporary lookup failures leave those records pending for a later retry. Unscoped personal PBs move to the configured history account when it connects, or to the first authenticated account if no history account is configured.

## Last updated

2026-11-29 — Added category filters, rejected PBs from summoned visits, and raised the Doomspiral minimum to 31 seconds.

2026-10-30 — Named self boss queries read the personal PB instead of a separate, potentially older observed table.

2026-10-27 — Personal Unique PBs now exempt positively proven non-spawns and recheck after scans.

2026-10-26 — Added attributed Solo/Party observed unique biome records, split observed bosses into Solo/Duo, and froze local Doom incense eligibility at capture.
