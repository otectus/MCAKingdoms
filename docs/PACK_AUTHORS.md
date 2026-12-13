# Pack Author & Server Operator Guide

This guide covers everything datapack authors, resource-pack creators, server operators, and addon developers need to customize **MCA: Kingdoms** and maintain worlds safely.

- **Data pack `pack_format`:** `15` on Minecraft `1.20.1` (`48` for data packs / `34` for resource packs on Minecraft `1.21.1`). Note that `1.21.1` also uses singular registry tag directories such as `tags/entity_type/` (while `tags/worldgen/biome/` and `tags/worldgen/structure/` keep the same path).
- **Namespaces & IDs:** Place files under `data/<namespace>/...`. A definition's ID is `<namespace>:<path inside folder without .json>` (e.g., `data/example/mcakingdoms/kingdoms/harbor_league.json` → `example:harbor_league`).
- **Reload behavior:** Run `/kingdoms reload` (or **Reload server definitions** in Kingdom Tasks).
  - **Strict domains** (`kingdoms`, `name_pools`, `biome_rules`, `structure_styles`, political folders, `kingdom_gates`, `mcakingdoms_factions/factions`, `evolution/*`, `mcakingdoms_realms/*`): any bad JSON or schema error rejects that reload cleanly and keeps previously loaded definitions active.
  - **Domain-local domains** (`mcakingdoms_factions/civic_network`, `warfare/world`, `succession_laws`, `noble_ranks`, `development_templates`): only the invalid domain keeps its previous snapshot while valid domains reload.
  - **Per-file domains** (`mcakingdoms_townstead/*`, `mcakingdoms_compat/millenaire_cultures`): bad files are skipped with diagnostics in `/kingdoms compat townstead status` / `/kingdoms external status` while valid files apply.
- **Authoring Diagnostics:** `/kingdoms definitions diagnose`, `/kingdoms definitions validate`, and `/kingdoms definitions explain <id>`.
- **Important:** Do **not** place unrecognised folders inside `data/<ns>/mcakingdoms/`—unknown subfolders fail core reload validation. Living Realms definitions go under `data/<ns>/mcakingdoms_realms/`, and Townstead mappings go under `data/<ns>/mcakingdoms_townstead/`.

---

## Core Datapack Definitions (`data/<ns>/mcakingdoms/`)

### Kingdoms (`mcakingdoms/kingdoms/*.json`)

At least one kingdom must exist, and **exactly one** across all loaded packs must have `"fallback": true` (default: `mcakingdoms:serenum`).

```json
{
  "schema": 1,
  "id": "example:harbor_league",
  "translation_key": "kingdom.example.harbor_league",
  "name_pool": "example:harbor_league",
  "fallback": false,
  "heraldry": {
    "icon": "mcakingdoms:shimaguni",
    "color": "#2E86AB"
  },
  "style_hints": [],
  "metadata": {
    "petition_honor": "mcakingdoms:open_road",
    "heraldry_secondary": "#F2E3C6",
    "heraldry_motto": "kingdom.example.harbor_league.motto"
  }
}
```

- `heraldry.icon` resolves client texture `<namespace>:textures/gui/heraldry/<path>.png`.
- `heraldry.color` accepts `#RRGGBB` or RGB int (`0`–`16777215`).

### Name Pools (`mcakingdoms/name_pools/*.json`)

```json
{
  "schema": 1,
  "id": "example:harbor_league",
  "canonical": ["Gullhaven", "Brinewatch", "Kelp Quay", "Saltmarsh Landing", "Tidewall"],
  "reserved": ["Akatsura"],
  "blacklist": [],
  "retries": 64,
  "templates": [
    { "format": "{prefix}{suffix}", "weight": 3 },
    { "format": "{prefix} {noun}", "weight": 1 }
  ],
  "tokens": {
    "prefix": ["Gull", "Brine", "Shell", "Drift", "Pier"],
    "suffix": ["haven", "mouth", "wick", "port"],
    "noun": ["Landing", "Quay", "Strand"]
  }
}
```

### Biome Rules, Tags & Structure Styles

