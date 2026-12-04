# Other mods' settlements, maps and quest packs

Applies to MCA: Kingdoms 0.4.0 (requested as the 0.3.2 integration update). Audience: server operators, pack makers and
add-on authors.

MCA: Kingdoms answers one question in many places: *which settlement is here?* Waystone names, the arrival banner, the
Village Ledger, map markers and discovery all ask it. Since 0.4.0 the answer can come from another mod as well: a
**Millénaire** village or a **MineColonies** colony is a settlement wherever MCA: Kingdoms asks, while staying governed by
its own mod. Everything here is optional. Without those mods MCA: Kingdoms loads and plays as before, and removing one
from a world later loses nothing (see [Removing a mod](#removing-a-mod)).

## How a place is resolved

1. MCA: Kingdoms' own settlement wins wherever one exists, by its usual overlap rule.
2. Otherwise the available providers are asked in priority order: MineColonies (20), then Millénaire (10), then any
   provider an add-on registered (0 by default), ties by id.
3. Waystones may also accept a settlement whose border is a few blocks away (`compat.waystones.bufferBlocks`); the
   distance is measured to the settlement's bounds.

Providers read their mod's registry at most once every 100 game ticks per level and answer from that snapshot. No
chunk is loaded. Each reported settlement has a stable id derived from its provider and the provider's own key, so
discoveries, pledges and waystone records survive restarts.

## Millénaire

Tested with the Forge 1.20.1 port `millenaire-9.1.1+mc1.20.1` (SHA-256 `a759dbb2…dd05af`). Any other version is
reported as unsupported in Server health and `/kingdoms external status`, and its villages are not read. Every member
used is resolved by name and signature from Millénaire's own classes (`compat/millenaire/MillenaireAccess`); nothing
Millénaire-specific is on the compile classpath.

| What | Behaviour |
| --- | --- |
| Which villages | Every village in Millénaire's village registry of the Overworld (the only level Millénaire spawns villages in), except lone buildings. |
| Name | Millénaire's own village name, always; never replaced by a generated name. |
| Extent | The village's built area joined with its village type's planned radius around the town hall. |
| People | Culture and village type in Millénaire's words, such as *Norman · Village agricole*. |
| Leaders | The owner of a player-controlled village, when Millénaire records one. |
| Kingdom | The mapped kingdom of its village type, else of its culture ([data pack](#millénaire-culture-mapping)); else, with `biomeFallback`, the kingdom MCA: Kingdoms' biome rules give the village centre; else none. This is a cultural affiliation, never rule. |
| Reputation | Millénaire's combined reputation for the reader, with Millénaire's own label, on the Ledger page and in *Settlement here, any source*. |
| Arrival banner | `compat.millenaire.arrivalBanner`: `ALWAYS` (default), `FIRST_VISIT` or `NEVER`. Millénaire reports its own discoveries in chat, not as a title, so the default does not clash. |

### Coexistence

With `compat.millenaire.suppressNativeRecognition` (default on), MCA: Kingdoms never recognizes a settlement of its own
automatically inside a Millénaire village: its beds and workstations do not start a government, petitions, residence
registration or public works there, and a development plot inside a village is refused with its own reason. Turning the
setting off lets both happen there again. Diplomacy, kingdom standing and Kingdom Tasks that read places work as everywhere else. Millénaire's
buildings, chests, quests, villagers and its own reputation are never written, with one opt-in exception, below.

### Reputation bridge (off by default)

| Setting | Default | Meaning |
| --- | --- | --- |
| `compat.millenaire.reputationBridge` | `false` | Millénaire culture reputation gained **after** this is turned on raises or lowers standing with the kingdom the culture is mapped to. The first reading per player and culture is a baseline only. |
| `reputationScale` | `0.05` | Standing points per Millénaire reputation point (culture reputation runs from −640 to 4096). A fraction waits for more reputation. |
| `reputationCap` | `100` | The most standing, either way, the bridge may give one player with one kingdom per culture, in total. |
| `mirrorStanding` | `false` | Standing gained or lost with a kingdom becomes Millénaire reputation with the cultures mapped to it. |
| `mirrorScale`, `mirrorCap` | `2.0`, `1024` | Reputation per standing point, and the total mirrored per player and culture. |

The two directions never feed each other: a standing change made by the bridge is never mirrored, and reputation the
mirror adds is counted into the bridge's last reading at once. Each standing request carries a correlation id built from
the player, the culture and a sequence kept in the store, so a request replayed after a crash is refused as a replay.
Only culture mappings count here; a village affiliated by its land does not.

## MineColonies

Read through MineColonies' public `com.minecolonies.api` package, verified against `1.20.1-1.1.1318` (LDTTeam maven,
SHA-512 `86254a01…7cce66`). Members are probed rather than version-matched, because that API has been stable for years:
another version works when every member is found, and Server health names the version it was tested with.

| What | Behaviour |
| --- | --- |
| Which colonies | Every colony MineColonies reports for each level. |
| Name, leaders | The colony's name, its owner and its officers, as MineColonies records them. |
| Membership | MineColonies' own claim check (`isCoordInColony`). Where an extent is needed (the waystone buffer), a 64-block square around the centre is used. |
| Kingdom | The kingdom the owner (or an operator) pledged it to with *Pledge a colony* (`allowDeclaredAffiliation`), else, with `affiliateByOwnerResidence`, the kingdom of the owner's civic residence as last seen while the owner was online; else none. |
| Coexistence | `compat.minecolonies.suppressNativeRecognition` (default on): no MCA: Kingdoms settlement is recognized automatically inside a colony's claim, so Kingdoms' government never competes with the colony's, and development plots inside a colony are refused. Recruits' own claims stay Recruits'. |
| Arrival banner | `compat.minecolonies.arrivalBanner`, as for Millénaire. |

A pledge records an affiliation for the Ledger, banners, maps and waystone names. It gives the kingdom no authority over
the colony and changes nothing in MineColonies.

## In the game

- **Village Ledger.** The kingdom picker has *Other peoples' settlements* (shown when Millénaire or MineColonies is
  installed), listing those you have discovered, with search and the usual orders. A page shows who keeps it, its
  people, kingdom and how it was decided, leaders, your reputation, position and the waystones you have activated there.
- **Arrival banner.** Shown as for MCA: Kingdoms' settlements, under the provider's banner setting. An unaffiliated one
  shows the provider's word (*Millénaire village*) and a neutral emblem.
- **Kingdom Tasks.** *Settlement here, any source* (read-only) and *Pledge a colony*.
- **Waystones.** A waystone in a village or colony takes its name ([Waystones integration](Waystones-Integration.md)).

Discovery of another mod's settlement is recorded when you stand in it (also when you open the Ledger there), or activate
or travel to a waystone there. It is kept in `world/data/mcakingdoms_external_settlements.dat`, separately from MCA: Kingdoms' own
knowledge.

## Maps

Every map mod below shows the same thing: the settlements the player has discovered, of every source (operators see
every settlement, as in the Ledger), each as a small banner in its kingdom's colour (parchment for a settlement with no
kingdom) with its name. A settlement a player has not found never appears for them. `compat.enableMapMarkers` turns all of
them off; turning it off also clears the client-side markers. None of these mods is required, and none is written to
except where a player asks for a waypoint.

| Map mod (tested build) | How | Verified |
| --- | --- | --- |
| Map Atlases and plain maps, through Moonlight (Moonlight 2.16.39, Map Atlases 6.0.20) | Moonlight's dynamic server markers (`MapDataRegistry.addDynamicServerMarkersEvent`): computed when a map's data is sent, never stored in the map; at most 64 per map, each answer reused for 40 ticks. Marker types are data (`data/mcakingdoms/moonlight/map_markers/settlement*.json`); a kingdom without its own type uses `mcakingdoms:settlement`. | Packaged server |
| JourneyMap (1.20.1-6.0.8, API 2.0.0) | A JourneyMap plugin (`@JourneyMapPlugin`, API v2) draws one marker overlay per settlement on the full map and minimap, redrawn when the list changes. Overlays are not waypoints: nothing is saved in the player's JourneyMap data, and JourneyMap's own per-mod setting hides them. | Packaged client (marker drawn, minimap screenshot); dedicated server starts with it installed |
| Xaero's Minimap and World Map (26.6.0, 1.47.0) | No automatic markers: Xaero's has no API for display-only markers, and writing into a player's waypoint files unasked would not be respectful. The Ledger offers *Add as a waypoint in Xaero's Minimap*, which opens Xaero's own "New Waypoint" screen pre-filled (name, position, the closest of Xaero's colours, dimension) through Xaero's waypoint-sharing handler, exactly as for a waypoint shared in chat; the player confirms it there. Xaero's World Map shows the minimap's waypoints. | Packaged client (screen pre-filled, confirmed, listed) |
| Antique Atlas 4 (3.1.2+1.20, on Forge through Sinytra Connector 1.0.0-beta.49 and Forgified Fabric API 0.92.6) | Server-side Surveyor (1.2.4+1.20) landmarks: one per settlement a player discovered, owned by that player (as Surveyor names them; the singleplayer host has Surveyor's fixed host id), with position, name and colour. Surveyor saves them and sends each player only their own; Antique Atlas draws them with `mcakingdoms:textures/atlas/marker/settlement.png` and its tinted accent, at every zoom. A landmark of a settlement the player no longer sees is removed, at the latest at their first update after a restart. MCA: Kingdoms asks Surveyor to track landmarks (`enableLandmarks`) as their producer. | Packaged server (put, saved, swept after a merge); packaged client (landmark reaches the client, listed at every zoom, drawn: screenshot) |

The JourneyMap and Xaero's integrations need the settlement list on the player's client, so the server sends it (at
most 1,024 settlements, nearest first) when it changes, checked every 10 seconds per player. In singleplayer the host
shares the integrated server's Surveyor data and gets no live event for a new landmark, so the host's client asks
Surveyor to resync (the same step Surveyor runs at join) whenever the list changes; a remote player receives Surveyor's
own sync.

The Ledger's *Add as a waypoint* also works with JourneyMap, where it adds a JourneyMap waypoint at once. It is shown
only when one of the two is installed (JourneyMap first).

## Quest packs: the `mcakingdoms:kingdoms_event` trigger

A vanilla advancement criterion, so FTB Quests' advancement tasks (and any mod that reads advancements) can follow MCA:
Kingdoms with no code. Conditions: `event` (required: `settlement_discovered`, `standing`, `office_held`,
`agreement_signed`), and optionally `kingdom`, `source` (`mcakingdoms:native`, `mcakingdoms:millenaire`,
`mcakingdoms:minecolonies`), `min_standing`, `max_standing` and `office` (an office definition id).

| Event | Fired when |
| --- | --- |
| `settlement_discovered` | A player discovers a settlement of any source for the first time. |
| `standing` | A player's standing with a kingdom changes, and at login for each defined kingdom. |
| `office_held` | A political change commits in a kingdom, and at login: once for each office an online player holds. |
| `agreement_signed` | The player signs an agreement. |

Hidden advancements are included for direct use: `mcakingdoms:integration/discovered_settlement`,
`discovered_kingdoms_settlement`, `discovered_millenaire_village`, `discovered_minecolonies_colony`,
`standing_respected` (250), `standing_honoured` (600), `office_held` and `agreement_signed`. They have no display, so they
never show a toast or a tab. `compat.enableQuestTriggers` turns the trigger off.

## Modded village packs

`#mcakingdoms:settlement_structures` is a structure tag treated as generated villages, in addition to
`settlementDiscovery.villageStructureTags`. It holds `#minecraft:village` and optional entries for the village packs found
in the Runecraft RPG pack (Moog's Missing Villages, Improved Village Placement, Underground Villages, Sky Villages,
TaxDeepVillager), and the optional ids Improved Village Placement itself lists (Nova Structures, Terralith fortified
villages, `#ctov:village`, `#towns_and_towers:town`). An absent mod's entry is skipped. Packs add or remove entries
with an ordinary tag file; `compat.enableModdedVillageTag` turns the tag off.

**Towns and Towers** (1.12, with Cristel Lib) and **CTOV** (ChoiceTheorem's Overhauled Village 3.4.14, with
Lithostitched) put their villages in `#minecraft:village` themselves, so they are recognized with the default settings;
Towns and Towers' piglin village is only in `#towns_and_towers:town`, which the tag above adds. Every structure id below
was checked against the mods' jars (`build/v032-evidence/scripts/verify_village_data.py`).

A village's kingdom comes from the biome rules first; structure styles answer only where no biome rule does (modded
biomes such as Regions Unexplored's, the Nether), before the environmental rules and the fallback kingdom. The bundled
style rules (`data/mcakingdoms/mcakingdoms/structure_styles/modded_*.json`) map the pack villages by their theme:

| Kingdom | Towns and Towers | CTOV (small, medium and large) | Others |
| --- | --- | --- | --- |
| Anemosia | badlands, wooded badlands | desert, desert oasis, mesa, fortified mesa, mountain | Improved Village Placement desert |
| Lunari | snowy slopes, snowy taiga, grove | christmas, snowy igloo, alpine mountain | IVP snowy |
| Madera | savanna plateau | savanna, savanna (North American) | IVP savanna |
| Serenum | meadow, sunflower plains | plains, fortified plains | IVP plains |
| Shimaguni | jungle, sparse jungle, beach, ocean, mushroom fields | beach, jungle, jungle tree, mushroom | Moog's jungle, TaxDeepVillager undersea |
| Yew | birch forest, forest, flower forest, old growth taiga, swamp | dark forest, swamp, fortified swamp, taiga, fortified taiga | Moog's swamp and dark forest, IVP taiga |

Towns and Towers' eight "exclusive" culture villages (classic, Iberian, Mediterranean, Nilotic, rustic, Swedish, Tudor,
piglin), its wandering trader camp and CTOV's underground villages have no style rule on purpose: they appear in many
biomes, so the biome rules decide.

