# FAQ and Troubleshooting

## Settlements and Discovery

**How are settlement kingdoms chosen in `0.7.0`, and can I switch back to biome rules?**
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
- By default (`entryOverlay.firstVisitOnly = true`), the banner displays once per settlement per player. Check **Kingdom Hub → Settings → Arrival** to change *Show it* to *Every entry* or verify that *Entry banner* is turned on. Note that the banner also waits if another GUI screen is currently open.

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
- On older pre-`0.6.3` worlds, governments kept their original **Manual only** succession law (`mcakingdoms:manual_only`) so existing rules would not change unexpectedly—a leader or operator can adopt `designated_then_lineage`, `equal_primogeniture`, or `council_confirmation` anytime via **Adopt a law of succession**.
- Newly founded `0.6.3`+ / `0.7.0` governments start under `dynasty.defaultLaw` (**`mcakingdoms:designated_then_lineage`** by default). For a child to inherit automatically, **MCA Reborn** family records must link them as an eligible heir in the kingdom (minor heirs wait under a regency until adulthood; player heirs receive a 3-day offer). If no eligible heir exists and `politics.interregnumRecovery = COUNCIL_THEN_ELECTION`, the kingdom transitions into survival council/resident-election recovery after mourning and a 3-day grace window (`politics.interregnumGraceTicks`).

**I was leader in Kingdoms—why did MCA Blueprints still show Merchant (or block controls)?**
- Scoped Blueprint rank recognition (`0.5.4+`) applies only to a linked settlement where you hold active council leadership or regency authority, and temporarily shows effective rank on the Blueprint UI and per-village rule checks (`GetVillageRequest` / `SaveVillageMessage`) without altering your earned MCA quest completions or global rank config.
- If a Blueprint still shows your native earned rank: confirm you are viewing the linked settlement's MCA village, check that you are not under an Outlaw or local sanction, check **Features on this server** (`help.available` / `/kingdoms health`) to ensure Blueprint sync (`village_linking`, `rank_read`, `rank_display`, `rule_authorization`) is active for your installed MCA build (`Forge 7.7.5` / `NeoForge 7.8.4`), and re-open the Blueprint after promotion or village reconciliation.

**Where did the full task list go when pressing `K`?**
- Pressing `K` opens directly to a calm **Start** spread showing your current settlement story and at most **3** opening controls (your primary contextual action, **Journal** for pending matters/local info, and **Index** for the full task catalogue, Book, and Settings).
- Press `/` or `Ctrl + F` right from Start/Journal to search all tasks, click **Index** to browse by category, or set **Kingdom Hub → Settings → Help → Kingdom Tasks opens to: All tasks**.

**How do Steward briefings and guidance modes work?**
- On a committed leadership or regency transition (plus one catch-up summary after upgrading to `0.5.4+`), your Steward or clerk prepares one read-only briefing per term and either walks over calmly during loaded daytime or leaves a letter in **Journal**. Choosing **Later** / **Leave the steward's briefing for now** has zero cost and never authorizes decisions; if you lose office, private recommendations are revoked immediately. Change delivery anytime between **Approach in person**, **Letters only**, and **Quiet (manual Journal only)** via **Settings → Help → Steward guidance (saved with this world)…** or the `Steward guidance mode` task.

**Do I need MCA: Conversations installed to use `0.7.0` staffing, consent offers, or the local offices?**
- **No.** **MCA: Conversations `2.1.0+`** (`2.1.4+` recommended) lets you run every non-operator task (`268` tasks total: `203 Speak` + `65 Explain`, zero mandatory GUI handoffs) and browse the conversational Homelands & Known Settlements Atlas directly in villager dialogue, while every governance, staffing, diplomacy, treasury, and warfare feature remains 100% playable through **Kingdom Hub (`K`)**, the **Journal**, books, and `/kingdoms` commands when MCA: Conversations is absent or `conversation.access = OFF`.