- **Biome Rules (`mcakingdoms/biome_rules/*.json`):** Supports `"environmental": true` (lower priority than structure styles), `"priority"` (int), `"include"`, and `"exclude"` (`biome_id` or `#biome_tag`). Exact biome IDs always outrank tag rules.
- **Structure Styles (`mcakingdoms/structure_styles/*.json`):** Checked when no ordinary biome rule matches (ideal for modded biomes or themed villages).
- **Tags:**
  - Biome tags: `data/<ns>/tags/worldgen/biome/kingdom/<kingdom>.json`
  - Settlement structures tag: `data/mcakingdoms/tags/worldgen/structure/settlement_structures.json` (use `{"id": "...", "required": false}` for optional modded structures)
  - Civic resident entity tag: `data/mcakingdoms/tags/entity_types/civic_residents.json` on `1.20.1` (`data/mcakingdoms/tags/entity_type/civic_residents.json` on `1.21.1`)

```json
{
  "schema": 1,
  "kingdom": "example:harbor_league",
  "priority": 120,
  "include": ["minecraft:beach", "minecraft:snowy_beach", "minecraft:stony_shore"],
  "exclude": []
}
```

```json
{
  "schema": 1,
  "kingdom": "mcakingdoms:anemosia",
  "priority": 105,
  "styles": ["towns_and_towers:village_badlands", "towns_and_towers:village_wooded_badlands"]
}
```

---

## Politics, Dynasty, Development & Gates

### Political Definitions (`governments/`, `offices/`, `agreements/`, `petitions/`, `honors/`, `institution_charters/`)

All 6 folders require `"schema": 1` and camelCase fields (`kind` must match folder: `government`, `office`, `agreement`, `petition`, `honor`, `institution`). Governments must include `mcakingdoms:leader` in `offices`. Offices grant permissions from `APPOINT`, `SEAT`, `PROPOSE`, `RATIFY`, `REVIEW`, `HONOR`, `RECOGNIZE`, `DELEGATE`. Agreements may list `clauses`: `HOSPITALITY`, `INTRODUCTIONS`, `WORKSHOP_ACCESS`, `CIVIC_AID`, `INTELLIGENCE_EXCHANGE`.

```json
{
  "schema": 1,
  "kind": "government",
  "title": "politics.example.harbor_league_charter",
  "offices": ["mcakingdoms:leader", "mcakingdoms:envoy", "mcakingdoms:local_steward"],
  "permissions": [],
  "requires": [],
  "buildingTypes": [],
  "durationTicks": 720000,
  "maxOffices": 2,
  "independentApproval": true,
  "commissionPool": ""
}
```

### Succession Laws (`mcakingdoms/succession_laws/*.json`) & Court Ranks (`mcakingdoms/noble_ranks/*.json`)

```json
{
  "schema": 1,
  "base": "designated_then_lineage",
  "title": "dynasty.example.law.harbor_council",
  "confirmation": "council",
  "relations": ["child", "sibling", "recognized"],
  "minor_regency": true,
  "players_eligible": true,
  "npcs_eligible": true
}
```

```json
{
  "schema": 1,
  "tier": 2,
  "landed": true,
  "title": "dynasty.example.rank.harbor_warden",
  "address": "dynasty.example.rank.harbor_warden.address",
  "styles": {
    "example:harbor_league": "dynasty.example.rank.harbor_warden.league"
  }
}
```

### Development Templates (`mcakingdoms/development_templates/*.json`)

Up to 64 `blocks` inside `x,z` in `-4..4`, `y` in `0..4` (`placement`: `"air"` or `"ground"`). Block entities (except `court_noticeboard`), beds, doors, gates, redstone, POIs, air, and fluids are refused. Omit `blocks` for milestone-only projects.

```json
{
  "schema": 1,
  "role": "lighting",
  "title": "development.example.template.harbor_beacon",
  "kingdoms": ["example:harbor_league"],
  "minimum_mode": "projects",
  "demand": [
    { "item": "minecraft:cobblestone_wall", "count": 2 },
    { "item": "minecraft:lantern", "count": 1 }
  ],
  "blocks": [
    { "x": 0, "y": 0, "z": 0, "state": "minecraft:cobblestone_wall" },
    { "x": 0, "y": 1, "z": 0, "state": "minecraft:cobblestone_wall" },
    { "x": 0, "y": 2, "z": 0, "state": "minecraft:lantern[hanging=false]" }
  ],
  "placement": "air",
  "tier_points": 1
}
```

### Kingdom Gates (`mcakingdoms/kingdom_gates/*.json`)

Used by MCA Quests (`mcakingdoms:kingdom`) and MCA Conversations (`kingdom_gate`). Valid `subject`: `giver_residence` (default), `giver_origin`, `player_location`, `giver_location`, `explicit_settlement`.

```json
{
  "schema": 1,
  "subject": "player_location",
  "include": ["example:harbor_league"],
  "when_unknown": "deny"
}
```