## Configuration

All keys are in `config/mcakingdoms-integrations-common.toml`, section `compat`; see the
[configuration reference](Configuration.md#section-compat-040).

## Removing a mod

- Without Millénaire or MineColonies, their settlements are simply not reported. Discoveries, pledges, reputation bridge
  entries and waystone records naming them stay in their stores unchanged and are used again when the mod returns.
- Waystones named after such a settlement keep their names; nothing in Waystones refers to MCA: Kingdoms.
- MCA: Kingdoms settlements suppressed inside a removed mod's settlements are recognized again by the ordinary
  discovery, as the GameTest `automaticRecognitionLeavesAnAutonomousSettlementAlone` checks.
- A newer-schema or damaged `mcakingdoms_external_settlements.dat` is kept read-only and unchanged; nothing is recorded
  while it is.

## For add-on authors

Register a provider for another settlement mod with `ExternalSettlementsApi.register(ExternalSettlementProvider)` (package
`dev.otectus.mcakingdoms.api.external`); see the [Addon API guide](Addon-API.md#other-mods-settlements-040-apiexternal).

## Runecraft RPG scope (2026-11-30)

Checked against the local Runecraft RPG instance (356 mods, which ships MCA: Kingdoms 0.3.1):

| Mod in the pack | What 0.4.0 does |
| --- | --- |
| Waystones 14.1.21, Balm 7.3.44 | Full settlement names, follow mode, backfill, discovery, Ledger lines, travel rule. |
| Map Atlases 6.0.20, Moonlight 2.16.39 | Settlement markers through Moonlight. |
| Not in the pack, integrated on request: JourneyMap, Xaero's Minimap and World Map, Antique Atlas 4 (with Surveyor), Towns and Towers, CTOV | See [Maps](#maps) and [Modded village packs](#modded-village-packs). |
| FTB Quests 2001.4.22, FTB Library, FTB Teams | The advancement trigger; no FTB code. FTB Teams has no claims without FTB Chunks (absent), so there is nothing for territory checks to respect. |
| Moog's Missing Villages, Improved Village Placement, Underground Villages, Sky Villages, TaxDeepVillager | Settlement structure tag and modded styles. |
| Runic Skills 2.4.2, Runic Gods 0.3.0, Runic Races 1.7.3, RPG Lore 2.2.1 | The existing progression predicates now accept these versions; every bound member was checked against the installed jars (the 0.3.x bridge accepted only 2.2.1, 0.2.1 and 1.7.1, so these predicates reported *unsupported* in the pack). |
| Recruits 1.15.2, MCA Quests 1.9.0, MCA Reputation 0.6.2, MCA Crime 0.8.1, Townstead 0.8.1 | Unchanged. |

Deferred, with reasons: **Bountiful** 6.0.4 (its decrees and objectives are item and entity based; no stable hook for
kingdom events was verified, and an advancement-based quest already covers it through the trigger); **Iron's Spells,
Epic Knights, Dungeons Arise, Regions Unexplored** (no settlement or political surface to integrate; their items and
structures are already usable in data packs through ordinary ids and tags); **FTB Teams** team-to-kingdom mapping
(needs FTB's API on the compile classpath). Not in the pack and not integrated: FTB Chunks, Passive Skill Tree, Guard
Villagers.