**Why did appointing another player create a 3-day offer instead of seating them immediately?**
- Starting in `0.6.0`, MCA: Kingdoms enforces **universal player consent** across villager dialogue, Kingdom Hub, and commands: appointing or replacing another player creates a private 3-day durable `OfficeOffer` without evicting an incumbent or forcing a popup on the invitee. They can accept or decline online or offline via any adult villager witness (**Politics → I've come about an offer**) or their **Journal**.

**Why doesn't my existing `0.5.4` government have Registrar, Reeve of Works, or Speaker for the Commons yet?**
- Existing governments keep their frozen charter on upgrade so rules never change unexpectedly. An active native leader with `APPOINT` authority can adopt the three settlement-scoped local offices (and optionally enable civilian NPC agreement evaluation) anytime via **Adopt local offices** (`politics.amend_offices`) in Kingdom Hub or villager dialogue.

## Guilds, Heraldry, and Living Realms

**I completed a quest, why didn't my Lamplighters guild standing go up?**
- Only specific authored quests listed in the guild's `deeds` give guild credit, and **each quest counts only once** per player—repeating a repeatable quest never grants duplicate guild credit.
- Guild credit also requires **MCA Quests** to deliver a verified completion receipt after a player save.

**I have 100 Lamplighters standing, why are commissions still locked?**
- Services check multiple rules separately: **standing**, **distinct verified deeds** (`3` for members, `5` for independent contributors), **rank** (if a member), and a loaded **chapter contact** at a complete `workshop` building within `8` blocks. Check the Guilds screen or **Check service requirements** to see which check is unmet.
- For **Paid workshop jobs**, your server must also have **MCA Quests** with its `institutionalCompletionConsumer` contract (`available` in Server health), **MCA: Crime** for legality verification, and a datapack defining the `workshop` MCA building type.

**My Kingdom Charter says "Unverified" or refuses to seal.**
- You must hold a **blank** `Kingdom Charter`, stand within **4 blocks** of a **Seal Press**, hold the matching political authority (`HONOR`, `APPOINT`, `RATIFY`, or Leader for founding), and either right-click the **Seal Press** with the blank charter (while not sneaking) or run **Seal a charter** in Kingdom Hub (`K`). Right-clicking a blank charter in the air only asks the ledger and prints a clickable `[Open]` shortcut.
- Charters created in another world or copied by NBT editing always report **Unverified**.

**I broke my Storehouse / Strongbox / Market Stall and got no items back!**
- That is intentional: Living Realms stores use **mediated custody** in `mcakingdoms_realms.dat` so blocks cannot drop or duplicate locked/reserved stock.
  - Breaking a **Storehouse** moves unreserved contents to the settlement's General Store (if space permits) or leaves them in custody.
  - Withdraw items/money via **Take stock from a public store** or **Take from my strongbox or stall** in Kingdom Hub (`K`).

**Will Living Realms villagers dig into my house or harvest my private farm?**
- **No under the default `0.7.0` settings.** `production.quarryMode = NATURAL`, `production.fieldMode = VILLAGE`, `production.buildClearance = 6` (checked against `#mcakingdoms:constructed`), and `production.trackPlacedBlocks = true` protect player-placed gatherable blocks, homes, and private farms. Officials can designate explicit gathering zones with `/kingdoms work mark <quarry|field>`, and operators can inspect gathering protections with `/kingdoms health production`.

**Why won't a Living Realms battle or covert mission start?**
- Major events require an **alive, connected, non-spectating player affiliated with either side** to stand within `192` blocks (`events.admissionRadius`) in the same dimension so the **Event Gate** can admit the event.

**Why does Deposit from Numismatic purse say the purse is unavailable, holds 0 whole units, or that the realm does not use Numismatic coins?**
- **Incompatible or missing mod (`PROVIDER_MISSING` / `PROVIDER_UNSUPPORTED` / `purse.unavailable`):** Live-verified `numismaticoverhaul` ports are **Reforged Again `2.0.2`** (`Forge 1.20.1`) and **Reforged Again `2.0.0`/`2.0.1`** (`NeoForge 1.21.1`, with `owo-lib`), alongside a bytecode-matched/unit-tested adapter for **NotSosig `4.0.0`** (`NeoForge 1.21.1`, which requires `owo-lib`, `cloth_config`, and a `villagerapi` build still exposing `VillagerPackCodecs#parseTrade`). No NeoForge `1.21.1` build `0.2.1` exists. Open **Server health** (`/kingdoms health`) or inspect the rate-limited `[MCA: Kingdoms]` warning in `logs/latest.log` to see the detected loader, dependency version, adapter status, and exact error. On NeoForge Reforged Again `2.0.0`/`2.0.1`, upstream omits an initial login sync (`CommonForgeEvents#playerJoin`), so client purse UI may read `0` right after rejoining until a purse transaction runs; the server purse itself stays persisted and `economy.fund_purse` refreshes the client balance on commit.
- **Realm currency mismatch ("does not use Numismatic Overhaul coins"):** A settlement created before setting `economy.currencyProvider = "NUMISMATIC_OVERHAUL"` keeps its original saved currency (e.g., `mcakingdoms:emerald`). Changing the config affects newly created realms only.
- **Sub-unit bronze remainder (`insufficient_remainder`):** On a silver-standard realm (`1` minor unit = `100` bronze), holding less than `100` bronze (e.g. `19` bronze) leaves `0` whole minor units spendable, while the `19` bronze remains untouched in your purse. Note that **Deposit from Numismatic purse** uses only your purse (even with an empty inventory), whereas right-clicking a store block with coins in hand deposits physical inventory coins directly.

**Why couldn't I pay a tax bill, and why did taxes charge me while I was offline?**
- Living Realms taxes advance on the server's simulation clock (`mcakingdoms_realms.dat`) whenever the server is running (`personalPeriodDays = 24` days, `graceIntervals = 2`). You can set up **Strongbox Autopay**, use **Ask for installments**, **Appeal a tax bill**, or accept **Work in lieu of tax** jobs via **Realm jobs** / **Accept a realm job**.
- In `0.5.4+`, settlements with a missing or quarantined public treasury automatically enter a **payment hold** (`FiscalHoldService`)—billing, late fines, warrants, and enforcement pause cleanly with zero hidden penalties or catch-up charges while held. Outstanding bills from a closed former home remain reachable in **Check my taxes** while traveling, and every coin/item transfer uses a save-confirmed receipt so another realm's treasury is never debited.

## Standalone Native Warfare & Editions

**Do I need Recruits installed to use campaigns, soldiers, or the Field Command wheel (`V`)?**
- **No.** On both **Forge `1.20.1`** and **NeoForge `1.21.1`**, [Standalone Native Warfare](NATIVE_WARFARE.md) includes its own `mcakingdoms:soldier` companies, 6-stage sieges, supply convoys, Field Journal, War Horn, 5 military site blocks, War Room V2, and Field Command wheel (`V`). Installing **Recruits `1.15.2`** adds optional legacy claim mapping and recruit deployments alongside native warfare.

**Why did commissioning a barracks or armory fail after I claimed a village with an MCA Capitals Royal Charter?**
- Stand in the settlement and run these **three diagnostic commands** first:
  1. `/kingdoms village here` — Confirms the settlement record and active governance provider/sovereign.
  2. `/kingdoms realm here` — Confirms Living Realms enrollment and ruler/court state.
  3. `/kingdoms capitals report` *(OP level 2)* — Shows verified Capitals snapshot state (`OK` vs. `DEGRADED`/`TRUNCATED`), exact capital UUID, live sovereign (player vs. NPC), and any quarantine/conflict. Operators can also run `/kingdoms admin authority inspect` for a direct `BUILD` check.
- Remember that **receiving a Royal Charter** and **completing the throne claim** in MCA Capitals are separate steps: if Capitals still records an NPC sovereign or `PENDING` state, Kingdoms faithfully mirrors that upstream record rather than granting the charter holder an unauthorized crown.
- In `0.6.3+`, once Capitals marks you as the active player sovereign of that village, Kingdom Hub (`K`), Living Realms (`realm.build`), and `AuthorityResolver` all agree immediately—and any denial explains whether the cause is an unreadable/quarantined Capitals state, another sovereign, a disabled module, a missing blueprint, an active duplicate project, or insufficient local `BUILD` power.
- Also verify you are using a compatible MCA Reborn version for your Capitals build: Forge Capitals `1.3.7` requires MCA `7.7.1-beta.6+1.20.1`, and NeoForge Capitals `1.3.5` requires MCA `7.7.36-beta.3+1.21.1`.

**Can an admin set up kingdoms, assign offline players, or transfer settlements for a private multiplayer world?**
- **Yes.** Operators (permission level `2`, or server console; creative mode alone never grants admin bypass) have the full audited `/kingdoms admin` command suite plus matching Kingdom Hub admin tasks (`admin.inspect_here`, `admin.conflicts`, `admin.overrides`, `admin.repair_settlement`, `admin.override_clear`, `admin.sovereign_transfer`).
- Destructive changes print a preview and a 60-second revision-bound confirmation token, accept online names, `@s`, cached offline names, or raw player UUIDs, preserve residents/treasury/ongoing construction/jobs/guilds/standing/military records, support reviewed multi-settlement transfers (`/kingdoms admin batch transfer`), and provide `/kingdoms admin rollback` for the last reversible native change.

**How do I enable World Evolution and Dramatic World Events?**
- Both default to **off** (`false` / `false`) so new worlds stay calm unless opted in. An operator can toggle ordinary opportunities (`enabled`) and dramatic world events (`drama`) independently:
  - `/kingdoms evolution configure true false` — Ordinary opportunities only
  - `/kingdoms evolution configure true true` — Both ordinary opportunities and dramatic world events (`/kingdoms-evolution configure true true` works identically)

**Where is the searchable online documentation?**
- Every guide, command table, config key, and troubleshooting walkthrough is hosted at **[https://otectus.com/docs?project=mca-kingdoms](https://otectus.com/docs?project=mca-kingdoms)** (and linked directly from `/kingdoms help`).

**Does MCA: Kingdoms work with Warring Nations or Valarian Conquest?**
- **Warring Nations (`4.0.0`, NeoForge `1.21.1` only):** Starting in `0.7.0`, an optional strictly read-only bridge (`compat.enableWarringNationsCompat = true`) reads Warring Nations' public API (`WnApi`) to show player-nation claim overlaps (`UNCLAIMED`, `SINGLE_FULL`, `SINGLE_PARTIAL`, `CONTESTED`) and public war context in `/kingdoms external status|nations|overlap`, `/kingdoms village here`, and `/kingdoms admin inspect settlement`—without annexing villages, duplicating wars/claims/taxes, or editing FTB Teams/Chunks. On Forge `1.20.1`, where no Warring Nations build exists, status cleanly reports unavailable for this loader.
- **Valarian Conquest (`4.2.2`, Forge `1.20.1` & NeoForge `1.21.1`):** Valarian Conquest ships worldgen strongholds and faction mobs without a public political API. `ValarianProvider` (`compat.enableValarianCompat = true`) reads already-loaded chunk structures only and surfaces all `21` Valarian castles, outposts, camps, and ruins in the Village Ledger and `/kingdoms external` via datapack-overridable `mcakingdoms_compat/valarian_factions/*.json`—leaving Valarian mobs, AI, and factions completely untouched.

**What is the difference between `mcakingdoms-0.7.0.jar` and `mcakingdoms-0.7.0-standalone.jar`? Can I switch safely?**
- The **normal main download (`mcakingdoms-0.7.0.jar`) is the Full Edition** (includes Living Realms). `mcakingdoms-0.7.0-standalone.jar` omits Living Realms while keeping Core, Politics, Conversational Governance, Guilds, Heraldry, and Standalone Native Warfare. Install **only one** runtime jar on both client and server, and **never place `-api.jar` or `-sources.jar` in `mods/`**.
- Switching between them (or toggling `mcakingdoms-realms-common.toml` `[startup].enabled = false`) is safe: `CustodyCompatBlocks` (`storehouse`, `strongbox`, `market_stall`, `detention_cell`) stay registered in core, `mcakingdoms_warfare_state.dat` keeps running independently, and reattaching Living Realms reconciles through `RealmsWarfareBridge` without overwriting newer native war outcomes.

**Why didn't pressing `V` open the Field Command wheel, or why do my soldiers say "No company selected"?**
- Make sure you are on **MCA: Kingdoms `0.7.0`** (Forge `1.20.1` or NeoForge `1.21.1`), no other mod is consuming the `V` keybind (`key.mcakingdoms.field_command`), and you have enlisted or gained company command authority in a settlement (`War Room` → **Volunteer for Service** / `warfare.enlist`).

**Does NeoForge `1.21.1` have Standalone Native Warfare?**
- Yes. **NeoForge `1.21.1` ships `0.7.0`** at full parity with Forge `1.20.1` for Conversational Governance and Standalone Native Warfare (`18` items / `13` blocks, `WarRoomV2Screen`, `FieldCommandWheelScreen`, and both `mcakingdoms-0.7.0.jar` and `mcakingdoms-0.7.0-standalone.jar`).

**How do I stop autonomous NPC wars without turning off civilian recovery or routes?**
- In `config/mcakingdoms-warfare-common.toml`, set `[warfare_presets].preset = "PEACEFUL"` (and/or `[native_warfare].autonomousNpcWars = false`, `[political_warfare].militaryActions = false`), or copy `docs/presets/peaceful/mcakingdoms-warfare-common.toml`. War history, relief contracts, safe return, and non-lethal drills remain intact.

## Compatibility and Upgrades

**I have Recruits installed, why are legacy Recruits campaigns unavailable?**
- The 0.3.x Recruits military bridge (`campaigns`, `accords`, `mobilization`) binds strictly to **Recruits `1.15.2`**. On **Recruits `1.16.0+`**, Living Realms' Governor integration works (`hire`/`fund`), while **Standalone Native Warfare** uses native `mcakingdoms:soldier` companies regardless of whether Recruits is present.

**Waystones inside settlements kept their random names.**
- Waystones settlement naming activates only on verified pairs: **Waystones `14.1.21` + Balm `7.3.44`** on Forge `1.20.1`, or **Waystones `21.1.48+` + Balm `21.0.68+`** on NeoForge `1.21.1` (with `waystones.settlementNames = true` and `compat.enableWaystonesCompat = true`). Furthermore, pre-existing stones that already had non-observed names are treated as player-named unless an operator runs `/kingdoms waystones backfill apply` on unnamed stones. Run `/kingdoms waystones status` to inspect.

**Townstead 0.8.0 crashed or refused to load at startup.**
- Townstead `0.8.0` requires **MCA Reborn `7.7.1-beta.5+1.20.1`**, `0.8.1` requires `7.7.1-beta.6+1.20.1` on `1.20.1` (or `7.8.x` / `[7.7,)` on `1.21.1` NeoForge), and `0.8.2+1.20.1` is validated with `MCA Reborn 7.7.5+1.20.1`; Forge/NeoForge refuses to launch it alongside incompatible MCA builds. `ConfigEnumCanonicalizer` also canonicalizes live config enum casing across Jupiter/Townstead and Kingdoms configs. See [Compatibility](COMPATIBILITY.md) for certified pairings.

**The server refused to start after upgrading from Ultima Kingdoms or restoring a backup!**
- MCA: Kingdoms **fails closed** if `world/data/mcakingdoms_settlements.dat` is corrupt/truncated/from a newer version, or if Ultima Kingdoms migration failed (`world/data/mcakingdoms_migration_report.txt`), or if a **Living Villages** world loads without its audited `1.1.0` protection hooks (`allowUnprotectedResidents = false`).
- **Never delete `mcakingdoms_*.dat` files** to force a start—every other store references settlement UUIDs! Restore a coherent full-world backup or check Server health / logs for the exact file and cause. See [Pack Authors › Save Durability and Recovery](PACK_AUTHORS.md#save-durability-capacity-and-upgrades).

## Reporting a Problem

Before opening a bug report, please gather:
1. Output of **`/kingdoms health`** (and **`/kingdoms realm status`** if using Living Realms, or **`/kingdoms integrations`** for companion issues).
2. Output of **`/kingdoms definitions diagnose`** if the issue happened after loading a datapack.
3. Your **`logs/latest.log`** (and `world/data/mcakingdoms_migration_report.txt` if migrating from Ultima Kingdoms).
4. Your **exact mod list and versions** (especially MCA Reborn, Townstead, Recruits, Living Villages, MCA Quests, MCA: Crime, Waystones, Millénaire, MineColonies).
