# Living Realms provenance

Handoff N08 names War N Taxes (Forge 1.20.1 branch, inspected by the handoff's author at `c1760b05`) as a conceptual
inspiration. This implementation was written from the handoff text and Kingdoms' own code. No War N Taxes or MineColonies
source, asset, data file, localization, balance table, packet or database layout was read, copied or decompiled while
building it. Neither mod is a dependency.

| Reference concept (from the handoff) | Original Kingdoms design | Where |
| --- | --- | --- |
| Tax pressure and morale | Versioned prospective ordinances, exact basis-point carry, graduated cases, separate grievance, service satisfaction and legitimacy | `realm/model/Fiscal`, `realm/world/FiscalService`, `PopulationService` |
| Army costs and war funding | Appropriation shares on real coins; armies equipped from real armouries and fed from real stores | `RealmService.defaultOrdinance`, `WarService` |
| War exhaustion | War weariness from observed casualties and campaigns, eased by peace and disbanding; rulers demobilize when weary | `WarService.weariness`, `RulerPlanner` |
| Occupation and tribute | Occupation kept apart from sovereignty; reciprocal vassal charters with tribute from collected receipts and protection duties | `Polity.Occupation`, `Vassalage`, `DiplomacyService` |
| Intelligence missions | Knowledge with provenance and confidence; missions with physical reach, equipment, admission and extraction | `CovertService` |
| Investments | Staged functional buildings from reserved materials and real builders | `ConstructionService` |
| Raids and sieges | Gated, bounded battles with frozen consequences and real casualties | `EventGate`, `WarService` |

Every text, texture (generated procedurally by `build/v040-evidence/assets/make_assets.py`), building plan, chain and
scenario was written for this project.
