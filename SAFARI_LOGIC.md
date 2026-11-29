# Safari modes and completion

## Scope

Authoritative reference for implemented mode outcomes, announcement eligibility and PB eligibility. Read [the glossary and documentation conventions](docs/DOCUMENTATION_GUIDE.md) first. [Tracking](docs/critters/TRACKING.md) owns evidence and party reconciliation; [species pages](docs/critters/README.md) own species exceptions and numeric values. These describe client implementation, not guaranteed Hypixel mechanics.

## Definitions

**Sparkling**, **Unique** and **Full Clear** are the selectable modes. A needed discovery is one not established as owned by every member of the selected party discovery state. Unknown coverage is not proof everybody owns it.

**Progress completion**, **missing-row removal**, **ordinary ESP**, **source-helper visibility**, **automatic announcements** and **PB eligibility** are separate outcomes. An empty species list does not establish every other outcome. See [panel behavior](docs/MISSING_PANEL.md).

## Implemented rules

### Mode completion

| Mode | Progress requirement | Missing/checklist requirement |
| --- | --- | --- |
| Sparkling | Complete checks for party-needed discoveries; unknown party state shows ? | Needed unfinished species, plus uncaught Icy prerequisites while Wumpa is needed and uncaught |
| Unique | One shared catch per ordinary species, with exceptions below | uniqueComplete; Honeybug, Gazer and Gimmiegold can leave the capture list while needed discovery checks still hold progress |
| Full Clear | Local capture/source proof, or report-backed capture minima; fixed-target species can complete progress early | Local capture/source proof and qualified absence coverage; a report alone cannot remove the row |

Unique can waive an uncaught Macaw after complete local bird feeding (including known party starting food) with no Macaw encounter. It can also waive an uncaught Rockmite/Snoozle after complete local source resolution and a Cavern absence scan with no encounter. These species disappear from Missing and may complete fd/cd once all other local requirements pass. No catch is fabricated.

Ordinary Sparkling checks use retained qualified UUID evidence reconciled with shared catches. Unique requires its captures and gates completion on checks enabled in **Sparkling Checks Options** that the party still needs. When enabled for a needed discovery, Gazer requires four checks and Gimmiegold requires resolved floor coins, no held coins, and qualified spawn evidence. Full Clear uses actual catches, known population targets, source conditions and qualified empty scans. [Tracking](docs/critters/TRACKING.md)

Valid selected profile members with no Safari/Sparkling discovery fields have zero discoveries and need every species checked. Actual failed background discovery lookups retry after one minute in the same mode; temporary roster changes cannot leave a finished lookup marked busy. See [API data and recovery](docs/API_LOOKUPS.md).

Detected Sparkling identities impose **no additional capture gate in any mode**. Confirmed Sparkling catch evidence, including accepted global announcements, overrides ordinary Unique/Sparkling species completion. A global announcement alone supplies no ordinary capture count or personal PB evidence. Birds are evaluated before this override and retain their shared spawning rules. Full Clear retains its normal rules. [Detection](docs/SPARKLING_DETECTION.md) owns identification and notifications.

### Reports and run-complete alerts

