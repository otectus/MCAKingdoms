# Kingdom Hub, Books, and Blocks

MCA: Kingdoms provides interactive manuscript and tactical interfaces—**Kingdom Hub**, the **Book of Kingdoms**, the **Village Ledger**, **War Room V2**, and the **Field Command Wheel**—along with **18 items and 13 blocks** on both Forge `1.20.1` and NeoForge `1.21.1` (`0.7.0`) for heraldry, charters, custody, law enforcement, and field camps. When paired with **MCA: Conversations `2.1.0+`**, all `268` non-operator player tasks (`203 Speak` + `65 Explain`, `0 Handoff`) and a conversational **Homelands & Known Settlements Atlas** (`AudienceAtlas`) are also directly usable in villager dialogue via `AudienceTaskRunner`; see [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md).

## Kingdom Hub (`K`)

Press **`K`** (**Open Kingdom Hub**, rebindable under Controls → **MCA: Kingdoms**) to open the primary player and operator interface. Everything major in the mod can be done through Kingdom Hub without memorizing UUIDs or chat commands.

### Hub View, Search, and Categories

- **Kingdom Hub Start View (`0.5.4+`):** Quiet opening spread built directly on server `START` (**Protocol `6`**), showing your settlement heading, governing officeholder line, permitted recent story, and at most **3** opening controls (**Primary** contextual action, **Journal** for pending responsibilities, pending `0.6.0` office offers, and local info, and **Index** for browsing the catalogue, Book of Kingdoms, and Settings). Returning players can press `/` or `Ctrl + F` right from Start/Journal to search, open **Index**, or switch **Kingdom Tasks opens to: All tasks** in Settings.
- **Steward Briefings (`0.5.4`):** Newly committed rulers/regents see a non-binding **Hear your steward** / **Read council letter** prompt with at most one recommended next step (`steward.briefing`), non-binding deferral (`steward.defer`), and preference controls (`steward.preferences`).
- **Homelands Map View (`K` › `Homelands`):** Player-centered north-up regional map across `4,096` / `8,192` / `16,384` block windows (with mouse-drag pan, cursor-centered scroll-wheel zoom across 10 zoom steps, keyboard pan/zoom, `Home`-key recentering, and marker clustering), smooth diagonal border rendering, an accessible geometric pattern overlay, clipped labels and readable direction/distance list, and strictly knowledge-filtered town markers highlighting saved cultural exceptions (in `BIOME` mode, explains per-settlement assignment and links straight to Known Settlements).
- **Search (`Ctrl + F`):** Search by words in any order or by goal phrases (such as *"join guild"*, *"rename village"*, *"paid work"*, *"make peace"*, or *"where am I"*) across all four bundled locales (**English**, **Brazilian Portuguese**, **Spanish**, and **Simplified Chinese**).
- **Categories:** Browse **All tasks** or filter by the 8 built-in groups:
  1. **Places** — Settlements, homelands (`territory.here`), kingdoms, residence, development, Living Realms overview/news/budget, storehouses/markets/taxes/justice, Townstead village pages, Waystones, and external settlements.
  2. **Guilds and jobs** — Guild membership, standing explanations, chapter services, paid workshop jobs, realm jobs, dynamic guild lifecycle, and personal qualifications.
  3. **Government** — Kingdom overview, council, founding, offices, mandates, petitions, agreements, institutions, honors, dynasty succession, court titles, charters, heraldry, fiscal ordinances, and realm diplomacy.
  4. **Exploration** — Discovered world sites, institution routes, encounters, and neutral resource sites.
  5. **Conflict** — Military control, campaigns, sovereignty accords, mobilization, civilian contracts, recruit transfers, realm armies, and covert operations.
  6. **World events** — Evolving-world opportunities, protection pacts, family introductions, and authored world drama.
  7. **Help** — Getting started, Features on this server, and Settings.
  8. **Operator tools** — Server health (including `[territory]` profile & missing definitions), homeland coordinate inspect / layout preview / paged settlement reviews, integrations, village administration, definition reloads, standing maintenance, Capitals/Townstead/Waystones/Living Villages tools.

### How a Task Executes Safely

1. **Availability Pre-Check:** A task that is turned off in config or missing a required companion mod explains why directly in the task list instead of letting you fill out a form and fail at the end. (Inspect, cancel, verify, and restore tasks remain available even when creation switches are off.)
2. **Pre-Condition Checklist:** Requirements are evaluated up front and marked **`✓ Ready`**, **`✗ Needed`**, or **`? Could not check`**. The server re-checks everything at commit time.
3. **Named Choices:** Pick players, villagers, settlements, treaties, and jobs by readable name—never by typing raw UUIDs.
4. **Review & Confirm:** Tasks that modify state end on a **Review** page backed by `TaskWorkflowService` with a review-bound `operationId` (guaranteeing retry idempotency across both Kingdom Hub and villager conversation) summarizing every choice and consequence. Nothing changes until you press the action button (e.g., *Join Lamplighters* or *Register Bellmeadow as my residence*). Backing out changes nothing.
5. **Typed Outcomes:** Results clearly report **done**, **waiting** (awaiting a save or partner), **refused** (with exact reason), **unknown**, or **read**. If a reply is delayed, **Check this action** queries current server state without re-running the action.

