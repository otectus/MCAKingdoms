# Kingdoms visual guide

[Showcase gallery (`0.5.2`)](SHOWCASE.md) · [Play-size comparison](visual/family.jpg) · [Source textures at 2×](visual/controls.png) · [Inventory art](visual/items.png) · [Block gallery](visual/world.jpg)

## Measurements

All distances are Minecraft GUI pixels. The journal and standing captures use Forge at 1280 × 800, scale 2. Both sibling lists were empty in the test world. Conversations and Crime are texture and source comparisons. Mob Compatibility delegates to the host screen in `McaScreenButtonHook.java`.

| Local sibling source under src/main/java/dev/otectus | Reusable details |
| --- | --- |
| `mcaquests/client/gui/cinematic/Cinematic{Palette,Geometry,Button,Primitives}.java` | 10 frame, 22 tab, 28 footer, 10 scrollbar with 4 gap. Inset 6, icon gap 4, focus bar 2 × 8. Shadowed text at y + (height − 8) / 2. |
| `mcareputation/client/{GuiPalette,GuiTextures,ReputationScreen,StonebornButton}.java` | Pad 8, line 10, buttons 18, arrows 20 with gap 2. Frame and well corner slices 10 and 8. Button slice 5 on 96 × 24 art. Paper #D6CDBA with unshadowed #302D29 and #68513A ink. |
| `mcacrime/client/gui/cinematic/CrimeCinematicPalette.java` and Quests | Charcoal #242629, recess #181A1C, raised #313438, edge #55595C. Brass #9A896B and #D0BFA0. Text #E3DFD4, hover #F7F4E9, secondary #BDBAB1, focus #C7B58E. |
| `mcaconversations/client/dialogue/{ConversationPalette,DialogueCardSkin}.java` | Quiet idle row, focus #797C7B, locked #C7B58E, inset #41454A. Keep dialogue controls in the host style. |

## Building a page

Use `src/main/java/dev/otectus/mcakingdoms/client/book/BookSkin.java` and `BookButton.java`. Follow Reputation for sustained reading and Quests for choosing an action. Keep the manuscript binding as the book identifier. Use a crest next to the record it identifies. Never derive text contrast from the kingdom's colors.

- Warm page #DED2B8, heading #802D34, Reputation ink. Preserve the 8 px page corners and 4 px gutter. Reserve footer controls before laying out prose or illustrations.
- Use 20 px buttons, 22 px settlement pitch and 24 px task pitch. Center a 16 px sprite with 4 px clearance. Ledger crests use 12 px of art inside a 16 px mount. Rows start at 10 and end 8 px inside the bounds. Keep ordinary text 6 px inside. Use the Quests text position and shadow on controls.
- Rest #332F2C, hover #4D4032, disabled #232222 with #A8AAAB text, selected #2C4137 with a left tab. Use 3 px slices, a 1 px dark perimeter and a 1 px brass highlight along top and left with corner glints. Hover outlines the perimeter. Focus outlines 2 px inside. Press lowers text 1 px for 90 ms. Refresh in Ledger, Guild and War Room uses the same feedback where available.
- Use `BookButton.builder(label, action).bounds(x, y, width, 20).build().kind(BookButton.Kind.INDEX).selected(current)` for an index entry. Set availability separately. Let the widget handle focus, narration and hit testing. Measure translated components with the current font. Wrap reading text before clipping. Keep full clipped labels in tooltips. Share `BookSkin.thumbHeight` for the scroll grip and dragging.
- Edit `tools/art/book_materials.py` for generated sprites. The pack path is `assets/mcakingdoms/textures/gui/book/materials.png`. Four 64 × 32 control tiles begin at y 128, x 0/64/128/192. The guild workbench occupies 16 × 16 at (0,160). The new journal and horn live under `textures/item/`. Keep review sheets outside resources.

## Coverage

