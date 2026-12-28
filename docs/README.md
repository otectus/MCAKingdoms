# MCA: Kingdoms documentation

MCA: Kingdoms gives every village in Minecraft `1.20.1` (Forge `0.7.0`) and `1.21.1` (NeoForge `0.7.0`) a persistent identity, cultural kingdom, civic home system, craftable books, interactive task menus, conversational governance, optional governance and heraldry, guilds, evolving-world diplomacy, **Living Realms**, and **Standalone Native Warfare**.

## For players

Read **Getting Started** first; each remaining guide covers one system in depth and stands on its own.

| Page | What it covers |
| --- | --- |
| [Getting Started](GETTING_STARTED.md) | Overview, installation requirements (`1.20.1` Forge & `1.21.1` NeoForge `0.7.0`), `K`/`V` keybinds, and walkthrough |
| [Settlements and Kingdoms](SETTLEMENTS_AND_KINGDOMS.md) | Connected Homelands regional geography, how villages are recognized and merged, MCA village name sync, the 6 cultural kingdoms, personal discovery, and registering your civic residence |
| [Kingdom Tasks, Books, and Blocks](KINGDOM_TASKS_AND_BOOKS.md) | Using Kingdom Hub and the Homelands map (`K`), the Book of Kingdoms (`101` topics), the Village Ledger, 5-tab War Room, 4-tab Settings & Server Rules, and all `18` items / `13` blocks |
| [Governance and Heraldry](GOVERNANCE_AND_HERALDRY.md) | Founding governments, 9 offices, Petition Desk, agreements, dynasty succession & survival interregnum recovery, villager feelings, court ranks, banners, seal presses, charters, and settlement development |
| [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md) | `0.7.0`: full zero-handoff villager dialogue governance (`KingdomAudienceApi` v1/v2, `AudienceTaskRunner`, `AudienceAtlas`, `Espionage`, ambient SPIs), 3 local offices, all 11 court roles, ruler/applicant/work guides, and upgrade notes |
| [Conversational Task Matrix](CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md) | Complete machine-checked coverage classification of all `268` non-operator `ActionRegistry` tasks (`203 Speak` · `65 Explain` · `0 Handoff` · `0 Excluded`, plus `62` operator tasks = `330` total) |
| [Guilds, Warfare, and World Events](GUILDS_AND_EVOLVING_WORLD.md) | The Lamplighters guild, ranks and paid workshop jobs, 12 data-driven kingdom standing rules, warfare & campaigns, world routes, opportunities, protection pacts, and drama |
| [Standalone Native Warfare](NATIVE_WARFARE.md) | `0.7.0` (`1.20.1` Forge & `1.21.1` NeoForge): complete `WarDirector` campaign loop, leased MCA adults, `9` layered uniforms, `mcakingdoms:soldier` roles, `5` military site blocks, `V` Field Command wheel, 5-tab War Room, `6`-stage sieges, and presets |
| [Living Realms](LIVING_REALMS.md) | Autonomous rulers, all `11` ordinary court roles, settlement-scoped treasuries, player-build/harvest protection, mediated storehouses and strongboxes, market stalls, production chains, taxation, law enforcement, occupation, vassalage, armies, and covert operations |
| [FAQ and Troubleshooting](FAQ.md) | Common questions, `0.7.0` Capitals authority, Warring Nations & Valarian Conquest, player-build protection, conversational governance, warfare, treasuries & `1.21.1` FAQs, troubleshooting answers, and bug-report checklist |
| [Showcase Gallery](SHOWCASE.md) | 12 live `0.5.2` in-game screenshots covering heraldry, Kingdom Hub, Homelands Map, Ledger, Book, Governance, Markets, Guilds, Native Warfare, War Room V2, and Field Command |

## For server owners and pack makers

| Page | What it covers |
| --- | --- |
| [Commands](COMMANDS.md) | Every `/kingdoms` and hyphenated subcommand, arguments, quoting rules, and permission levels |
| [Configuration](CONFIGURATION.md) | All `9` TOML config files (`8` in standalone), `[territory]`, `[politics]` recovery, `[conversation]`, `[immersion]`, `[warfare_presets]`/`[native_warfare]`/`[warfare_companies]`/`[warfare_timing]`/`[warfare_outcomes]`/`[warfare_policy]`/`[warfare_limits]`, reload timing, and 4-tab client settings |
| [Compatibility](COMPATIBILITY.md) | Optional companion integrations on Forge `1.20.1` & NeoForge `1.21.1` (`0.7.0`), MCA Capitals unified authority, Warring Nations `4.0.0` (NeoForge read-only), Valarian Conquest `4.2.2`, MCA Conversations `2.1.0+`, Townstead `0.8.2`, MCA Blueprint rank sync, network channel protocols, and safe native fallbacks |
| [Pack Authors](PACK_AUTHORS.md) | `1.20.1`/`1.21.1` data-pack and resource-pack schemas, `standing_rules/`, `temperaments/`, `#mcakingdoms:constructed`, `mcakingdoms_warfare/`, `mcakingdoms_compat/valarian_factions/`, presets, `NativeWarfareApi` v1, `KingdomsAuthorityApi`, `ExternalPoliticalApi`, `KingdomAudienceApi` v1/v2, save durability, and upgrades |
| [Configuration Presets](presets/README.md) | Hand-copyable peaceful and warfare TOML preset files |
