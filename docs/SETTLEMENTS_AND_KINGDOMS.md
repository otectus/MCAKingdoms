# Settlements and Kingdoms

At the heart of MCA: Kingdoms is **durable civic identity**. Once a settlement is recognized, its name, UUID, slug, bounds, cultural kingdom, and historical aliases are saved to disk rather than recalculated from nearby terrain every time you visit.

## How Settlement Recognition Works

MCA: Kingdoms inspects loaded chunks without ever force-loading unloaded terrain (`settlementDiscovery.chunkScansPerTick`, default `2` chunks per tick). Settlements are recognized in three ways:

1. **Generated Village Structures (Primary)**
   - Structures matching `#minecraft:village` (plus `#mcakingdoms:settlement_structures` when added to `settlementDiscovery.villageStructureTags`, covering modded village packs like Towns and Towers, ChoiceTheorem's Overhauled Village, Moog's, and Improved Village Placement).
   - One generated village equals **one settlement**. Its identity is anchored to the village's structure start, extending `structureMergeMargin` (`48` blocks by default) beyond the structure bounding box.
   - If multiple fragments or POI clusters inside one village footprint were created earlier, automatic reconciliation merges them into the structure-start record, preserving all old names as searchable aliases.
2. **Player-Built & Point-of-Interest (POI) Clusters**
   - Outside generated villages, the scanner checks loaded chunks within `poiSearchRadius` (`48` blocks) for clusters of village POIs (beds, bells, and villager workstations) spaced horizontally within `poiLinkDistance` (`40` blocks).
   - By default, a cluster requires at least **5** POIs (`poiMinimumCount`), **at least one bed or bell** (`poiRequireHomeOrMeeting = true`), and a mean elevation no more than 24 blocks below the surface (`poiSurfaceOnly = true`).
   - Placing or breaking a bed, bell, or workstation queues a local rescan automatically. You can also press `K` and run **Look for a settlement around me** (30-second cooldown per player) to check how many POIs are detected nearby.
3. **Manual Registration (Operators)**
   - Operators can register a settlement anywhere with **Register a settlement here** in Kingdom Hub (`K`) or `/kingdoms village create [radius] [name]` (radius `16`–`512` blocks, default `64`). If run inside an existing recognized village, it joins that village instead of creating a duplicate.

Observation and merges never grow a single settlement beyond `8 × defaultSettlementRadius` (`512` blocks by default) or `16,384` blocks on any axis (`SettlementBounds.MAX_SPAN`).

### Bidirectional MCA Village Name Synchronization (`0.5.2`)

When **MCA Reborn** is installed (`McaVillageNameSync`), settlement display names synchronize both ways with MCA Reborn's underlying village/blueprint record (`Village#getName` / `setName`, clamped to MCA's 32-character limit):
- Each settlement tracks a per-village `LastSyncedMcaNames` watermark in saved settlement data (migrated transparently from legacy `LastSyncedMcaName` and compatible with existing worlds).
- Naming or renaming a settlement through Kingdoms updates the linked MCA village name cleanly; renaming the village on the MCA side (when the Kingdoms name is unlocked) pulls through to Kingdoms' `displayName` across reloads, server restarts, dimension changes, and multiplayer sync while preserving intentional player or operator renames.

## The 6 Cultural Kingdoms

When a settlement is first discovered, it is assigned to one of six built-in cultural kingdoms (or any custom kingdom added by a datapack). Once assigned, its kingdom stays saved even across server restarts or datapack reloads unless an operator reassigns or unlocks it.

