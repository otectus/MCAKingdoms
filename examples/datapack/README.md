# Example data pack: the Harbor League

A small, working data pack that adds one of each common MCA: Kingdoms definition beside the built-in ones. The unit tests load it with the real loaders on every build (`ExamplePack*Test`), so it stays in step with this version. The fields are explained in the [datapack reference](../../docs/PACK_AUTHORS.md).

## What it adds

| File | Adds |
| --- | --- |
| `data/example/mcakingdoms/kingdoms/harbor_league.json` | the kingdom `example:harbor_league` (not a fallback; it reuses the Shimaguni heraldry icon with its own colour) |
| `data/example/mcakingdoms/name_pools/harbor_league.json` | its name pool |
| `data/example/mcakingdoms/biome_rules/harbor_coasts.json` | beaches, snowy beaches and stony shores belong to it (priority 120; classifies new settlements under `territory.mode = "BIOME"`) |
| `data/example/mcakingdoms/governments/harbor_league_charter.json` | a government charter with a leader, an envoy and a local steward |
| `data/example/mcakingdoms/governments/harbor_council_charter.json` | a `0.6.0` government charter adding the three local offices (`mcakingdoms:registrar`, `mcakingdoms:works_reeve`, `mcakingdoms:commons_speaker`) |
| `data/example/mcakingdoms/kingdom_gates/harbor_league_only.json` | the gate `example:harbor_league_only`: true only where the player stands in a Harbor League settlement |
| `data/example/mcakingdoms/succession_laws/harbor_council.json` | custom succession law `example:harbor_council` |
| `data/example/mcakingdoms/noble_ranks/harbor_warden.json` | custom ceremonial court rank `example:harbor_warden` |
| `data/example/mcakingdoms/development_templates/harbor_beacon.json` | buildable settlement development template `example:harbor_beacon` |
| `data/example/mcakingdoms_factions/factions/harbor_archivists.json` | custom civic guild faction `example:harbor_archivists` |
| `data/example/warfare/world/harbor_sites.json` | shipwrecks and warm and cold ocean ruins as world sites, drowned as a site-defense encounter |
| `data/example/evolution/scenarios/harbor_relief.json` | an ordinary relief opportunity (aid, mediate or decline; two contributions) |
| `data/example/mcakingdoms_townstead/careers/archivist_scribes.json` | with Townstead: the Harbor Archivists' copying desk also needs a Townstead librarian or cartographer career at tier 2 or above |
| `data/example/mcakingdoms_townstead/culture_hints/coastal.json` | with Townstead: new, unassigned settlements whose Townstead village has the culture `example:harbor_folk` are suggested for the Harbor League |
| `data/example/mcakingdoms_warfare/aims/ford_relief.json` | warfare aim `example:ford_relief` (crossing-rights relief goal, no annexation) |
| `data/example/mcakingdoms_warfare/doctrines/harbor_escort.json` | transferable escort-focused warfare doctrine `example:harbor_escort` |
| `data/example/mcakingdoms_warfare/service_templates/harbor_convoy.json` | escort service contract template `example:harbor_convoy` |
| `data/example/mcakingdoms_warfare/site_functions/harbor_signal_tower.json` | site function `example:harbor_signal_tower` (`watch_post`) |
| `data/example/mcakingdoms_realms/building_plans/net_shed.json` | Living Realms facility plan `example:net_shed` |
| `data/example/mcakingdoms_realms/commodity_values/harbor_goods.json` | Living Realms commodity values for harbor goods |
| `data/example/mcakingdoms_realms/covert_missions/lighthouse_signal.json` | Living Realms covert mission `example:lighthouse_signal` |
| `data/example/mcakingdoms_realms/fiscal_presets/harbor_dues.json` | Living Realms fiscal ordinance preset `example:harbor_dues` |
| `data/example/mcakingdoms_realms/local_customs/blessing_of_the_nets.json` | Living Realms local custom `example:blessing_of_the_nets` |
| `data/example/mcakingdoms_realms/official_roles/harbor_master.json` | Living Realms court role `example:harbor_master` |
| `data/example/mcakingdoms_realms/production_chains/rope_walk.json` | Living Realms production chain `example:rope_walk` |
| `data/example/mcakingdoms_realms/realm_seeds/harbor_league.json` | Living Realms seeded realm `example:harbor_league` |
| `data/example/mcakingdoms_realms/vassal_charters/sea_protectorate.json` | Living Realms vassal charter template `example:sea_protectorate` |
| `data/example/culture/harbor_folk.json` | for Townstead itself: the culture `example:harbor_folk` the hint names (Townstead 0.8.0 ships no cultures of its own; this one claims no village, so a village gets it only where a culture pack or this file's Townstead `villages` list assigns it). Ignored without Townstead. |

The matching resource pack, [`../resourcepack/mcakingdoms-example-lang`](../resourcepack/mcakingdoms-example-lang), names the kingdom, the charter and the Townstead culture in English, Spanish and Simplified Chinese. Data packs cannot carry language files; without the resource pack, players see `kingdom.example.harbor_league` instead of the name.

## Try it

Use a copy of a test world.

1. Copy `mcakingdoms-example` into the world's `datapacks/` folder.
2. Give each client the resource pack: copy `../resourcepack/mcakingdoms-example-lang` into the client's `resourcepacks/` folder and enable it (a server can also offer it as its server resource pack).
3. Run `/kingdoms reload` (or **Reload server definitions** in Kingdom Hub) as an operator, or restart the server.

Expected results:

- The reload reports "Reload complete." Compared with a reload without the pack, the counts in "Definitions in use" grow by one kingdom, one name pool, one biome rule, two political definitions, one kingdom gate, one succession law, one court rank, one development template, one faction, one evolution scenario, four native warfare definitions, nine Living Realms definitions (in the Full edition), three world structure selectors and one encounter rule.
- Invalid mid-war reload regression: `invalid/invalid_warfare_aim` swaps `aims/ford_relief.json` to `"schema": 2` so `WarfareDefinitions` rejects only the malformed reload and retains the last-good committed snapshot and active war stakes.
- Invalid charter office regression: `invalid/invalid_office_config` references an unloaded office ID in a charter's `offices` list so the `politics` domain rejects cleanly and preserves existing charters.
- **Browse kingdoms** lists the Harbor League. Under opt-in `territory.mode = "BIOME"`, settlements recognized *from now on* on beaches and stony shores are assigned to it; under `0.5.2`'s default `territory.mode = "HOMELANDS"`, include the new kingdom in the world's homeland roster via `/kingdoms territory layout preview` and `apply`. Existing settlements keep their kingdoms; an operator can move one with **Change civic kingdom**.
- **Establish a government** offers the Harbor League Charter as a government type.
- An MCA Quests condition `{"type": "mcakingdoms:kingdom", "gate": "example:harbor_league_only"}` passes only for a player standing in a Harbor League settlement.
- The relief opportunity can appear only in a world an operator opted in with **Configure world evolution**.
- With Townstead 0.8.0, `/kingdoms compat townstead status` reports "Townstead mappings: all valid": the career rule's
  professions and the hint's culture are known to the installed Townstead. **Check service requirements** for the Harbor
  Archivists' copying desk names the Townstead career it needs, and **Check a Townstead career** (`minecraft:librarian`, tier 2) tells a
  player whether they have it.

Removing the pack later does not rewrite saves. A settlement already assigned to the Harbor League keeps that kingdom id and shows it as an unavailable kingdom until the pack returns or an operator reassigns it; a government founded with the charter becomes dormant.

## Invalid variants

The folders in [`invalid/`](invalid) each break one file of the example. Copy a folder's `data` over the example pack's and reload to see the diagnostic; `expected.txt` names the loader domain and the text the report must contain, and the [Pack Author Guide](../../docs/PACK_AUTHORS.md) explains the reload domains and diagnostic commands (`/kingdoms definitions diagnose`). Restore the example's original file afterwards.