## Book of Kingdoms

Craft and right-click the **Book of Kingdoms** (or click **Book of Kingdoms** in Kingdom Hub) to open the in-game encyclopedia:
- Organized into 8 chapters (`basics`, `settlements`, `civic`, `politics`, `warfare`, `evolution`, `operators`, `reference`; `101` topics across `13` guide files in the Full edition, `93` topics across `12` guide files in Standalone, localized across `en_us`, `pt_br`, `es_es`, and `zh_cn`).
- Includes numbered guides, diagrams, kingdom heraldry gallery, **live recipe grids** synced to your server's current RecipeManager (so modpack recipe edits show accurately), **Bookmarks** (up to 32), **Recent topics** (up to 8), **`Ctrl + F`** search, **`Alt + Left`** Back navigation, and automatic single-leaf layout with a **Contents** / **Article** pane switcher on narrow windows.
- Topic buttons link straight into the matching Kingdom Hub task form.

![Illustrated Book of Kingdoms guidebook explaining founding steps and governance rules](/screenshots/docs/mca-kingdoms/book-of-kingdoms-guide.webp "In-game Book of Kingdoms documents founding steps, charters, guilds, and campaign mechanics.")

## Village Ledger

The crest beside a settlement matches the crest on the record and arrival banner. A gold tab and green row mark the current selection. Hover or focus a clipped name to read it in full.

![Village Ledger interface listing settlement citizens, professions, happiness, and garrison status](/screenshots/docs/mca-kingdoms/village-ledger-roster.webp "Audit citizen rosters, happiness, and village production right from the Village Ledger.")

In Full, open **Buy from a market stall** beside a stocked stall. The left column shows stock. The right column shows the price of one item and the stall name. Choose the amount you want and check the payment total on the review button. Use **Edit** to change the amount before paying.

See the [visual guide and screenshots](VISUAL_GUIDE.md).

