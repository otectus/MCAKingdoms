# MCA: Kingdoms

Give every village in your world a permanent name, a homeland, and a place in history.

MCA: Kingdoms recognizes villages as you explore, assigns each one a lasting identity and kingdom, and keeps that record intact across restarts and modpack updates. By default, each kingdom claims a continuous regional homeland so nearby villages across mixed biomes feel connected rather than scattered. If you prefer classic biome-based borders, servers can switch to that mode in the config.

The core mod focuses on village identity, civic life, and optional warfare. On top of that foundation, you can turn on deeper layers like politics, conversational governance, guilds, settlement development, and Living Realms depending on the kind of world you want to play.

## Getting Started & Online Documentation

**Full searchable web guide:** https://otectus.com/docs?project=mca-kingdoms (you do not need to keep opening the in-game book to look up commands, permissions, or companion compatibility).

**Which file should I download?** Install **exactly one** runtime jar on both client and server:
- The **normal main file** (`mcakingdoms-<version>.jar`) is the **Full Edition** (Settlements, Politics, Conversational Governance, Heraldry, Guilds, Standalone Native Warfare, and Living Realms).
- The `-standalone.jar` file omits Living Realms while keeping everything else, including Standalone Native Warfare.
- **Never install `-api.jar` or `-sources.jar` in your `mods/` folder**—those are strictly for mod developers.

1. Walk into a village. The first time you arrive, a quiet title announces its name and kingdom. Settlements are detected from generated village structures as well as clusters of beds, bells, and workstations in loaded chunks.
2. Press K (rebindable in Controls) to open the Kingdom Hub. From here you can view the Homelands map, register your residence after sleeping in a village bed, check local jobs and guilds, browse discovered settlements, and see which optional features your server has enabled.
3. Press V (or use a crafted Field Journal or War Horn) to open Field Command for tactical orders and the War Room.
4. Craft the two in-game books whenever you want a reference:
   - Book of Kingdoms: one book and one paper in any crafting grid. Explains every system in the mod and shows live crafting recipes synced from your server.
   - Village Ledger: three paper across the top row, paper-book-paper in the middle row, and a compass in the bottom center. Keeps a record of every settlement you have discovered, sorted by kingdom.

## What the Mod Adds

### Settlements and Homelands
- Six default kingdoms with their own name pools, colors, heraldry, and cultural styles.
- Persistent village names, kingdom membership, regional homelands, and personal discovery records.
- Civic residence registration tied to your bed respawn point, with a cooldown on relocating. It acts as a civic record rather than a land claim.
- Craftable kingdom banners, heraldic shields, court noticeboards, a seal press, and official charters that stay valid only while the record behind them holds.
- Optional settlement development (off by default) where players fund public works with real item deliveries on surveyed plots, with no currency or taxes required.

### Politics, Courts, and Dynasties
- Independent town councils, kingdom governments, and ceremonial titles tailored to each kingdom, including settlement-scoped local offices (Registrar, Reeve of Works, and Speaker for the Commons) alongside kingdom-wide council posts.
- Consent-based staffing: inviting another player to office sends a private multi-day offer they can accept or decline online or offline through any adult resident or their Journal. Incumbents can be replaced or transferred between posts cleanly without leaving a gap, and players can resign from non-crown posts anytime.
- Public concerns grounded in real village shortages, unrest, or stalled projects, private nonbinding diplomatic drafts, expiring local errands, and optional civilian NPC responses to diplomatic recognition and peaceful accords.
- Succession laws, claims, legitimacy, memorials, mourning, and survival-friendly council/election interregnum recovery. Newly founded governments default to **Designated heir, then lineage** (`dynasty.defaultLaw`, configurable to manual-only or custom laws, while existing saved governments keep their saved law).
- Optional political notices and office badges above public office holders, toggled per player. Villager names and skins are never altered.
- One-time steward briefings when you become a ruler or regent, delivered in person by an NPC steward, by council letter, or kept quiet in your journal depending on your settings.
- Full conversational governance when paired with MCA: Conversations: appoint and replace officials, browse your discovered settlements, handle public concerns, diplomacy, taxes, justice, defence, discretion-gated covert work, and paid jobs directly in villager dialogue without opening menus. Everything stays equally playable through Kingdom Hub, the Journal, and commands if MCA: Conversations is not installed.

### Native Warfare
- Works completely on its own without needing an army or economy mod.
- Recruit and field native soldier companies (including leased MCA adults and generated soldiers with individual faces) across nine roles, layered uniforms, and three equipment tiers.
- Five craftable military site blocks (Command Standard, Muster Post, Supply Depot, Field Camp, and Field Barricade), plus the Field Journal, War Horn, and positional battlefield audio.
- Multi-stage sieges with temporary, reversible fieldworks that never overwrite player builds. Combat defaults to non-lethal wounds first and protects offline defenders and non-combatants.
- A streamlined 5-tab War Room (`Situation`, `Map`, `Forces`, `Diplomacy`, and `History`) with a fog-of-war Campaign Map, force and logistics management, role-ordered actions, and chronicle history, paired with the Field Command wheel and minimal HUD.
- Four built-in server presets: Peaceful, Witnessed, Living World, and Frontier.

