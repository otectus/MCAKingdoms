# FAQ and Troubleshooting

## Settlements and Discovery

**How are settlement kingdoms chosen in `0.5.2`, and can I switch back to biome rules?**
- By default (`territory.mode = "HOMELANDS"` in `config/mcakingdoms-common.toml`), new settlements get their kingdom from their regional homeland (`K` › **Homelands** or `/kingdoms territory here`), keeping towns across varied local terrain unified by country.
- Existing towns keep their saved kingdoms on update. To use classic biome & structure-style rules instead, set `territory.mode = "BIOME"` in `config/mcakingdoms-common.toml` and restart, or ask an operator to review specific towns with `/kingdoms territory review [page]`.

**Why did a village settlement show "Lunari settlement in the Yew homeland"?**
- That town has saved kingdom **Lunari** while sitting inside **Yew**'s homeland geography (for instance, from an older save, a border manual assignment, or an exception). Its government and military control are shown separately.

**Read this settlement finds nothing, even though I am standing near houses.**
- Generated villages and POI clusters are scanned gradually in loaded chunks (`2` chunks per tick by default). Walk closer to the village bell or center and wait a few seconds, or press `K` and run **Look for a settlement around me**.
- If you built the village yourself, verify there are at least **5 village points of interest** (beds, bells, or villager workstations) within `48` blocks, spaced within `40` blocks of each other, including **at least one bed or bell**, and within 24 blocks of the surface (`settlementDiscovery.poiSurfaceOnly`).

**Why did one large village split into two settlements, or show old names?**
- Older saves or stretched village layouts can occasionally create fragments before reconciliation runs. Standing nearby, wait for automatic reconciliation or have an operator run **Reconcile nearby village records** (`/kingdoms village reconcile`). The surviving structure-start record keeps all former names as searchable aliases.

**My Village Ledger is empty!**
- Discovery is per-player. Walk into a recognized settlement, open the Ledger while standing inside it, or travel to a Waystone inside a settlement (`compat.waystones.discoverSettlementOnUse`).
- If you previously used a kingdom filter or search box, reset the filter to **All kingdoms** and clear the search bar.

**The arrival banner did not appear when I entered a village.**
- By default (`entryOverlay.firstVisitOnly = true`), the banner displays once per settlement per player. Check **Kingdom Tasks → Settings** to change it to *Every visit* or verify that *Entry overlay* is turned on. Note that the banner also waits if another GUI screen is currently open.

## Civic Residence and Governance

**Register my residence keeps rejecting my bed.**
- You must **sleep in a bed** inside the settlement to set your Minecraft respawn point—`/spawnpoint` commands do **not** count (`COMMAND_SPAWN`).
- The bed must still be intact in a loaded chunk, inside the settlement's recognized bounds, and you must be **standing inside that same settlement** when you run **Register my residence**.

**I moved my bed, why can't I move my civic residence right away?**
- Moving residence enforces `civicIdentity.residenceMoveCooldown` (`24,000` overworld game ticks = 1 Minecraft day by default). Use **Check my residence** to see the remaining wait. Operators can bypass their own wait with `/kingdoms residence move now`.

**Why can't I found a government even though I registered my residence?**
- Check **Check whether you can found a government**: `politics.openFounding` must be `true`, that kingdom must not already have a government, and **MCA Capitals** must not be governing that kingdom's crown.

**Why couldn't I appoint an MCA villager to an office?**
- NPC officeholders must be **loaded**, verified **adults** (via Townstead life stage, MCA age state, or vanilla baby flag), and hold a confirmed civic residence in the kingdom. Also check that the person does not already hold the maximum number of offices (`2` by default).

**My kingdom's ruler died, why didn't their child automatically inherit?**
- Every government starts under the **Manual only** succession law (`mcakingdoms:manual_only`), which leaves succession to officials. A leader or operator must adopt `designated_then_lineage`, `equal_primogeniture`, or `council_confirmation` *before* a vacancy occurs.

## Guilds, Heraldry, and Living Realms