---

## Guilds, World Context, Evolution & Living Realms

### Guilds (`mcakingdoms_factions/factions/*.json`) & Civic Rules (`mcakingdoms_factions/civic_network/*.json`)

Strict schema (unknown fields fail). Up to 128 organizations; `"military"` must be `false`.

```json
{
  "schema": 1,
  "id": "example:harbor_archivists",
  "kind": "institution",
  "military": false,
  "name_key": "organization.example.harbor_archivists",
  "description_key": "organization.example.harbor_archivists.description",
  "membership": { "exclusive_group": null, "conflicts": [] },
  "ranks": [
    { "id": "example:archive_reader", "minimum_standing": 0, "permissions": ["example:reading_room"] },
    { "id": "example:archivist", "minimum_standing": 50, "permissions": ["example:reading_room", "example:copying_desk"] }
  ],
  "services": [
    { "permission": "example:reading_room", "minimum_rank": "example:archive_reader", "minimum_standing": 10, "required_deeds": 1, "neutral_minimum_standing": 20, "neutral_required_deeds": 2 },
    { "permission": "example:copying_desk", "minimum_rank": "example:archivist", "minimum_standing": 50, "required_deeds": 2, "neutral_minimum_standing": 80, "neutral_required_deeds": 4 }
  ],
  "deeds": [
    { "quest_id": "example:archives/catalogue_the_tide_ledgers", "credit": 10 },
    { "quest_id": "example:archives/copy_the_harbor_charter", "credit": 20 }
  ]
}
```

```json
{
  "schema": 1,
  "organization": "mcakingdoms:lamplighters",
  "sponsor_quests": ["ultima:civic/lamplighters/fire_in_poor_hands"],
  "building_families": ["workshop"],
  "commissions": ["ultima:civic/lamplighters/fire_in_poor_hands"]
}
```

### World Context (`warfare/world/*.json`) & Evolution (`evolution/scenarios/*.json`, `evolution/drama/*.json`)

Note: in `warfare/world/`, each structure or entity ID may appear in **only one** file across all packs (listing an already-declared ID rejects the domain).

```json
{
  "structures": [
    { "id": "minecraft:shipwreck", "role": "ruin" },
    { "id": "minecraft:ocean_ruin_warm", "role": "archaeological_site" }
  ],
  "encounters": [
    { "id": "minecraft:drowned", "role": "site_defense", "repeat_budget": 2, "contribution_window": 600 }
  ]
}
```

```json
{
  "schema": 1,
  "title": "A harbor relief request",
  "trigger": "DEMAND",
  "outcomes": ["AID", "MEDIATE", "DECLINE"],
  "duration": 72000,
  "cooldown": 144000,
  "contributions": 2,
  "dramatic": false
}
```

### Living Realms Families (`data/<ns>/mcakingdoms_realms/<family>/*.json`)

All 15 families validate together under domain `REALMS` (`"schema": 1` required):
- `production_chains`, `building_plans` (max `24×16×24`, `2048` blocks; unsafe blocks like spawners/command blocks refused), `fiscal_presets`, `realm_seeds` (overlapping settlements refused), `official_roles`, `commodity_values`, `vassal_charters`, `covert_missions`, `domain_quest_templates`, `local_customs`, `ruler_doctrines`, `military_doctrines`, `evidence_types`, `favor_types`, `population_rules`.

```json
{
  "schema": 1,
  "category": "goods",
  "professions": ["minecraft:shepherd", "minecraft:fisherman"],
  "workers": 1,
  "cycle_ticks": 8000,
  "store": "GENERAL",
  "inputs": [{ "item": "minecraft:string", "count": 4 }],
  "outputs": [{ "item": "minecraft:lead", "count": 1 }]
}
```

```json
{
  "schema": 1,
  "function": "WORKSHOP",
  "capacity": 1,
  "cultures": ["example:harbor_league"],
  "palette": { "F": "minecraft:spruce_planks", "W": "minecraft:spruce_planks", "B": "minecraft:barrel", "R": "minecraft:spruce_slab" },
  "layers": [["FFF", "FFF", "FFF"], ["W.W", "B..", "WWW"], ["RRR", "RRR", "RRR"]],
  "stages": [{ "name": "floor", "layers": [0] }, { "name": "walls", "layers": [1] }, { "name": "roof", "layers": [2] }],
  "functional": ["minecraft:barrel"]
}
```