| Kingdom | ID | Banner Color | Theme & Petition Honor | Default Biomes & Structure Styles | Sample Settlement Names |
| --- | --- | --- | --- | --- | --- |
| **Serenum** *(Fallback)* | `mcakingdoms:serenum` | `#E6C65C` (Gold) | Open-bell heartland · `open_bell` | Plains, Sunflower Plains, Meadow (`minecraft:plains`) | Bellmeadow, Fairmere, Dawnfield, Sunvale, Whitebridge, Crownmead |
| **Lunari** | `mcakingdoms:lunari` | `#9DB7D6` (Pale Blue) | Moon & winter scholarship · `winter_record` | Snowy Plains, Ice Spikes, Snowy Slopes, Frozen/Jagged Peaks, Grove (`minecraft:snowy`) | Moonwatch, Silvermere, Frosthollow, Starrest, Palehaven, Rimeford |
| **Madera** | `mcakingdoms:madera` | `#C9793E` (Copper/Amber) | Living craft · `living_craft` | Savanna, Savanna Plateau (`minecraft:savanna`) | Sunwood, Amberbough, Redleaf, Coppergrove, Warmshade, Goldenbark |
| **Anemosia** | `mcakingdoms:anemosia` | `#D9AE65` (Warm Sand) | Roads without walls · `open_road` | Desert, Badlands, Wooded Badlands, Eroded Badlands, Windswept Savanna (`minecraft:desert`) | Zephyrgate, Dustwell, Dunewatch, Windrest, Skyreach, Sandwatch |
| **Yew** | `mcakingdoms:yew` | `#315D3A` (Forest Green) | Greenwood compact · `greenwood` | Taiga, Old Growth Pine/Spruce Taiga, Dark Forest, Forest, Flower Forest, Birch Forest, Old Growth Birch Forest (`minecraft:taiga`) | Yewholt, Elderbough, Mossford, Greenwarden, Thornwatch, Ravenholt |
| **Shimaguni** | `mcakingdoms:shimaguni` | `#C85A54` (Crimson) | Island Covenant & Tide Archive · `tide_archive` | Jungle, Sparse Jungle, Bamboo Jungle (`minecraft:jungle`); also ocean/beach/mushroom modded styles | Tidehaven, Reedharbour, Moonquay, Lantern Bay, Saltgrove *(Akatsura reserved)* |

> [!NOTE]
> **Shimaguni & Akatsura:** Following the Island Covenant and Tide Archive traditions, `Akatsura` is intentionally kept in Shimaguni's `reserved` name pool so an operator or ruler can name a deliberate capital there without random village generation taking it first.

### How Assignment Priority Works

When evaluating a brand-new settlement, rules are checked in this order:
1. Explicit assignment (`explicitKingdom`, such as manual assignment or addon API).
2. Registered custom `KingdomResolver`s in registration order.
3. **Territory policy (`territory.mode` in `config/mcakingdoms-common.toml`):**
   - **`HOMELANDS` *(default)*:** Uses the world's saved `Homelands` layout at the settlement's stable placement point (the start-chunk center `(16 × cx + 8, 16 × cz + 8)` for generated villages, or normalized anchor otherwise), returning `AssignmentSource.HOMELAND` while keeping already-loaded terrain metadata intact.
   - **`BIOME` *(opt-in)*:** Evaluates ordinary biome rules (exact biome IDs beat `#biome` tags; higher rule `priority` wins across sampled points), structure style rules (`minecraft:desert`, `ctov:...`, etc.), environmental biome rules, and finally the single `fallback` kingdom (`mcakingdoms:serenum`).

### Connected Homelands (`0.5.2`)

With **Connected Homelands** (`territory.mode = "HOMELANDS"`), each kingdom in the frozen roster owns **one continuous, smoothly warped homeland region per dimension**. Walking from forest through a sandstone patch inside Yew keeps new villages Yewish until you cross the frontier border into another kingdom's homeland. Open **Kingdom Hub (`K`) › Homelands** (or run `/kingdoms territory here`) to view regional borders and authorized towns without revealing undiscovered settlements or loading chunks.

![Homelands world map visualizing claimed kingdom provinces, roads, and neighboring realms](/screenshots/docs/mca-kingdoms/homelands-strategic-map.webp "Survey territory borders, road networks, and neighboring factions on the Homelands Map.")

Keep these **four layers** distinct in code and play:

| Question | Source of truth | Example at an occupied border town |
| --- | --- | --- |
| **Which homeland covers this coordinate?** | Pure regional lookup at `(X, Z)` | Yew |
| **Which culture does this town belong to?** | Saved settlement `kingdomId` | Lunari *(by operator assignment)* |
| **Who governs it?** | Government / Polity / Realm APIs | Independent local council |
| **Who holds it now?** | Control & occupation state visible to the viewer | Madera *(if known)* |