**I completed a quest, why didn't my Lamplighters guild standing go up?**
- Only specific authored quests listed in the guild's `deeds` give guild credit, and **each quest counts only once** per player—repeating a repeatable quest never grants duplicate guild credit.
- Guild credit also requires **MCA Quests** to deliver a verified completion receipt after a player save.

**I have 100 Lamplighters standing, why are commissions still locked?**
- Services check multiple rules separately: **standing**, **distinct verified deeds** (`3` for members, `5` for independent contributors), **rank** (if a member), and a loaded **chapter contact** at a complete `workshop` building within `8` blocks. Check the Guilds screen or **Explain a service requirement** to see which check is unmet.
- For **Paid workshop jobs**, your server must also have **MCA Quests** with its `institutionalCompletionConsumer` contract (`available` in Server health), **MCA: Crime** for legality verification, and a datapack defining the `workshop` MCA building type.

**My Kingdom Charter says "Unverified" or refuses to seal.**
- You must hold a **blank** `Kingdom Charter`, stand within **4 blocks** of a **Seal Press**, hold the matching political authority (`HONOR`, `APPOINT`, `RATIFY`, or Leader for founding), and use **Seal a charter** in Kingdom Tasks (`K`). Right-clicking a blank charter only asks the ledger; sealing happens through Kingdom Tasks.
- Charters created in another world or copied by NBT editing always report **Unverified**.

**I broke my Storehouse / Strongbox / Market Stall and got no items back!**
- That is intentional: Living Realms stores use **mediated custody** in `mcakingdoms_realms.dat` so blocks cannot drop or duplicate locked/reserved stock.
  - Breaking a **Storehouse** moves unreserved contents to the settlement's General Store (if space permits) or leaves them in custody.
  - Withdraw items/money via **Take stock from a public store** or **Take from my strongbox or stall** in Kingdom Tasks.

**Why won't a Living Realms battle or covert mission start?**
- Major events require an **alive, connected, non-spectating player affiliated with either side** to stand within `192` blocks (`events.admissionRadius`) in the same dimension so the **Event Gate** can admit the event.

**Why did taxes charge me while I was offline?**
- Living Realms taxes advance on the server's simulation clock (`mcakingdoms_realms.dat`) whenever the server is running (`personalPeriodDays = 24` days, `graceIntervals = 2`). You can set up **Strongbox Autopay**, request **Installments**, **Appeal** a bill, or run **Work off tax** jobs.

## Standalone Native Warfare & Editions

**Do I need Recruits installed to use campaigns, soldiers, or the Field Command wheel (`V`)?**
- **No.** On both **Forge `1.20.1`** and **NeoForge `1.21.1`**, [Standalone Native Warfare](NATIVE_WARFARE.md) includes its own `mcakingdoms:soldier` companies, 6-stage sieges, supply convoys, Field Journal, War Horn, 5 military site blocks, War Room V2, and Field Command wheel (`V`). Installing **Recruits `1.15.2`** adds optional legacy claim mapping and recruit deployments alongside native warfare.

**What is the difference between `mcakingdoms-0.5.1.jar` and `mcakingdoms-0.5.1-standalone.jar`? Can I switch safely?**
- Both `mcakingdoms-0.5.2.jar` and `mcakingdoms-0.5.2-standalone.jar` are available (plus `mcakingdoms-0.5.1` legacy archive notes where noted). Make sure both client and server use matching `0.5.2` builds (`mcakingdoms:main` protocol `10`).
- Switching between them (or toggling `mcakingdoms-realms-common.toml` `[startup].enabled = false`) is safe: `CustodyCompatBlocks` (`storehouse`, `strongbox`, `market_stall`, `detention_cell`) stay registered in core, `mcakingdoms_warfare_state.dat` keeps running independently, and reattaching Living Realms reconciles through `RealmsWarfareBridge` without overwriting newer native war outcomes.

