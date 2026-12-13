# Getting Started

MCA: Kingdoms gives villages a lasting name, a cultural kingdom, and a place in the world. It automatically recognizes generated villages and player-built settlements, tracks what each player has discovered, and layers optional civic life, governance, dynasty, heraldry, guilds, warfare, and **Living Realms** on top.

You never have to rule a kingdom, join a guild, or fight a war to enjoy the mod—every political and military system is optional and follows your server's settings.

## Requirements

On **Forge `1.20.1`**, install either `mcakingdoms-0.5.0.jar` (Full edition: Core, Living Realms, and Standalone Native Warfare) or `mcakingdoms-0.5.0-standalone.jar` (Standalone Native Warfare without Living Realms) in `mods/` on **both the client and the server**. On **NeoForge `1.21.1`**, install `mcakingdoms-0.4.2.jar` on both sides. (The `-api.jar` and `-sources.jar` release files are for developers only and do not belong in `mods/`.)

| Requirement | Version | Side | Notes |
| --- | --- | --- | --- |
| Minecraft | `1.20.1` (Forge) or `1.21.1` (NeoForge) | Both | Required |
| Mod Loader | **Forge `47.x`** (built with `47.4.23`) or **NeoForge `21.1.x`** | Both | Forge `1.20.1` runs `0.5.0` (with Standalone Native Warfare); NeoForge `1.21.1` currently runs `0.4.2` |
| Java | `17` (`1.20.1` Forge) / `21` (`1.21.1` NeoForge) | Both | Required |
| MCA: Kingdoms (`mcakingdoms`) | `0.5.0` (`1.20.1` Forge) / `0.4.2` (`1.21.1` NeoForge) | Both | Must match on client and server |
| MCA Reborn (`mca`) | `[7.6,)` (`1.20.1`) / `[7.7.13,8)` (`1.21.1`, optional) | Both | Standalone works without it; adds village/home/family reading (install Architectury `9.2.14` on `1.20.1` if required by your MCA build) |
| Optional companions | Various (see [Compatibility](COMPATIBILITY.md)) | Usually both | Townstead, MCA Capitals, Waystones, Recruits, Recruits: Living Villages, Villager Workers, MCA Quests, MCA Reputation, MCA: Crime, MCA Conversations, Custom Trade Currency, Numismatic Overhaul Reforged Again, Millénaire, MineColonies, JourneyMap, Xaero's, Map Atlases, Antique Atlas 4 |

## Controls and Keybinds

- **`K` (default)** — Open **Kingdom Tasks**, the main interactive menu for reading settlements, registering your residence, managing guilds, governing realms, and checking server availability. Rebind it under **Options → Controls → Key Binds** in the **MCA: Kingdoms** category.
- **`V` (default, Forge `1.20.1` `0.5.0+`)** — Open **Field Command** (`key.mcakingdoms.field_command`, in the **MCA: Kingdoms** category) to issue tactical orders and formations to your active companies or open **War Room V2**. *(You can also craft a **Field Journal** or **War Horn**; see [Standalone Native Warfare](NATIVE_WARFARE.md).)*
- **Inside menus** (`Kingdom Tasks`, `Book of Kingdoms`, `Village Ledger`, `War Room`):
  - **`Ctrl + F`** — Focus the search bar or current text input.
  - **`Alt + Left`** — Go back to the previous topic in the Book of Kingdoms.
  - **`Tab` / `Enter` / `Space`** — Navigate links and buttons cleanly (full narrator support included).
  - **Arrow keys / `Page Up` / `Page Down` / `Home` / `End`** — Scroll pages and lists.

## First 10 Minutes Walkthrough

1. **Join your world.** On your first login, a chat notice reminds you of your Kingdom Tasks key (`K`), and you receive the **Kingdoms Await** welcome advancement.
2. **Walk into a village.** The first time you enter a recognized settlement, an on-screen title announces its permanent name, cultural kingdom, and heraldic emblem. The settlement is automatically added to your personal discovery list.
3. **Press `K` to open Kingdom Tasks.** The start view shows where you are standing, up to three suggested next steps, your recent and favourite tasks, and **What is available here?** (which lists which optional features and companion mods are active on your server).
4. **Inspect where you are.** Open **Getting started** in Kingdom Tasks and run **Read this settlement** (or browse **Your known settlements** and **Read a kingdom**). If you built your own village and it has not been recognized yet, make sure it has at least 5 village points of interest (beds, bells, or workstations, including at least one bed or bell) near the surface, then run **Look for a settlement around me**.
5. **Craft your two guide and reference books:**
   - **Book of Kingdoms** *(shapeless: 1 Book + 1 Paper)* — An in-game illustrated manual covering every system. Topics link straight into the matching Kingdom Tasks.

     ```text
     Book   Paper
     ```

   - **Village Ledger** *(shaped)* — Lists every settlement you have discovered (plus any public ones), searchable and filterable by kingdom, with links to each settlement's Kingdom, Guilds, Living Realms, and War Room pages.

     ```text
     Paper   Paper     Paper
     Paper   Book      Paper
             Compass
     ```

   Both recipes unlock automatically in your vanilla Recipe Book as soon as you hold a Book (or a Compass for the Ledger).
6. **Register your civic residence.** Sleep in a bed inside a village to set your respawn point there, stand inside the settlement, press `K`, and run **Register my residence**. Your civic residence records where you belong for founding a government or voting—it is a civic record, **not** a land claim and never takes control away from villagers or other players. (Note: if Living Realms taxation is enabled on the server, registered residents also join the settlement's tax roll; the review screen shows any dues before you confirm.)
7. **Pick your path.** From here you can:
   - Help the **Lamplighters** guild through quests and chapter services ([Guilds, Warfare, and World Events](GUILDS_AND_EVOLVING_WORLD.md)).
   - Enlist in a local company, plan campaigns in **War Room V2**, and issue field orders with **`V`** on Forge `1.20.1` `0.5.0` ([Standalone Native Warfare](NATIVE_WARFARE.md)).
   - Inspect your town's autonomous ruler, market stalls, storehouses, and jobs with **This realm and settlement** ([Living Realms](LIVING_REALMS.md)).
   - Found a kingdom's first government if resident founding is enabled and the kingdom is unorganized ([Governance and Heraldry](GOVERNANCE_AND_HERALDRY.md)).
