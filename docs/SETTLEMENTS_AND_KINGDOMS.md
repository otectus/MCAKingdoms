# Settlements and Kingdoms

At the heart of MCA: Kingdoms is **durable civic identity**. Once a settlement is recognized, its name, UUID, slug, bounds, cultural kingdom, and historical aliases are saved to disk rather than recalculated from nearby terrain every time you visit.

## How Settlement Recognition Works

MCA: Kingdoms inspects loaded chunks without ever force-loading unloaded terrain (`settlementDiscovery.chunkScansPerTick`, default `2` chunks per tick). Settlements are recognized in three ways:

1. **Generated Village Structures (Primary)**
   - Structures matching `#minecraft:village` (plus `#mcakingdoms:settlement_structures` when enabled, covering modded village packs like Towns and Towers, ChoiceTheorem's Overhauled Village, Moog's, and Improved Village Placement).
   - One generated village equals **one settlement**. Its identity is anchored to the village's structure start, extending `structureMergeMargin` (`48` blocks by default) beyond the structure bounding box.
   - If multiple fragments or POI clusters inside one village footprint were created earlier, automatic reconciliation merges them into the structure-start record, preserving all old names as searchable aliases.
2. **Player-Built & Point-of-Interest (POI) Clusters**
   - Outside generated villages, the scanner checks loaded chunks within `poiSearchRadius` (`48` blocks) for clusters of village POIs (beds, bells, and villager workstations) spaced horizontally within `poiLinkDistance` (`40` blocks).
   - By default, a cluster requires at least **5** POIs (`poiMinimumCount`), **at least one bed or bell** (`poiRequireHomeOrMeeting = true`), and a mean elevation no more than 24 blocks below the surface (`poiSurfaceOnly = true`).
   - Placing or breaking a bed, bell, or workstation queues a local rescan automatically. You can also press `K` and run **Look for a settlement around me** (30-second cooldown per player) to check how many POIs are detected nearby.
3. **Manual Registration (Operators)**
   - Operators can register a settlement anywhere with **Register a settlement here** in Kingdom Tasks or `/kingdoms village create [radius] [name]` (radius `16`–`512` blocks, default `64`). If run inside an existing recognized village, it joins that village instead of creating a duplicate.

Observation and merges never grow a single settlement beyond `8 × defaultSettlementRadius` (`512` blocks by default) or `16,384` blocks on any axis (`SettlementBounds.MAX_SPAN`).

## The 6 Cultural Kingdoms

When a settlement is first discovered, it is assigned to one of six built-in cultural kingdoms (or any custom kingdom added by a datapack). Once assigned, its kingdom stays saved even across server restarts or datapack reloads unless an operator reassigns or unlocks it.

| Kingdom | ID | Banner Color | Theme & Petition Honor | Default Biomes & Structure Styles | Sample Settlement Names |
| --- | --- | --- | --- | --- | --- |
| **Serenum** *(Fallback)* | `mcakingdoms:serenum` | `#E6C65C` (Gold) | Open-bell heartland · `open_bell` | Plains, Sunflower Plains, Meadow (`minecraft:plains`) | Bellmeadow, Fairmere, Dawnfield, Sunvale, Whitebridge, Crownmead |
| **Lunari** | `mcakingdoms:lunari` | `#9DB7D6` (Pale Blue) | Moon & winter scholarship · `winter_record` | Snowy Plains, Ice Spikes, Snowy Slopes, Frozen/Jagged Peaks, Grove (`minecraft:snowy`) | Moonwatch, Silvermere, Frosthollow, Starrest, Palehaven, Rimeford |
| **Madera** | `mcakingdoms:madera` | `#C9793E` (Copper/Amber) | Living craft · `living_craft` | Savanna, Savanna Plateau (`minecraft:savanna`) | Sunwood, Amberbough, Redleaf, Coppergrove, Warmshade, Goldenbark |
| **Anemosia** | `mcakingdoms:anemosia` | `#D9AE65` (Warm Sand) | Roads without walls · `open_road` | Desert, Badlands, Wooded Badlands, Eroded Badlands, Windswept Savanna (`minecraft:desert`) | Windgate, Sandwatch, Sunreach, Duneford, Copperwall, Oasis Rest |
| **Yew** | `mcakingdoms:yew` | `#315D3A` (Forest Green) | Greenwood compact · `greenwood` | Taiga, Old Growth Pine/Spruce Taiga, Dark Forest, Forest, Flower Forest, Birch Forest (`minecraft:taiga`) | Yewholt, Elderbough, Mossford, Greenwarden, Thornwatch, Ravenholt |
| **Shimaguni** | `mcakingdoms:shimaguni` | `#C85A54` (Crimson) | Island Covenant & Tide Archive · `tide_archive` | Jungle, Sparse Jungle, Bamboo Jungle (`minecraft:jungle`); also ocean/beach/mushroom modded styles | Tidehaven, Reedharbour, Moonquay, Lantern Bay, Saltgrove *(Akatsura reserved)* |

> [!NOTE]
> **Shimaguni & Akatsura:** Following the Island Covenant and Tide Archive traditions, `Akatsura` is intentionally kept in Shimaguni's `reserved` name pool so an operator or ruler can name a deliberate capital there without random village generation taking it first.

### How Assignment Priority Works

When evaluating a brand-new settlement, rules are checked in this order:
1. Explicit assignment (manual registration or addon API).
2. Ordinary biome rules (exact biome IDs beat `#biome` tags; higher rule `priority` wins across sampled points).
3. Structure style rules (`minecraft:desert`, `ctov:...`, `towns_and_towers:...`, etc.) and kingdom `style_hints`.
4. Environmental biome rules (marked `"environmental": true`).
5. The single `fallback` kingdom (`mcakingdoms:serenum` by default).

### Cultural Kingdom vs. Government vs. Military Control

Three separate layers describe a settlement—never confuse them:
- **Cultural Kingdom:** Who the settlement's people are culturally (set at discovery; shown on banners and in the Village Ledger). Conquest does **not** change it.
- **Government:** Whether that kingdom has an organized political council, leader, treaties, and laws (founded explicitly; optional).
- **Military Control:** Who physically holds the settlement's claim in Standalone Native Warfare (`0.5.1`, Forge `1.20.1` & NeoForge `1.21.1`), Recruits, or Living Realms right now. An occupied town keeps its cultural kingdom (`originalKingdomId`) and family ties even while occupied (see [Standalone Native Warfare](NATIVE_WARFARE.md)).

## Personal Discovery and Entry Titles

Discovery is stored **per player** (`world/data/mcakingdoms_knowledge.dat`). You do not automatically see every settlement on the server in your Village Ledger:
- **Walking into a settlement** (or opening your Village Ledger while inside one) records it as discovered and shows an entry title banner with its name, kingdom, and heraldic sigil.
- **Using a Waystone** inside a settlement can also record discovery (`compat.waystones.discoverSettlementOnUse`, on by default).
- **Guild introductions** privately reveal the coordinates of one neighboring chapter without revealing the whole map.
- By default, entry titles appear once per settlement (`firstVisitOnly = true`). You can switch this in **Kingdom Tasks → Settings** to show on every visit, only when crossing into a different kingdom, or never.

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