```json
{
  "schema": 1,
  "purpose": "Harbor dues: low residence dues, a higher share of trade.",
  "production_levy_bp": 600,
  "trade_tax_bp": 900,
  "business_tax_bp": 600,
  "residence_due": 1,
  "services": { "MAINTENANCE": 3000, "PUBLIC_WORKS": 3000, "RELIEF": 2000, "FOOD_RESERVE": 2000 }
}
```

### Townstead, Millénaire & Quest Advancement Triggers

- **Townstead (`data/<ns>/mcakingdoms_townstead/<kind>/*.json`):** Kinds are `institutions`, `careers`, `culture_hints`, `suggestions`, `livery`, `chronicle`, `reactions`.
- **Millénaire (`data/<ns>/mcakingdoms_compat/millenaire_cultures/*.json`):** Map `cultures` and `village_types` to kingdoms with `priority`.
- **Advancement Trigger (`mcakingdoms:kingdoms_event`):** Supports `event` (`settlement_discovered`, `standing`, `office_held`, `agreement_signed`), `kingdom`, `source` (`mcakingdoms:native`, `mcakingdoms:millenaire`, `mcakingdoms:minecolonies`), `min_standing`, `max_standing`, `office`.

```json
{
  "criteria": {
    "honoured": {
      "trigger": "mcakingdoms:kingdoms_event",
      "conditions": { "event": "standing", "kingdom": "mcakingdoms:serenum", "min_standing": 600 }
    }
  },
  "requirements": [["honoured"]]
}
```

---

## Resource Pack Customization (`assets/`)

- **Translations:** Datapacks cannot ship lang files—ship a resource pack with `assets/<ns>/lang/en_us.json` (etc.) for custom kingdom names, political titles, court ranks, and development templates.
- **Heraldry & Map Markers:**
  - Kingdom icons: `assets/<ns>/textures/gui/heraldry/<path>.png`
  - Moonlight markers: `data/mcakingdoms/moonlight/map_markers/settlement_<kingdom>.json` + `assets/mcakingdoms/textures/map_marker/`
  - JourneyMap pin: `assets/mcakingdoms/textures/gui/map/settlement_pin.png`
  - Antique Atlas 4 marker: `assets/mcakingdoms/textures/atlas/marker/settlement.png` + `settlement_accent.png`
- **Book of Kingdoms (`assets/mcakingdoms/guide/<language>/*.json`):** Schema `2` supports typed blocks (`paragraph`, `heading`, `steps`, `recipe`, `item`, `callout`, `image`, `comparison`, `diagram`, `requirements`, `links`, `kingdoms`) and `{key:tasks}` keybind placeholder. Replacing a topic `id` overrides the English entry cleanly.

```json
{
  "schema": 2,
  "entries": [
    {
      "id": "custom_harbor_intro",
      "category": "settlements",
      "title": "The Harbor League",
      "summary": "Coastal trade settlements along beaches and stony shores.",
      "blocks": [
        { "id": "p1", "type": "paragraph", "text": "Press {key:tasks} to inspect nearby Harbor League settlements." },
        { "id": "r1", "type": "recipe", "recipe": "mcakingdoms:village_ledger", "output": "mcakingdoms:village_ledger" }
      ],
      "commands": ["/kingdoms kingdom info example:harbor_league"]
    }
  ]
}
```

---

## Configuration Presets

Ready-to-copy TOML files also live in [docs/presets/](presets/README.md). Back up `config/` before overwriting.

### Peaceful Preset (`config/mcakingdoms-warfare-common.toml`)

Disables hostile campaigns, accords, autonomous NPC wars, and recruit deployments while keeping civilian contracts, world sites/routes, target protection, and safe recovery enabled:

```toml
[political_warfare]
	enabled = true
	militaryActions = false
	civilianContracts = true
	targetProtection = true
	worldContext = true
	protectCapitals = true
	requireDefenderOnline = true
	campaignNoticeTicks = 1200
	campaignDurationTicks = 168000
	mobilizationTicks = 6000
	unitsPerCommander = 16
	reconcileInterval = 100
	claimsPerBatch = 8

[warfare_presets]
	preset = "PEACEFUL"

[native_warfare]
	enabled = true
	autonomousNpcWars = false
	useCivicBridgeIfAvailable = true
	foundingProtectionDays = 3
	offlineGraceTicks = 24000
	allowTemporaryFieldworks = true

[warfare_policy]
	allowPvpWarfare = false
	allowCapitalTransfer = false
	allowOfflineTerritorialLoss = false
	allowPropertyDamage = false
	allowCivilianCapture = false
	playerProtectionDefault = true
	casualtyMode = "REVERSIBLE_WOUNDS_FIRST"
```