### Living Realms (Full Edition)
- Autonomous rulers who run their towns and kingdoms, make their own decisions, and explain why, alongside full staffing for all eleven court roles (including Treasurer, Clerk, Steward, Collector, Magistrate, Warden, Master Builder, Quartermaster, Marshal, Envoy, and Spymaster) and direct petition review for player-led realms.
- A physical economy built around farms, groves, quarries, mines, storehouses, strongboxes, market stalls, and caravans.
- Separate treasuries per settlement so neighboring towns never mix or drain each other's funds.
- Published taxes for registered residents and market stalls, complete with appeals, installments, and autopay.
- Vassal charters, armies, uprisings, and discretion-gated covert operations.
- Major events and battles wait until an affiliated player is nearby before starting, and villagers never die of hunger or thirst from supply shortages.

## Minecraft Comes Alive Reborn

MCA Reborn is not required. MCA: Kingdoms runs cleanly on its own if you are playing with vanilla villagers or other village mods.

When MCA Reborn is installed, the two mods work together without stepping on each other:
- Recognizes MCA villages and keeps village names in sync both ways while respecting renames made in either mod.
- Reads MCA family trees for dynasty succession and records civic origin and residence from villager homes.
- Reflects Kingdoms offices and regencies on linked MCA Blueprint screens without changing MCA's own global rank rules.
- Stores civic identity separately, so it never overwrites a villager's personal name, family, home, genetics, personality, dialogue state, or relationships.

## Optional Mod Compatibility

All companion integrations are optional and fall back cleanly when a mod is not installed. Server owners can check live integration status anytime in-game through Server Health.

- Townstead: reads villager needs, feeds hungry villagers from realm stores, and pauses schedules while villagers are on realm duty.
- Recruits and Recruits: Living Villages: supports lending soldiers to realm armies, governor hiring, and shared village and war handling.
- Villager Workers: lets your own workers run realm production chains.
- MCA Quests, MCA Reputation, MCA: Crime, and MCA Conversations: adds guild jobs, realm delivery quests, standing sync, paid workshop jobs, tax enforcement, and full face-to-face conversational governance, petitions, audiences, and ambient village awareness.
- MCA Capitals: respects Capitals crown governance where a kingdom's village is a Capitals capital, while keeping civic offices, agreements, and guilds active here.
- Custom Trade Currency and Numismatic Overhaul: uses their coins for realm treasuries, including direct spending and deposits with Numismatic purses.
- Waystones: supports automatic settlement naming, optional rename syncing, and travel rules for contested settlements.
- Millénaire, MineColonies, and Valarian Conquest: displays Millénaire villages, MineColonies colonies, and Valarian Conquest strongholds/outposts (via curated datapack faction mappings) in the Village Ledger without duplicating native claims or modifying external mobs/AI.
- Warring Nations (NeoForge 1.21.1, optional): strictly read-only public-API context showing player nation claim overlaps and public war status alongside MCA settlements without annexing villages, duplicating claims/wars, or writing to FTB Teams/Chunks.
- Map mods: shows discovered settlements in JourneyMap, Xaero's, Map Atlases, and Antique Atlas.

## For Server Owners and Modpack Authors

- Datapack driven: customize kingdoms, name pools, biome and structure rules, politics, guilds, realms, and warfare definitions without rebuilding the mod.
- Safe reloads: reloading definitions reports which domains were accepted or rejected, keeping previous working definitions intact if a pack has an error. Existing settlements always keep their saved identities.
- Built-in diagnostics & audited admin tools: use `/kingdoms help` for settlement management, companion checks, performance profiling, and health reports. Server operators have `/kingdoms admin` (inspect, claim, release, batch transfer, offline-player/UUID sovereign transfers, persisted overrides, and safe native rollback) plus 3-command MCA Capitals diagnostics (`/kingdoms village here`, `/kingdoms realm here`, `/kingdoms capitals report`).
- Optional World Evolution & Drama stay opt-in by default; operators can toggle ordinary evolution and dramatic world events independently anytime with `/kingdoms evolution configure <enabled> <drama>` (for example, `/kingdoms evolution configure true true`; `/kingdoms-evolution configure true true` also works).
- Addon support: a public API is available for mods that want settlement lookups, civic identity, realms hooks, or warfare events without depending on MCA.
- Languages: English, Brazilian Portuguese, Spanish, and Simplified Chinese.

MCA: Kingdoms is All Rights Reserved.