Right-click the **Village Ledger** to browse settlements you have discovered (plus any made public by the server):
- Search by settlement name or historical alias, sort by name or distance in your current dimension, and filter by kingdom (including *Other peoples' settlements* when Millénaire, MineColonies, or Valarian Conquest is installed).
- Selecting a settlement shows its cultural kingdom, dimension, coordinates, distance, activated waystones (up to 8), and recognition details, plus buttons for:
  - **Kingdom / Government** (**Kingdom of `<Kingdom>`** or **Government of `<Kingdom>`**) — Overview, Council, Agreements, Petitions, Institutions, Honors, Succession, History.
  - **Guild services** — Membership, standing, rank progress, nearby contact, services, and recent deeds.
  - **War Room** — Opens the 5-tab **War Room V2** folio (**`1. Situation`**, **`2. Map`** with fog-of-war `IntelSnapshot` sightings, **`3. Forces`**, **`4. Diplomacy`**, **`5. History`**) covering native companies, territorial control, campaigns, accords, mobilization, civilian contracts, and Living Villages realms (every mutation flows into server-reviewed Kingdom Hub tasks). Press **`V`** *(rebindable `key.mcakingdoms.field_command`)* anytime outside a GUI for the accessible **Field Command Wheel / List**—see [Standalone Native Warfare](NATIVE_WARFARE.md).
  - **Tasks for this settlement** — Opens Kingdom Hub filtered to tasks for the selected settlement.
  - **Townstead Pages** *(when Townstead 0.8.x is installed)* — Village life, Village work, Village news, and Government & services.
  - **Add Waypoint** *(when JourneyMap or Xaero's Minimap is installed)* — Creates or pre-fills a waypoint for that settlement.

## Client Settings (`MCA: Kingdoms Settings`)

Open **Kingdom Hub → Settings** (or **Mods → MCA: Kingdoms → Config**). In `0.7.0`, client settings are organized into **4 tabs** with **Reset this group**, **Cancel**, and **Save** in the footer:

- **1. `Arrival`:** Toggle **Entry banner** (`entryOverlay.enabled`), choose *First visit only* vs. *Every entry* (`entryOverlay.firstVisitOnly`), filter to *Only when the kingdom changes* (`entryOverlay.kingdomBordersOnly`), adjust **How long it stays** (`1.0`–`20.0` seconds, stored as `20`–`400` ticks in `entryOverlay.durationTicks`) and **Distance from the top** (`0`–`1000` pixels in `entryOverlay.y`), and click **Preview the banner** to test the layout live.
- **2. `News`:** Set **Political notices** (`Off`, `Chat line`, or `Chat line and banner`, `politics.notices`), toggle **Village news** (`Shown` / `Hidden` for throttled Living Realms ambient chat notices, `realms.ambientNotices`), choose **Minimum importance** (`All (Routine & above)` / `Notable & urgent` / `Urgent only`, `notices.minimumImportance`—legal bills, warrants, elections, and pending offers are never filtered), and toggle **Show field status** (`Shown` / `Hidden`, `fieldHud.quietMode`).
- **3. `Help`:** Set **Kingdom Tasks opens to** (`Start view` or `All tasks`, `tasks.openTo`), toggle **Start view introduction** (`onboarding.showIntro`), choose **Recipe alternatives** (*Show the first item only* / *Cycle every 2 seconds*, `guide.reducedMotion`), set local **Steward style** (`Approach in person`, `Letters only`, `Quiet`, `politics.stewardGuidance`), and open **Steward guidance (saved with this world)…** (`steward.preferences`), **Server rules…** (synced `ServerRulesScreen`), **Clear bookmarks and history…** (`config/mcakingdoms-client-state.json`), **Features on this server…** (`help.available`), or **Controls…**.
- **4. `Badges`:** Toggle **Office badges** above nearby public office holders (`♛` leader, `⚑` office, `+N` extra offices, `politics.officeBadges`—villager names are never altered) and adjust **Badge distance** (`4`–`48` blocks, `politics.officeBadgeDistance`).

## Items, Blocks, and Crafting Recipes

MCA: Kingdoms registers **18 items and 13 blocks** across `0.5.x`–`0.7.0` on both Forge `1.20.1` and NeoForge `1.21.1`—the 11 core/custody items (`8` blocks) plus **5 military site blocks and 2 field items**.

### Reference Books & Heraldic Blocks

| Item / Block | Registry ID | Stack | Tab | Purpose |
| --- | --- | ---: | --- | --- |
| **Book of Kingdoms** | `mcakingdoms:book_of_kingdoms` | 1 | Tools & Utilities | Opens the illustrated in-game guide |
| **Village Ledger** | `mcakingdoms:village_ledger` | 1 | Tools & Utilities | Opens the discovered-settlements browser & portal to Kingdom/Guilds/War Room |
| **Kingdom Charter** | `mcakingdoms:kingdom_charter` | 1 | Tools & Utilities | Blank parchment sealed at a Seal Press into a verifiable record; right-clicking a blank charter prints a clickable `[Open]` link to **Seal a charter**, and right-clicking a sealed charter queries the server ledger (*Official*, *Official (historical)*, *Revoked*, *Blank*, or *Unverified*) with an `[Open]` link to **Inspect a charter** |
| **Kingdom Banner** | `mcakingdoms:kingdom_banner` | 16 | Colored Blocks | Binds to the settlement (or placer's residence) kingdom on placement; right-click announces kingdom and motto |
| **Heraldic Shield** | `mcakingdoms:heraldic_shield` | 16 | Colored Blocks | Wall-mounted shield showing the bound kingdom's colors and emblem |
| **Court Noticeboard** | `mcakingdoms:court_noticeboard` | 16 | Functional Blocks | Wall-mounted board; right-click prints the bound kingdom's latest proclamations and public records plus a clickable `[Open]` link to **Read a kingdom's sealed documents** |
| **Seal Press** | `mcakingdoms:seal_press` | 64 | Functional Blocks | Station required within 4 blocks when sealing or copying a charter; right-clicking with a blank Kingdom Charter (while not sneaking) opens **Seal a charter** directly, and right-clicking otherwise prints a clickable `[Open]` shortcut |

#### Book of Kingdoms *(Shapeless)*
```text
Book   Paper
```

#### Village Ledger
```text
Paper   Paper     Paper
Paper   Book      Paper
        Compass
```

#### Kingdom Charter *(Shapeless)*
```text
Paper   Paper     Paper
Ink Sac Honeycomb
```

#### Kingdom Banner
```text
Gold Nugget  Any Wool    Gold Nugget
Any Wool     Any Wool    Any Wool
             Stick
```

#### Heraldic Shield
```text
Any Planks   Iron Nugget  Any Planks
Any Planks   Any Planks   Any Planks
             Any Planks
```

#### Court Noticeboard
```text
Stick       Stick       Stick
Any Planks  Paper       Any Planks
Any Planks  Any Planks  Any Planks
```

#### Seal Press
```text
            Piston
Iron Ingot  Honeycomb   Iron Ingot
Any Planks  Any Planks  Any Planks
```

---

### Living Realms Custody & Justice Blocks

These four blocks act as **mediated custody anchors** for Living Realms—their contents are stored in `mcakingdoms_realms.dat`, not inside block entity inventories, so breaking a block **never drops or duplicates** stock. In `mcakingdoms-0.7.0-standalone.jar`, the blocks remain registered to preserve existing worlds, while their crafting recipes and Creative tab entries are omitted.

| Block | Registry ID | Stack | Tab | Purpose |
| --- | --- | ---: | --- | --- |
| **Storehouse** | `mcakingdoms:storehouse` | 64 | Functional Blocks | Public realm store (general, granary, armoury, materials, or relief). Right-click while holding an item to deposit or donate; shift-click/empty hand inspects. Breaking moves contents safely to the general store if room allows |
| **Strongbox** | `mcakingdoms:strongbox` | 64 | Functional Blocks | Personal player purse for Living Realms currency; right-click holding currency to deposit, use Kingdom Hub to withdraw or enable tax **Autopay** |
| **Market Stall** | `mcakingdoms:market_stall` | 64 | Functional Blocks | Player business shop; owner deposits goods by right-clicking and sets prices in Kingdom Hub (**Set a stall price**). Anyone can buy via **Buy from a market stall**; sales inside a realm are taxable receipts |
| **Detention Cell Marker** | `mcakingdoms:detention_cell` | 64 | Functional Blocks | Marks the floor of an enclosed room; an authorized official right-clicks to register it as a realm detention cell for debt surrenders and captives |

#### Storehouse
```text
Any Planks  Any Planks  Any Planks
Any Planks  Barrel      Any Planks
Any Planks  Any Planks  Any Planks
```

#### Strongbox
```text
Iron Ingot  Iron Ingot  Iron Ingot
Iron Ingot  Chest       Iron Ingot
Iron Ingot  Iron Ingot  Iron Ingot
```

#### Market Stall
```text
Any Wool    Any Wool    Any Wool
Stick                   Stick
Any Planks  Any Planks  Any Planks
```

#### Detention Cell Marker
```text
Iron Bars   Iron Bars     Iron Bars
Iron Bars   Stone Bricks  Iron Bars
Iron Bars   Iron Bars     Iron Bars
```

---

### Native Warfare Field Items & Military Site Blocks *(Forge `1.20.1` & NeoForge `1.21.1`)*

Breaking any military site block preserves stored assets and logs fallback relocation cleanly—see [Standalone Native Warfare](NATIVE_WARFARE.md) for how all **9 logical `SiteFunction` domains** (`command_standard`, `muster_point`, `supply_depot`, `field_camp`, `watch_post`, `training_yard`, `barracks`, `infirmary`, `refuge`) operate.

| Item / Block | Registry ID | Stack | Tab | Purpose |
| --- | --- | ---: | --- | --- |
| **Command Standard** | `mcakingdoms:command_standard` | 64 | Functional Blocks | Marks `COMMAND_STANDARD` hub (`32` cap) |
| **Muster Post** | `mcakingdoms:muster_post` | 64 | Functional Blocks | Marks `MUSTER_POINT` staging anchor (`16` cap) |
| **Supply Depot** | `mcakingdoms:supply_depot` | 64 | Functional Blocks | Marks `SUPPLY_DEPOT` logistics & ration hub (`64` cap) |
| **Field Camp** | `mcakingdoms:field_camp` | 64 | Functional Blocks | Marks `FIELD_CAMP` expeditionary camp (`24` cap) |
| **Field Barricade** | `mcakingdoms:field_barricade` | 64 | Functional Blocks | Marks `WATCH_POST` defensive perimeter (`8` cap) |
| **Field Journal** | `mcakingdoms:field_journal` | 1 | Tools & Utilities | Right-click to open **Field Command** directly |
| **War Horn** | `mcakingdoms:war_horn` | 1 | Tools & Utilities | Sounds `warfare.horn_rally` (`60`-tick cooldown) and opens **Field Command** |

#### Command Standard
```text
            Gold Ingot
            Any Banner
            Stick
```

#### Muster Post
```text
            Iron Ingot
            Any Planks
            Any Planks
```

#### Supply Depot
```text
Any Planks   Any Planks  Any Planks
Iron Nugget  Chest       Iron Nugget
Any Planks   Any Planks  Any Planks
```

#### Field Camp
```text
Any Wool    Any Wool    Any Wool
Any Wool                Any Wool
Stick                   Stick
```

#### Field Barricade
```text
Stick       _           Stick
Any Planks  Any Planks  Any Planks
Iron Nugget _           Iron Nugget
```

#### Field Journal *(Shapeless)*
```text
Book   Compass   Feather
```

#### War Horn
```text
            Gold Ingot
Gold Ingot              Gold Ingot
            Gold Ingot  Gold Ingot
```
