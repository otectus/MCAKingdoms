# MCA: Kingdoms

Give every village a lasting place in the world.

MCA: Kingdoms recognizes settlements, assigns each one a permanent name and kingdom, and keeps that identity stable across restarts and datapack changes. Villages become part of Serenum, Lunari, Madera, Anemosia, Yew, or Shimaguni according to their biome and structure style when first discovered.

## Getting started

1. Put the main MCA: Kingdoms jar in the `mods` folder on both the client and the server. MCA Reborn is optional. The API and sources jars are development artifacts and are not installed.
2. Press the **Kingdom Tasks key — K by default** (rebind it under Controls, in the MCA: Kingdoms category).
3. Walk into a village: the first time, a title names it and its kingdom.
4. In Kingdom Tasks, open **Getting started** and choose **Read this settlement**. **Your known settlements** and **Read a kingdom** are the other first steps; **What is available here?** shows which optional features the server enables.
5. Craft the books when you want them:
   - **Book of Kingdoms** — one book and one paper, shapeless. It explains every system, and its topics open the matching tasks.
   - **Village Ledger** — paper across the top row; paper, book, paper in the middle row; a compass in the bottom middle. It lists the settlements you have discovered, by kingdom.

If Read this settlement finds nothing yet, walk further into the village and try again: settlements are recognized from village structures and from clusters of beds, bells and workstations in loaded chunks.

## Features

- Kingdom Tasks: search what you want to do in your own language, choose people and places by name, and review every change before applying it
- Persistent settlement names, kingdom membership, territory, and discovery records
- Register your own civic residence: the server checks that your bed-set respawn point is in the settlement and that you are there, and a cooldown applies to moves. It is a civic record, not a land claim.
- Optional political notices for foundings, accessions, vacancies and memorials, turned on per player, plus office badges above public office holders. Names and skins are never changed.
- Six kingdoms with distinct name pools, biome rules, colors, and heraldry
- Dynasty and court: laws of succession read from MCA family trees (every government starts with Manual only, which changes nothing), ceremonial ranks in each kingdom's own style, claims, legitimacy, memorials and mourning
- Kingdom banners, heraldic shields, court noticeboards, a seal press and charters that are official only while the record they prove holds
- Optional settlement development (off by default): public works funded with real deliveries, small works built safely on surveyed plots, and an abstract goods ledger; no currency and no tax
- Automatic detection of village structures and village point-of-interest clusters
- The Book of Kingdoms guide and the Village Ledger, with kingdom filters and detail pages
- Configurable settlement-entry titles and heraldry
- Operator tools: Server health, reload reports that name rejected definitions, village reconciliation, and `/kingdoms help`
- Datapack-defined kingdoms, names, biome and structure rules, politics, guilds and world content
- Public API for addons
- Optional Minecraft Comes Alive Reborn integration
- English, Spanish and Simplified Chinese

The core is durable village and civic identity. Kingdom standing, governments, guilds, warfare, world sites and an evolving world are optional layers built on it. Each depends on server settings and, for some, companion mods; the in-game Book of Kingdoms and **What is available here?** explain what applies on your server.

## Requirements

- Minecraft 1.20.1
- Forge 47.x (built with Forge 47.4.23)
- Java 17
- Required on both client and server

## Minecraft Comes Alive Reborn

MCA Reborn is optional. MCA: Kingdoms works as a standalone settlement system when MCA is absent.

The optional dependency metadata accepts MCA Reborn `7.6` and later. Runtime validation used MCA Reborn `7.6.26+1.20.1`, `7.7.1-beta.5+1.20.1`, `7.7.1-beta.6+1.20.1`, and `7.7.2+1.20.1` (with Architectury API `9.2.14` when required by older MCA builds); newer 7.x builds are capability-probed and fail closed per capability. With MCA, MCA: Kingdoms recognizes MCA villages and records an MCA villager's civic origin and residence from positive home evidence.

MCA: Kingdoms civic identity is stored separately from MCA identity. The integration does not overwrite a villager's personal name, family relationships, home, genetics, personality, dialogue state, or relationship values. A resident can remain the same MCA character while their settlement is renamed or administered through MCA: Kingdoms.

## Other companions

All optional:

