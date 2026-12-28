# MCA: Kingdoms (`0.7.0`) — Getting Started

MCA: Kingdoms gives every village a persistent name, cultural kingdom, and optional town life—without forcing politics, guilds, or warfare onto peaceful worlds.

> [!TIP]
> **Searchable Web Reference:** Browse or search every guide, command, permission table, and troubleshooting walkthrough anytime at **[https://otectus.com/docs?project=mca-kingdoms](https://otectus.com/docs?project=mca-kingdoms)** (also linked in-game via `/kingdoms help`).

---

## Requirements & Downloads

| Requirement | Forge `1.20.1` | NeoForge `1.21.1` | Notes |
| --- | --- | --- | --- |
| **Minecraft** | `1.20.1` | `1.21.1` | Both client and server must match |
| **Mod Loader** | **Forge `47.x`** *(built `47.4.23`)* | **NeoForge `21.1.x`** *(built `21.1.268`)* | Shared `0.7.0` feature parity |
| **Java** | **Java 17** | **Java 21** | Required runtime |
| **MCA: Kingdoms** (`mcakingdoms`) | `0.7.0` | `0.7.0` | Install identical jar on client and server |
| **MCA Reborn** (`mca`, *optional*) | `[7.6,)` *(use `7.7.1-beta.6` when pairing with Capitals `1.3.7`; `7.7.6` otherwise)* | `[7.7,)` *(use `7.7.36-beta.3` when pairing with Capitals `1.3.5`; `7.8.5` otherwise)* | Adds village records, homes, marriages, and family trees |
| **MCA: Conversations** (`mcaconversations`, *optional*) | `2.1.0+` *(`2.1.4+` recommended for `0.7.0` Contract v2)* | `2.1.0+` *(`2.1.4+` recommended for `0.7.0` Contract v2)* | Enables full in-dialogue governance, staffing, and atlas without opening Kingdom Hub |

Choose **exactly one** runtime jar to put in `mods/` on **both the client and the server**:
- **`mcakingdoms-0.7.0.jar` *(Full Edition — normal CurseForge/Modrinth download)*** — Settlements, Politics, Conversational Governance, Heraldry, Guilds, Standalone Native Warfare, Companion Bridges, and **Living Realms** (`9` TOML config files).
- **`mcakingdoms-0.7.0-standalone.jar` *(Standalone Edition)*** — Everything above **except** Living Realms (`8` TOML config files). Safe to switch later without corrupting existing worlds or placed storage blocks.

> [!WARNING]
> **Never place `-api.jar` or `-sources.jar` in your `mods/` folder** and **never install both the Full jar and `-standalone.jar` together**. Those extra jars are strictly for addon developers compiling against MCA: Kingdoms.

---

## Cultural Kingdom vs. Living Realm vs. MCA Capitals Crown

Understanding these three distinct layers prevents almost every governance confusion:

| Layer | What It Represents | Default Behavior | Can Be Changed Independently? |
| --- | --- | --- | --- |
| **Cultural Kingdom** (`Serenum`, `Lunari`, `Madera`, `Anemosia`, `Yew`, `Shimaguni`) | Settlement identity, heraldry, naming pool, and regional homeland geography (`territory.mode = "HOMELANDS"` default; legacy `"BIOME"` rules remain opt-in) | Assigned automatically on discovery; does **not** automatically unite independent towns under one ruler | Yes — changing a town's cultural kingdom never forces unrelated towns of that culture into one realm |
| **Living Realm** *(Full Edition)* | A town's or polity's active civic economy, stores, tax roll, court offices, and building projects (`realm.build`) | Independent per settlement by default (`startup.politicalStart = INDEPENDENT`), or shared when a Kingdoms charter government exists (`LEGACY_KINGDOM`) | Yes — local officials (`BUILD`, `STORE_MANAGE`, `GOVERN`) act strictly within their realm/settlement scope |
| **Crown Sovereign** (Native Charter **or** **MCA Capitals**) | Who holds the throne, succession law, seat, and regency | Native Kingdoms charter/court by default; when **MCA Capitals** has a verified governing capital on that exact village, Capitals owns the crown and Kingdoms mirrors the live Capitals sovereign for local civic/building actions | Capitals owns its own Royal Charter/throne/succession; Kingdoms never edits Capitals saves |

---

## Your Controls

Customize keys anytime under **Options → Controls → Key Binds → MCA: Kingdoms** (or the **Controls…** button in **Kingdom Hub → Getting started** / **Kingdom Hub → Settings → Help**):
- **`K` (default, `key.mcakingdoms.actions`):** **Open Kingdom Hub** — Your bearings card, `Make this my home`, local jobs and guilds, `Village Ledger`, `Homelands`, `Features on this server`, Settings, and all actions.
- **`V` (default, `key.mcakingdoms.field_command`):** **Open Field Command Wheel** — Issue tactical orders and formations to active military companies on **both** Forge `1.20.1` and NeoForge `1.21.1` (active when you enlist or lead soldiers).
- **Unbound by default (`key.mcakingdoms.pinned`):** **Open pinned task** — Reopen whichever Kingdom Hub task you pinned directly.

---

## First 10 Minutes

![Kingdom Hub GUI summarizing realm overview, treasury, diplomacy, villages, and heraldry tabs](/screenshots/docs/mca-kingdoms/kingdom-hub-dashboard.webp "Central Kingdom Hub managing realm treasury, diplomacy, villages, and laws.")

1. **Discover a Village:**
   - Walk into any village. A quiet title banner names the settlement and its cultural kingdom, with a key hint for **Kingdom Hub (`K`)**.
   - Missed the banner or built your own settlement? Press **`K`** and run **Look for a settlement around me** (requires at least `5` village beds, bells, or workstations, including at least `1` bed or bell).
2. **Make It Your Home (Optional):**
   - Sleep in a bed inside the settlement to set your Minecraft spawn point (`Set it as your home?` appears in chat with a clickable shortcut, or press **`K`** and choose **Make this my home**).
   - If the server runs Living Realms taxation, the review screen shows the exact tax rate and schedule **before** you confirm. You can move home later after the configured cooldown.
3. **Find Useful Local Work:**
   - Inside any settlement, press **`K`** to browse paid town delivery jobs (**Browse open local jobs** / **Realm overview**), open **Guilds** to join the **Lamplighters**, or inspect active town projects.
4. **Browse Known Settlements & Craft Portable Books (Optional):**
   - Open **Village Ledger** directly inside **Kingdom Hub (`K`)** (or **Known Settlements** from the **Homelands** map) to search discovered places, check distances, and export map waypoints (JourneyMap / Xaero's).
   - **Book of Kingdoms (`1 Book + 1 Paper`, shapeless):** Illustrated manual with chapter search, server-synced crafting recipes, and buttons that jump directly into matching tasks.
   - **Village Ledger (`5 Paper + 1 Book + 1 Compass`):** Portable quick-open item for **Known Settlements** and quick tabs for Kingdom, Guilds, War Room, and Townstead pages.
5. **Explore Deeper Systems When Ready:**
   - **Governing & staffing face to face in villager dialogue (`0.7.0`):** [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md)
   - **Town life, stores, build-safe gathering & NPC rulers:** [Living Realms](LIVING_REALMS.md)
   - **Governments, charters, heraldry & succession:** [Governance and Heraldry](GOVERNANCE_AND_HERALDRY.md)
   - **Guilds, pacts & world events:** [Guilds, Warfare, and World Events](GUILDS_AND_EVOLVING_WORLD.md)
   - **Armies, 5-tab War Room, `V` Field Command & sieges:** [Standalone Native Warfare](NATIVE_WARFARE.md)

---

## Quick Troubleshooting

- **Missed Kingdom Hub (`K`) on join or unsure what features/rules exist?** Press **`K`** and click **Features on this server** (or open **Settings → Help → Server rules…** / run `/kingdoms rules [topic]`).
- **MCA Capitals Royal Charter / Commissioning Buildings (`realm.build`) Diagnostics (3 commands):** Stand inside the settlement and run:
  1. `/kingdoms village here` — Confirms exact settlement identity, cultural kingdom, and live governance provider/sovereign.
  2. `/kingdoms realm here` — Confirms Living Realms enrollment and active realm ruler/court.
  3. `/kingdoms capitals report` *(OP level 2)* — Shows verified Capitals snapshot status (`OK`/`DEGRADED`/`TRUNCATED`), exact capital UUID, live sovereign (player vs. NPC), quarantine/rival conflicts, and release/accept steps. Operators can also run `/kingdoms admin authority inspect` for a per-action `BUILD` breakdown.
- **Want to enable World Evolution or Dramatic World Events?** Both remain opt-in by default (`false` / `false`) so peaceful worlds stay quiet. An operator can toggle ordinary evolution and dramatic world events independently with:
  ```text
  /kingdoms evolution configure <enabled> <drama>
  ```
  For example, `/kingdoms evolution configure true true` enables both ordinary opportunities and authored world drama (`/kingdoms evolution configure true false` enables ordinary opportunities only; the legacy alias `/kingdoms-evolution configure true true` works identically).
- **Playing peacefully?** By default, Living Realms wars never start near unaffiliated players (`events.admissionRadius = 192`). Server operators who want **all** war/capture/property damage disabled can copy [docs/presets/peaceful/](presets/README.md) (`preset = "PEACEFUL"` and `political_warfare.militaryActions = false`, plus Living Realms `warfare.armies = false`, `missions.enabled = false`, `warfare.civilianCapture = false`, `warfare.propertyDamage = false`).
- Need command help in game? Run `/kingdoms help` or see [Commands Reference](COMMANDS.md), [Admin Worldbuilding Walkthrough](PACK_AUTHORS.md#operator-worldbuilding-migration-and-recovery-walkthrough), and [FAQ](FAQ.md).