Biome reports use local evidence and the current mode’s requirements. Unique mode skips optional checks that are off in **Safari → Modes → Sparkling Checks Options** and still requires its unique captures. Sparkling mode uses ready party discoveries and its usual check requirements. Forest needs qualified local bird spawning and source evidence when birds are required. Confirmed Forest or Haunted evidence can finish a pending report after the player leaves the biome. A teammate’s unused starting items do not hold up the local report. [Forest reporting](docs/BIRD_COMPLETION.md#sending-fd)

Queued reports are rechecked against current mode and local requirements before sending. Eligible clients share a local clear through party sync. **Announce biome completion** also enables party chat codes when permitted, with duplicate reports suppressed. Unique Icy shares completion without an automatic `id` message. Starting-item reminders and party announcements follow the separate starting-items setting. [Shared party sync](docs/PARTY_SYNC.md) · [Starting item timing](docs/critters/FLOOR_DROPS.md#early-starting-foodcoin-reports)

The configured run-complete alert requires all active-mode targets complete, a nonempty target set and, in Sparkling, ready party state. It can use remote progress; it does not certify a personal clear.

### Personal bests

| Record | Implemented eligibility |
| --- | --- |
| Personal Unique biome | A personal catch of every species; no absent-species waiver |
| Party Unique biome | Each species has a shared catch or local uniqueUnavailable absence proof; checked after catches/scans while Unique is selected |
| Personal Full Clear biome | Observed scan, personal capture/source requirements and no remaining critters, except permitted remaining Macaws |
| Doomspiral Solo | Personal boss capture after holding four incense at once during the run |
| Wumpa Solo | Personal boss capture plus a personal catch of every other Icy species |
| Boss Duo / observed party | Personal boss capture for Duo; accepted attributed party boss text for observed records |

Party Unique PBs do not call uniqueComplete: local Rockmite/Snoozle absence can qualify without cd, and a first catch does not add their progress source gates. Boss PB parsing also uses its own matcher, which does not accept the SPARKLING modifier in the ordinary boss-capture position. See [Party Unique PB differences D14](docs/IMPLEMENTATION_AUDIT.md#d14) and [boss matcher D15](docs/IMPLEMENTATION_AUDIT.md#d15).

Changing mode selects presentation presets and PB category without clearing run catches or qualified evidence. A new run creates a fresh ledger.

## Exceptions

| Species/group | Completion exception |
| --- | --- |
| Bluebird, Parakeet, Macaw | Food/population rules and no-Macaw/one-Macaw exceptions: [bird completion](docs/BIRD_COMPLETION.md) |
| Honeybug | Needed checking gates Unique progress, but the first catch removes its row. Full Clear uses the known nest population when available |
| Rockmite, Snoozle | Current Cavern uses local source checks. Outside Cavern, cd supplies checking after a catch and may waive an unencountered zero spawn; returning restores local requirements |
| Wumpa, Doomspiral | Needed Sparkling checks require actual catch evidence: a shared catch or accepted global Sparkling-catch override; sightings, spawn/slain text and reports cannot replace it |
| Icy after Wumpa capture | Any shared Wumpa catch completes every Icy Sparkling check for the run, without adding other species' catches |
| Gemzie | Exact chamber-opening server text gives retained checking proof after five seconds, never catches |
| Gimmiegold | Sparkling uses registered coin slots plus extras and retained qualified capture/check coverage; hd may substitute outside Haunted |
| Scrappy, Gemzie, Troodon, Gazer | Fixed capture targets allow Full Clear progress before local missing-row absence proof |

Species pages and [source evidence](docs/critters/TRACKING.md#source-evidence-and-retention) detail these exceptions. Source helpers and ordinary ESP are separate presentation decisions.

## Full edition ESP presentation

Full and Full No Auto Update provide independent per-critter switches under **ESP > General > Critter glow outlines** and **Critter boxes**. A critter gets a box only when its box switch is on. Linked sources such as Honeybug nests, Rockmite mounds, Snoozle walls and quest drops keep their own markers when either style is enabled. These switches affect presentation only.

**Rockmite mound glow** outlines loaded mound models. Standard requires a clear view of the mound. **Hide Icy frost overlay** under **Safari > Helpers > Visual cleanup** removes the freezing vignette in the Icy Biome.

Enable **Rockmite** under **ESP > Always On Toggle** to keep intact mound targets and retained mound waypoints visible after mode requirements are met. **Safari > Modes > Unique > Show remaining Sparkling checks after biome completion** restores party-needed checks in Biome Objectives and highlights unchecked nests, mounds and walls after a clear. Rockmite, Snoozle and Honeybug themselves only stay highlighted during this phase with enabled top-ten Profitable Critter ESP. The Missing and Progress HUDs keep their normal Unique completion state. Both display options default off.

Use `!sparkle after clear on/off` to set **Show remaining Sparkling checks after biome completion** for the party. Standard lists the remaining check names in Biome Objectives. Full editions also restore the relevant ESP.

In Full Clear, known locally unpunched Forest nests retain their markers even if shared completion says Honeybug is complete. Punched/resolved sites remain excluded. Standard retains its existing settings and visibility behavior.

## Examples

- One Billygoat shared catch completes Unique and removes its row even when its Sparkling is needed. Sparkling separately needs two reconciled checks; Full Clear needs captures and qualified absence.
- Three Gemzie catches can complete Full Clear progress before an empty scan removes its row. The chamber timer supplies checking only.
- Receiving id supplies no Wumpa catch. A later shared Wumpa catch completes all Icy Sparkling checks without changing other capture counters.

## Source and validation references

Reviewed source: 93de7ff3b0de2ccdd4a42bf48bc19efda6e9caee; documentation-only working differences do not change these predicates.

- [SafariRun](src/main/kotlin/net/johnceo/sparklingmutuals/safari/SafariRun.kt): completed, uniqueComplete, sparklingComplete, fullClearComplete, fullClearMissingComplete.
- [SafariFullClear](src/main/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariFullClear.kt): modes/minima/PB eligibility; [SafariPersonalBests](src/main/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariPersonalBests.kt): record-specific predicates.
- [SafariCompletionEvents](src/main/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariCompletionEvents.kt) and [SafariCompletion](src/main/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariCompletion.kt): announcements, alert, queues and reminders.
- [Initializer](src/main/kotlin/net/johnceo/sparklingmutuals/SparklingMutuals.kt) registers chat/ticks; [SafariTracking](src/main/kotlin/net/johnceo/sparklingmutuals/safari/SafariTracking.kt) records catches/PBs; [SafariBiomeClearTracking](src/main/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariBiomeClearTracking.kt) supplies scans and local completion; [SafariPanels](src/main/kotlin/net/johnceo/sparklingmutuals/safari/ui/SafariPanels.kt) consumes outcomes.
- Existing checks: [UniqueCompletionTest](src/test/kotlin/net/johnceo/sparklingmutuals/safari/completion/UniqueCompletionTest.kt), [SafariFullClearProgressTest](src/test/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariFullClearProgressTest.kt), [SafariCompletionAnnouncementsTest](src/test/kotlin/net/johnceo/sparklingmutuals/safari/completion/SafariCompletionAnnouncementsTest.kt). Not run in this documentation audit; no live Minecraft results are claimed.

## Open questions

Numeric minima and whole-biome coverage are not certified by client predicates. [The consolidated audit](docs/IMPLEMENTATION_AUDIT.md) records documentation mismatches, PB differences and server uncertainties.

### Current biome and report priority

Outside the current biome, trust a party completion report even after an earlier visit. Unique requires one confirmed shared capture per ordinary species, with zero-spawn exceptions for unencountered birds, Rockmite and Snoozle. Full Clear still requires actual capture minimums, known nest/coin targets and its bird capture formula. Current-biome local scans remain authoritative; reports supply no capture or personal-PB credit.

Send at most one unused starting-item party reminder batch per run after a locally confirmed clear with an own or peer-supplied report. Each client checks its own items, so a peer's report does not suppress the reminder. Needed items still held for the current destination block its local completion/report until used. Long batches remain paced, but later biome clears cannot repeat a batch already sent.

## Last updated

2026-10-25 — Gimmiegold qualified checks retain through partial unloading. In Unique mode, captured Rockmite/Snoozle only require source checking when the party needs that shiny; Full Clear source/capture rules remain unchanged.

2026-10-22 — One-per-run unused-item reminder batches, shared local clears and stronger remote report trust with capture requirements retained.

2026-10-22 — Kept needed Haunted discovery checks separate from first-catch Unique rows; Rockmite mounds remain highlighted after a catch only while its discovery is needed.

2026-10-20 — Extended local Unique zero-spawn waivers to Bluebird and Parakeet alongside Macaw. Full Clear already permits absent bird species when actual catches satisfy the shared food/population formula; regression coverage now includes either bird being absent with extra party food.

2026-10-20 — Unique missing rows now track shared first catches (with proven zero-spawn waivers), while progress and biome reports retain source gates. Unique coin ESP without a needed Gimmiegold discovery stops after two floor pickups. Starting-item reports omit names/needs; post-biome reminders retain them. Hideyho offers can auto-accept inside Safari.

2026-10-20 - Beginning unused-supply messages name missing members and use a 0.5-second post-boat delay.

2026-10-20 - Added named party reminders for required unused starting supplies immediately after local biome reports.

2026-10-19 - Added local Unique zero-spawn Cavern completion and confirmed no-Macaw Forest reporting after all food obligations resolve.

2026-10-19 - Documented zero-discovery new players and automatic one-minute recovery of Sparkling-mode API failures.

2026-10-19 (America/New_York) — Early discovery-gated quantities replace completion-time resource chat; late-entry fd/hd use local spawning proof and received-report suppression. Reviewed source: working changes on `78885e0`; live validation pending.

## Current-run per-critter completion sharing

Fresh per-species proof from the independent Mutuals completion channel supplements Unique, Sparkling and Full Clear presentation, including biome completion when all mode requirements and shared supply gates pass. A teammate's qualified render check can satisfy the Sparkling predicate; a generic sighting cannot bypass source or boss-catch requirements. Current local contradictions win. This evidence is separate from local-only report, capture, PB and history-split predicates. See [the protocol and lifetime](docs/PARTY_SYNC.md#per-critter-mode-progress-mutuals-extension).


All editions: Honeybug Always On controls both the live critter and remaining nest markers. It bypasses mode-need and biome-clear suppression for nest helpers, while individual local punches/shared resolved sites still remove markers. It does not change catches, nest counters, biome completion, reports or PBs. Existing style/group/master ESP switches remain authoritative; Standard retains loaded-block and local-visibility checks.