- Townstead `0.7.6`, `0.8.0` or `0.8.1` (validated, open upper bound). With 0.8.x, realms read its villagers' needs, feed the hungry from their stores and pause its schedules for villagers on realm duty.
- Recruits `1.15.2` for military actions and for lending soldiers to realm armies; Recruits `1.16` adds a Governor that hires and is funded for the realm. Other Recruits versions run with these integrations unavailable.
- Villager Workers `2.1.x` to run realm production with your own workers.
- MCA Quests `1.6.5+` for guild jobs and commissions; `1.9.1+` (`1.9.2` supported) puts realm jobs in your quest journal. Paid workshop jobs also need a Quests build with the MCA: Kingdoms institutional contract; Server health shows whether yours has it.
- MCA Reputation `0.6.1+` (`0.6.5` supported) for live standing synchronization.
- MCA: Crime for paid workshop jobs; `0.8.2+` (`0.9.0` supported) lets its guards arrest for unpaid realm taxes.
- MCA Conversations for kingdom-gated topics; `1.8.4+` (`1.8.6` supported) adds petitions, audiences, favours and realm work in conversation.
- Custom Trade Currency `0.8.1` for realm treasuries in its coins.
- Numismatic Overhaul Reforged Again `2.0.1+` (or `2.0.2+`) for realm treasuries in its gold, silver and bronze coins **and** per-player Numismatic purses with automatic coin scaling.

The README's compatibility table separates the accepted range, the validated jar and the public source. With MCA Capitals installed, each kingdom whose village is a governing Capitals capital has its crown governed by Capitals, while its civic offices, agreements and guilds continue here; Capitals is only read.

## For modpack authors

All geography and naming definitions are datapack resources. Packs can add or replace kingdom definitions, name pools, biome and biome-tag rules, structure-style rules, political definitions, guild rules and world content without rebuilding the mod. A reload reports each definition domain as accepted or rejected, and a rejected domain keeps its previous definitions. Existing settlements retain their saved identities after a reload unless an operator explicitly changes them. Peaceful and warfare configuration presets are included in the documentation.

The release also includes a classes-only API artifact for addons that need settlement lookup, civic identity, context values, extension registrations, or lifecycle events without depending on MCA classes.

MCA: Kingdoms is All Rights Reserved.

## New in 0.4.0: Living Realms

- Independent towns and established kingdoms with rulers who decide for themselves, and tell you why.
- A physical economy: farms, groves, quarries and mines worked by villagers, storehouses, market stalls and caravans.
- Published taxes for registered residents and stalls, with appeals, installments, autopay and gradual, lawful collection.
- Vassal charters with tribute and protection, armies of real villagers, uprisings, and covert operations.
- Battles and other major events start only when a player of one side is near, and then see their result through.
- Villagers never die of hunger or thirst from shortages.
- Works with Recruits, Villager Workers, MCA Quests, MCA: Crime, MCA Conversations, Townstead, Custom Trade Currency, and Numismatic Overhaul when they are installed, and without them when they are not.

## New in 0.4.2

- Open lower-bound companion compatibility for newer MCA companion updates (MCA Quests `1.9.2`, MCA: Crime `0.9.0`, MCA Conversations `1.8.6`, MCA Reputation `0.6.5`) and broadened Runic progression probes.
- Direct **Numismatic Overhaul purse** spending and deposits (with automatic bronze/silver/gold scaling across taxes, bail, markets, strongboxes, and seizures, plus the *Fund strongbox or treasury from purse* task).
- Full modded pack support: `MCACorpses` villager revival, `MCAMobCompatibility` / `FakePlayer` filtering, double chests & `Sophisticated Storage` (`Lootr` & `Locks Reforged` safely skipped), safe placement checks, underground/Nether/End resource scans, and expanded biome/village/workstation datapacks (`Regions Unexplored`, `Traverse`, `Ars Nouveau`, `JNE`, `Deeper and Darker`, `Lio's Outlandish Villages`, `More Villagers`, `VillagersPlus`).
- Reliability & UI fixes across background saving, tax reopen windows, settlement merges, war casualties, politics/dynasty/protection checks, Kingdom Tasks choice prompts, and the Village Ledger.

