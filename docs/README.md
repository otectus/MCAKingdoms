# MCA: Kingdoms documentation

MCA: Kingdoms gives every village in Minecraft `1.20.1` (Forge `0.6.1`) and `1.21.1` (NeoForge `0.6.1`) a persistent identity, cultural kingdom, civic home system, craftable books, interactive task menus, conversational governance, optional governance and heraldry, guilds, evolving-world diplomacy, **Living Realms**, and **Standalone Native Warfare**.

## For players

Read **Getting Started** first; each remaining guide covers one system in depth and stands on its own.

| Page | What it covers |
| --- | --- |
| [Getting Started](GETTING_STARTED.md) | Overview, installation requirements (`1.20.1` Forge & `1.21.1` NeoForge `0.6.1`), `K`/`V` keybinds, and walkthrough |
| [Settlements and Kingdoms](SETTLEMENTS_AND_KINGDOMS.md) | Connected Homelands regional geography, how villages are recognized and merged, MCA village name sync, the 6 cultural kingdoms, personal discovery, and registering your civic residence |
| [Kingdom Tasks, Books, and Blocks](KINGDOM_TASKS_AND_BOOKS.md) | Using Kingdom Hub and the Homelands map (`K`), the Book of Kingdoms, the Village Ledger, War Room V2, and all `18` items / `13` blocks |
| [Governance and Heraldry](GOVERNANCE_AND_HERALDRY.md) | Founding governments, offices, petitions, agreements, dynasty succession laws, court ranks, banners, seal presses, charters, and settlement development |
| [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md) | `0.6.0`: full zero-handoff villager dialogue governance (`AudienceTaskRunner`, `AudienceAtlas`, `Espionage`, ambient SPIs), 3 new local offices, all 11 court roles, ruler/applicant/work guides, and 0.5.4 → 0.6.0 upgrade notes |
| [Conversational Task Matrix](CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md) | Complete machine-checked coverage classification of all `254` non-operator `ActionRegistry` tasks (`191 Speak` · `63 Explain` · `0 Handoff` · `0 Excluded`) |
| [Guilds, Warfare, and World Events](GUILDS_AND_EVOLVING_WORLD.md) | The Lamplighters guild, ranks and paid workshop jobs, warfare & campaigns, world routes, opportunities, protection pacts, and drama |
| [Standalone Native Warfare](NATIVE_WARFARE.md) | `0.6.1` (`1.20.1` Forge & `1.21.1` NeoForge): leased MCA adults, `9` layered uniforms, `mcakingdoms:soldier` roles, `5` military site blocks, `V` Field Command wheel, War Room V2, `6`-stage sieges, and presets |
| [Living Realms](LIVING_REALMS.md) | Autonomous rulers, all `11` ordinary court roles, settlement-scoped treasuries, mediated storehouses and strongboxes, market stalls, production chains, taxation, law enforcement, vassalage, armies, and covert operations |
| [FAQ and Troubleshooting](FAQ.md) | Common questions, `0.6.0` conversational governance, warfare, treasuries & `1.21.1` FAQs, troubleshooting answers, and what to attach to a bug report |
| [Showcase Gallery](SHOWCASE.md) | 12 live `0.5.2` in-game screenshots covering heraldry, Kingdom Hub, Homelands Map, Ledger, Book, Governance, Markets, Guilds, Native Warfare, War Room V2, and Field Command |

## For server owners and pack makers

| Page | What it covers |
| --- | --- |
| [Commands](COMMANDS.md) | Every `/kingdoms` and hyphenated subcommand, arguments, quoting rules, and permission levels |
| [Configuration](CONFIGURATION.md) | All `9` TOML config files (`8` in standalone), `[territory]` (Connected Homelands), `[conversation]` (conversational governance), `[warfare_presets]`/`[native_warfare]`/`[warfare_policy]`/`[warfare_limits]`, reload timing, and client settings |
| [Compatibility](COMPATIBILITY.md) | Optional companion integrations on Forge `1.20.1` & NeoForge `1.21.1` (`0.6.1`), MCA Conversations `2.1.0+`, Townstead `0.8.2`, MCA Blueprint rank sync, network channel protocols, and safe native fallbacks |
| [Pack Authors](PACK_AUTHORS.md) | `1.20.1`/`1.21.1` data-pack and resource-pack schemas, `mcakingdoms_warfare/`, presets, `NativeWarfareApi` v1, `KingdomsAuthorityApi`, `KingdomAudienceApi` v1, save durability, and upgrades |
| [Configuration Presets](presets/README.md) | Hand-copyable peaceful and warfare TOML preset files |