| Family | Treatment and evidence |
| --- | --- |
| Village Ledger, entry and records | Revised crest rows and shared controls. Keep known, missing and unknown record messages distinct. Only display standing supplied by the settlement provider. [Records](visual/comparison-1.jpg) · [Entry](visual/comparison-2.jpg) |
| Guild, services and requirements | Revised membership callout, rank, progress and workbench. Join opens the server's review. Check eligibility there before committing. |
| Market, economy and task forms | Revised Full task `market.buy` in `src/realms/java/dev/otectus/mcakingdoms/interaction/RealmTasks.java`. `BookButton.offer(Component, Component)` pairs the item and remaining stock with the unit price and stall. Review uses the selected quantity. Rivergate bread cost 3 emeralds each, 6 for two. The stall name identifies the seller location. [Cross-loader examples](visual/loaders-1.jpg) |
| Kingdom Hub, Guide, settings and confirmation | Revised shared rows, buttons, search and clipping. Retained bookmarks, history, recipes, task outcomes and guide illustrations. [Reading](visual/comparison-3.jpg) · [Dialogs](visual/comparison-4.jpg) · [Language samples](visual/languages.jpg) |
| KingdomScreen, government, council, diplomacy, projects and fiscal decisions | Shared folio and form changes. Retained server-provided permissions and review text. Only representative management pages captured. [Management and return](visual/loaders-3.jpg) |
| War Room and V2, campaign map, Homelands, Field Command wheel and HUD | Revised plates, positions, label bounds and map input. NeoForge reads one optional settlement flag and avoids a second blur pass. [Field views](visual/loaders-2.jpg) · [Corrections](visual/fixes.jpg) |
| Notices, badges, NPCs, blueprint header, waypoints and soldier renderer | Retained host conventions and entity art. Blueprint header captured. Optional host interactions, office badges and battle effects still need live coverage. |
| Items, placed blocks and heraldry | Revised field journal and horn. Retained ledger and guide covers, sealed and blank charters, layered shield and banner, and the existing 13 block models. Gallery includes workstations, stores, custody and field equipment. No collision or placement changes. |

For Madera, follow `mcakingdoms:textures/gui/heraldry/madera.png` from arrival through the ledger to the placed banner and shield. `HeraldryRenderer` resolves the texture again on reload. Inventory models carry the two tints. They do not draw a live crest. `PoliticalNoticePacket(UUID eventId, String text, boolean memorial)` supplies no realm ID. Keep chat and the silent toast neutral. The sealed charter is an override of `mcakingdoms:kingdom_charter` using `mcakingdoms:sealed`.

## Reading the evidence

Comparison sheets pair equivalent Forge scenarios at scale 2. Entry and blueprint samples call the real embedded renderers in test screens. Disposable world backgrounds, coordinates and cursor positions can vary. Loader sheets use 1440 × 810 at scale 2. The settlement and stocked market were created on the integrated server. HUD and wheel use fixture packets in the real renderer. The gallery uses matching camera positions and includes a rendered item display. Language samples predate final currency wording. These sheets are reduced for review.

For another pass, open Quests, then the Ledger at a known village. Inspect a market row, choose two, verify the named stall and total, back out and reopen the village. Repeat at the largest GUI scale with a long translated settlement name. Check Tab, Enter, Escape, the rebound task key and both tooltip edges. Remove stock before confirming and verify server refusal. Repeat with a missing settlement, an unknown location, denied guild membership and a pending decision. Test a low-contrast custom crest, resource reload and unbound items beside a lectern, barrel, loom and cartography table. Check the field overlay with chat, a boss bar, subtitles and companion overlays active together. Verify narrator output on an audio-capable client.

[Previous block pass and current gallery, including HUD](visual/gallery.jpg) · [Standalone comparison](visual/standalone.jpg)

The earlier street, workshop, inventory and dropped-item captures come from the existing block review. The HUD comparison starts with the intermediate lower-left treatment. The red Madera pair uses #863639 and #A4463D. The Forge Standalone captures precede the final map and HUD adjustments. Standalone omits the Living Realms market.

### Local verification paths

- Run `./gradlew --offline build` in each worktree with JDK 17 for Forge and JDK 21 for NeoForge. Run `python3 tools/test/validate_resources.py` and `python3 tools/test/verify_artifacts.py`. Check `build/civic-logs/{rebuild,resources,artifacts,package-check}.log` and `build/civic-dist-server{,-standalone}/startup.log`.
- Forge uses `./gradlew --offline -I tools/client-test/client-test.gradle productionClientTestJar build` and `python3 tools/client-test/interaction_client.py --gui-style`. The market fixture lives in `src/clientTest/java/dev/otectus/mcakingdoms/clienttest/GuiStyleAcceptance.java`. The NeoForge regression is `src/test/java/dev/otectus/mcakingdoms/warfare/WarfareNetworkTest.java` in `warRoomReadsExactlyOneSettlementFlag()`.
- Session-only raw captures are under the Forge worktree's `build/civic-{baseline,original,family,delivery,localized,wide,standalone}/screenshots` and `build/civic-art/{shots,neo-client,pages,neo-pages,neo-lite-pages,finalhud}`. The abbreviated sibling and original capture runs omit pages expected by the full interaction runner. Use the delivery run for its completed assertions. Cleaning build directories removes raw captures.