Regional lines grant no office, civic residence, land claim, tax, block protection, settlement discovery, hostility, or military authority (and optional read-only **Warring Nations** chunk-claim overlaps on NeoForge `1.21.1` or **Valarian Conquest** strongholds remain external context rather than rewriting cultural homelands). Optional [Living Realms enrollment](LIVING_REALMS.md) and [Native Warfare](NATIVE_WARFARE.md) keep independent councils separate; in the Full edition, new campaigns wanting all towns of a culture grouped under one realm automatically can still set `startup.politicalStart = "LEGACY_KINGDOMS"` in `config/mcakingdoms-realms-common.toml` before world start (existing governments and seeded realms always take precedence).

> [!IMPORTANT]
> **Upgrading an existing world & opting into `BIOME` mode:** Upgrading to `0.5.2+` / `0.7.0` **never rewrites existing settlements**. Older worlds retain every saved `kingdomId` while writing the initial `Homelands` profile (`Schema 2` in `mcakingdoms_settlements.dat`) on first `HOMELANDS` start. Operators can review proposed updates read-only via `/kingdoms territory review [page]` and selectively apply them, or keep classic biome assignment by setting `territory.mode = "BIOME"` in `config/mcakingdoms-common.toml` before startup (worlds that have never created a homeland profile keep `Schema 1`). Always back up the stopped world and `config/` together before layout or reclassification changes; mode switches and layout replacements never undo prior reassignments.

## Personal Discovery and Entry Titles

Discovery is stored **per player** (`world/data/mcakingdoms_knowledge.dat`). You do not automatically see every settlement on the server in your Village Ledger:
- **Walking into a settlement** (or opening your Village Ledger while inside one) records it as discovered and shows an entry title banner with its name, kingdom, and heraldic sigil.
- **Using a Waystone** inside a settlement can also record discovery (`compat.waystones.discoverSettlementOnUse`, on by default).
- **Guild introductions** privately reveal the coordinates of one neighboring chapter without revealing the whole map.
- By default, entry titles appear once per settlement (`firstVisitOnly = true`). You can switch this in **Kingdom Hub → Settings → Arrival** to show on every entry, only when the kingdom changes, or never.

## Civic Residence and Origins

MCA: Kingdoms tracks two civic identity fields separately from MCA Reborn's personal names, relationships, homes, genetics, and dialogue:
- **Origin:** The first settlement a person was ever recorded living in (or where an MCA baby is born inside a recognized settlement). Origin never changes when someone moves later.
- **Civic Residence:** Where a player or NPC currently belongs civically.

### Registering Your Own Civic Residence

1. **Sleep in a bed** inside the settlement so it becomes your Minecraft respawn point. (A spawn point set with `/spawnpoint` does **not** qualify.)
2. **Stand inside that same settlement** while the bed's chunk is loaded and the bed is still intact.
3. Press `K` and run **Register my residence** (or `/kingdoms residence register`).
   - If you already have a residence and want to change it, sleep in a bed in the new settlement and use **Move my residence** (or `/kingdoms residence move`).
   - Use **Check my residence** (or `/kingdoms residence status`) anytime to inspect what evidence the server sees.

**Rules & Limits:**
- Moving residence waits for `civicIdentity.residenceMoveCooldown` (`24,000` overworld game ticks = 1 Minecraft day by default; `0` disables the wait). Your very first registration has no cooldown. Operators can bypass their own wait with `/kingdoms residence move now`.
- Registering a residence is **not** a land claim: it grants no block protection, office, guild membership, or NPC home. Visiting, sleeping, or trading alone never changes your residence.
- **Living Realms tax link:** On servers running Living Realms taxation, registering your residence inside an enrolled realm also registers you as a resident taxpayer; the review screen displays the exact rate and period before you confirm.
- For **NPCs**, MCA Reborn's home data (or Townstead's) provides positive residence evidence every `200` ticks (`civicIdentity.evidenceInterval`), and MCA personal data is never overwritten.