**Why didn't pressing `V` open the Field Command wheel, or why do my soldiers say "No company selected"?**
- Make sure you are on **MCA: Kingdoms `0.5.1`** (Forge `1.20.1` or NeoForge `1.21.1`), no other mod is consuming the `V` keybind (`key.mcakingdoms.field_command`), and you have enlisted or gained company command authority in a settlement (`War Room` → **Volunteer for Service** / `warfare.enlist`).

**Does NeoForge `1.21.1` have Standalone Native Warfare?**
- Yes. **NeoForge `1.21.1` ships `0.5.1`** at full parity with Forge `1.20.1` (`18` items / `13` blocks, Standalone Native Warfare, `WarRoomV2Screen`, `FieldCommandWheelScreen`, and both `mcakingdoms-0.5.1.jar` and `mcakingdoms-0.5.1-standalone.jar`).

**How do I stop autonomous NPC wars without turning off civilian recovery or routes?**
- In `config/mcakingdoms-warfare-common.toml`, set `[warfare_presets].preset = "PEACEFUL"` (and/or `[native_warfare].autonomousNpcWars = false`, `[political_warfare].militaryActions = false`), or copy `docs/presets/peaceful/mcakingdoms-warfare-common.toml`. War history, relief contracts, safe return, and non-lethal drills remain intact.

## Compatibility and Upgrades

**I have Recruits installed, why are legacy Recruits campaigns unavailable?**
- The 0.3.x Recruits military bridge (`campaigns`, `accords`, `mobilization`) binds strictly to **Recruits `1.15.2`**. On **Recruits `1.16.0+`**, Living Realms' Governor integration works (`hire`/`fund`), while **Standalone Native Warfare (`0.5.1`)** uses native `mcakingdoms:soldier` companies regardless of whether Recruits is present.

**Waystones inside settlements kept their random names.**
- Waystones settlement naming binds strictly to **Waystones `14.1.21`** with **Balm `7.3.44`** (`waystones.settlementNames = true` and `compat.enableWaystonesCompat = true`). Furthermore, pre-existing stones that already had non-observed names are treated as player-named unless an operator runs `/kingdoms waystones backfill apply` on unnamed stones. Run `/kingdoms waystones status` to inspect.

**Townstead 0.8.0 crashed or refused to load at startup.**
- Townstead `0.8.0` requires **MCA Reborn `7.7.1-beta.5+1.20.1`** (and `0.8.1` requires `7.7.1-beta.6+1.20.1` on `1.20.1`, or `7.8.x` / `[7.7,)` on `1.21.1` NeoForge); Forge/NeoForge refuses to launch it alongside incompatible MCA builds. In `0.5.1`, `ConfigEnumCanonicalizer` also canonicalizes live config enum casing across Jupiter/Townstead and Kingdoms configs. See [Compatibility](COMPATIBILITY.md) for certified pairings.

**The server refused to start after upgrading from Ultima Kingdoms or restoring a backup!**
- MCA: Kingdoms **fails closed** if `world/data/mcakingdoms_settlements.dat` is corrupt/truncated/from a newer version, or if Ultima Kingdoms migration failed (`world/data/mcakingdoms_migration_report.txt`), or if a **Living Villages** world loads without its audited `1.1.0` protection hooks (`allowUnprotectedResidents = false`).
- **Never delete `mcakingdoms_*.dat` files** to force a start—every other store references settlement UUIDs! Restore a coherent full-world backup or check Server health / logs for the exact file and cause. See [Pack Authors › Save Durability and Recovery](PACK_AUTHORS.md#save-durability-capacity-and-upgrades).

## Reporting a Problem

Before opening a bug report, please gather:
1. Output of **`/kingdoms health`** (and **`/kingdoms realm status`** if using Living Realms, or **`/kingdoms integrations`** for companion issues).
2. Output of **`/kingdoms definitions diagnose`** if the issue happened after loading a datapack.
3. Your **`logs/latest.log`** (and `world/data/mcakingdoms_migration_report.txt` if migrating from Ultima Kingdoms).
4. Your **exact mod list and versions** (especially MCA Reborn, Townstead, Recruits, Living Villages, MCA Quests, MCA: Crime, Waystones, Millénaire, MineColonies).
