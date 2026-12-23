# MCA: Kingdoms (`0.6.2`) — Getting Started

MCA: Kingdoms gives every village a persistent name, cultural kingdom, and optional town life—without forcing politics, guilds, or warfare onto peaceful worlds.

---

## Requirements & Downloads

| Requirement | Forge `1.20.1` | NeoForge `1.21.1` | Notes |
| --- | --- | --- | --- |
| **Minecraft** | `1.20.1` | `1.21.1` | Both client and server must match |
| **Mod Loader** | **Forge `47.x`** *(built `47.4.23`)* | **NeoForge `21.1.x`** *(built `21.1.268`)* | Shared `0.6.2` feature parity |
| **Java** | **Java 17** | **Java 21** | Required runtime |
| **MCA: Kingdoms** (`mcakingdoms`) | `0.6.2` | `0.6.2` | Install identical jar on client and server |
| **MCA Reborn** (`mca`, *optional*) | `[7.6,)` *(+ Architectury `9.2.14` on `7.6.26`)* | `[7.7,)` | Adds village records, homes, marriages, and family trees |
| **MCA: Conversations** (`mcaconversations`, *optional*) | `2.1.0+` *(for `0.6.0` audience)* | `2.1.0+` *(for `0.6.0` audience)* | Enables full in-dialogue governance, staffing, and atlas without opening Kingdom Hub |

Choose **one** runtime jar to put in `mods/` on **both the client and the server**:
- **`mcakingdoms-0.6.2.jar` *(Full Edition)*** — Settlements, Politics, Conversational Governance, Heraldry, Guilds, Standalone Native Warfare, Companion Bridges, and **Living Realms** (`9` TOML config files).
- **`mcakingdoms-0.6.2-standalone.jar` *(Standalone Edition)*** — Everything above **except** Living Realms (`8` TOML config files). Safe to switch later without corrupting existing worlds or placed storage blocks.

*(Do not install `-api.jar` or `-sources.jar` in `mods/`—those are development artifacts.)*

---

## Your Controls

Customize keys anytime under **Options → Controls → Key Binds → MCA: Kingdoms** (or the **Controls…** button in **Kingdom Hub → Getting started** / **Kingdom Hub → Settings → Tasks and Book**):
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
   - **Governing & staffing face to face in villager dialogue (`0.6.0`):** [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md)
   - **Town life, stores & NPC rulers:** [Living Realms](LIVING_REALMS.md)
   - **Governments, charters, heraldry & succession:** [Governance and Heraldry](GOVERNANCE_AND_HERALDRY.md)
   - **Guilds, pacts & world events:** [Guilds, Warfare, and World Events](GUILDS_AND_EVOLVING_WORLD.md)
   - **Armies, War Room V2, `V` Field Command & sieges:** [Standalone Native Warfare](NATIVE_WARFARE.md)

---

## Quick Troubleshooting

- **Missed Kingdom Hub (`K`) on join or unsure what features exist?** Press **`K`** and click **Features on this server** (or run `/kingdoms open`).
- **Playing peacefully?** By default, Living Realms wars never start near unaffiliated players (`events.admissionRadius = 192`). Server operators who want **all** war/capture/property damage disabled can copy [docs/presets/peaceful/](presets/README.md) (`preset = "PEACEFUL"` and `political_warfare.militaryActions = false`, plus Living Realms `warfare.armies = false`, `missions.enabled = false`, `warfare.civilianCapture = false`, `warfare.propertyDamage = false`).
- Need command help in game? Run `/kingdoms help` or see [Commands Reference](COMMANDS.md) and [FAQ](FAQ.md).