*(Full copyable files including all `[warfare_limits]` defaults live in [docs/presets/peaceful/](presets/README.md). Both peaceful and warfare presets leave `mcakingdoms-factions-common.toml` at `mode = "SHADOW"` until you review `/kingdoms faction diagnostics`.)*

### Warfare Preset (`config/mcakingdoms-warfare-common.toml`)

Full warfare configuration for **`0.5.0` Forge `1.20.1`**, enabling Standalone Native Warfare (`LIVING_WORLD`) out of the box with **no Recruits dependency** (optional **Recruits `1.15.2`** also activates legacy campaign claims, accords, and recruit mobilization alongside native soldiers; see [docs/presets/warfare/](presets/README.md) for the complete file including `[warfare_limits]`):

```toml
[political_warfare]
	enabled = true
	militaryActions = true
	civilianContracts = true
	targetProtection = true
	worldContext = true
	protectCapitals = true
	requireDefenderOnline = true
	campaignNoticeTicks = 1200
	campaignDurationTicks = 168000
	mobilizationTicks = 6000
	unitsPerCommander = 16
	reconcileInterval = 100
	claimsPerBatch = 8

[warfare_presets]
	preset = "LIVING_WORLD"

[native_warfare]
	enabled = true
	autonomousNpcWars = true
	useCivicBridgeIfAvailable = true
	foundingProtectionDays = 3
	offlineGraceTicks = 24000
	allowTemporaryFieldworks = true

[warfare_policy]
	allowPvpWarfare = false
	allowCapitalTransfer = false
	allowOfflineTerritorialLoss = false
	allowPropertyDamage = false
	allowCivilianCapture = false
	playerProtectionDefault = true
	casualtyMode = "REVERSIBLE_WOUNDS_FIRST"
```

---

## Native Warfare Datapack Definitions (`data/<ns>/mcakingdoms_warfare/`) *(Forge `1.20.1` `0.5.0+`)*

Native warfare reads `schema: 1` definitions from 13 families under `data/<namespace>/mcakingdoms_warfare/` (also see [Standalone Native Warfare](NATIVE_WARFARE.md)):
- `unit_roles/`, `formations/`, `doctrines/`, `civilization_profiles/`, `aims/`, `service_templates/`, `drills/`, `site_functions/`, `siege_layouts/`, `supply_rules/`, `diplomacy_rules/`, `chronicle_templates/`, `scenarios/`.
- Validation is domain-local (`ReloadReport.Domain.WARFARE`, max `256` entries per pack directory): malformed or unsupported-schema JSON rejects cleanly and retains the last-good committed `WarfareDefinitions.Snapshot`, leaving active wars' frozen goals and stakes untouched.
- Legacy `data/<ns>/mcakingdoms_realms/military_doctrines/` entries map automatically as fallback doctrines when present without requiring Living Realms.

## Addon Java API (`mcakingdoms-<version>-api.jar`)

Compile addons against `mcakingdoms-<version>-api.jar` (`compileOnly` in Gradle—never place the API jar in `mods/`). The API artifact carries only `dev.otectus.mcakingdoms.api.*` classes with zero MCA, Townstead, or Recruits class references.

- **Server-thread entry points:** `McaKingdomsApi.get(server)`, `KingdomsPoliticsApi.get(server)`, `KingdomsFactionsApi.get(server)`, `OrganizationApi.get(server)`, `KingdomsTownsteadApi.get(server)`, `KingdomsRealmsApi.get(server)`, `ExternalSettlementsApi.register(provider)`, `KingdomGateApi`, `WarfareApi.get(server)`, `WorldContextApi.get(server)`, and *(in `0.5.0` Forge)* `NativeWarfareApi.get(server)` (`dev.otectus.mcakingdoms.api.warfare.v1.NativeWarfareApi` exposing `polities()`, `polityForSettlement(uuid)`, `activeWars()`, `companiesForPolity(uuid)`, `revision()`, `simTick()`, plus `WarfareEvents.WarDeclaredEvent`, `TreatyRatifiedEvent`, and `SiegeConcludedEvent` on `MinecraftForge.EVENT_BUS`).
- Call all service methods on the server thread after `ServerStartedEvent` and close registrations by `ServerStoppingEvent`.
- Always pass stored settlement IDs through `resolveSettlementId(uuid)` so merged settlements resolve seamlessly.

---

## Save Durability, Capacity, and Upgrades

### Atomic Saves & Fail-Closed Protection

Every saved-data store under `<world>/data/mcakingdoms_*.dat` writes via staged temp file → atomic move (`StoreWriter` background thread since `0.4.1`, keeping a `.dat.bak` copy from session start; `/save-all flush` and server stop flush all pending writes). Large native warfare payloads (`>32,768` bytes in `mcakingdoms_warfare_state.dat`) automatically store as compressed UTF-8 `ByteArrayTag` (`PayloadBytes`) to avoid Minecraft NBT's `65,535`-byte string limit.
- **`mcakingdoms_settlements.dat`** fails **closed** at startup if corrupt or written by a newer schema, preventing empty-store overwrites.
- All other stores (including `mcakingdoms_warfare_state.dat`) stay **read-only** when unreadable or from a newer schema, reporting the exact `.dat` and `.dat.bak` in `/kingdoms health`.
- **Never delete a single `mcakingdoms_*.dat` file** to clear an error—always back up and restore the entire world (`world/data`, `playerdata`, `entities`, dimensions) together.

### Capacity & Compaction

Run `/kingdoms maintenance capacity` to inspect bounded collections (Server health warns at `>=80%`):
- **Supported safe compactions:**
  - `/kingdoms maintenance compact transfers [apply]` — Archives completed/cancelled/expired recruit transfers past 3 days to `<world>/mcakingdoms_archive/`.
  - `/kingdoms maintenance compact opportunities [apply]` — Archives resolved/declined/expired opportunities past 3 days and prunes lapsed cooldowns and unsubscribed digests.
- Other referenced collections (`governments`, `agreements`, `campaigns`, `discoveries`, etc.) refuse new records cleanly at their cap rather than dropping referenced evidence.

### Upgrading, Stopping, Civic Removal & Reattachment (0.4.2 -> 0.5.0)

- **From `0.4.2` / `0.3.x` to `0.5.0`:**
  1. Stop the server completely and back up the **entire** stopped world (`world/data/`, `world/entities/`, `world/region/`, `config/`).
  2. Start `0.5.0` and run `/kingdoms warfare migrate preview` (read-only) to inspect legacy `mcakingdoms_campaigns.dat`, `mcakingdoms_control.dat`, `mcakingdoms_mobilization.dat`, and `mcakingdoms_realms.dat` counts, aliases, and expected deadlines.
  3. Apply migration once with `/kingdoms warfare migrate apply <revision> <reason...>` — writes deterministic idempotent `importReceiptId` receipts while keeping legacy `.dat` stores intact and preserving remaining-tick deadlines and restrictive policy choices (`PEACEFUL`/`WITNESSED`). Replaying import produces zero duplicates.
- **Removing or Disabling Living Realms (`mcakingdoms_realms`):**
  1. Switch `config/mcakingdoms-realms-common.toml` `[startup].enabled = false` or replace `mcakingdoms-0.5.0.jar` with `mcakingdoms-0.5.0-standalone.jar` on a stopped server.
  2. Native warfare continues running independently from `mcakingdoms_warfare_state.dat` without touching or corrupting dormant `mcakingdoms_realms.dat`.
  3. Reattaching Living Realms later reconciles by deterministic revision (`RealmsWarfareBridge`) so an older civic snapshot never overwrites newer native treaties or outcomes.
- **From Ultima Kingdoms (`0.1.x`):** Files `ultima_kingdoms_*.dat` and old configs copy automatically once to `mcakingdoms_*.dat` / `mcakingdoms-*.toml` without touching originals (`world/data/mcakingdoms_migration_report.txt` logs results). Set `migration.legacyProgress = true` to migrate old advancements/stats once. Move pack folders from `data/ultima_kingdoms/` to `data/mcakingdoms/`.
- **Downgrading:** **Whole stopped-world backup restore only.** Restore the matching pre-upgrade world folder, `config/` directory, and mod jars together; never replace an individual `.dat` file in isolation.
- **Removing Optional Companions or MCA: Kingdoms:** Removing Waystones, Millénaire, MineColonies, Recruits, or Townstead leaves MCA: Kingdoms stores intact and readable. Removing MCA: Kingdoms cleanly leaves vanilla/MCA villagers and Waystones names intact; only mod-registered items/blocks (`book_of_kingdoms`, `village_ledger`, heraldry/store/military-site blocks) are removed by Minecraft.
