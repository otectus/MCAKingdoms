package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Settlement production (handoff 7.3-7.5). A cycle runs only with real free workers of a fitting profession, the declared
 * inputs, fuel and tools in the settlement's stores, a surveyed resource site with units left, and room for the output.
 * Inputs are consumed, tools wear (and break), recipe remainders return, outputs enter the store, and the published
 * production levy moves its share of eligible output into the treasury. Nothing is produced by a building alone.
 *
 * <p>The same model runs loaded and unloaded. A harvest taken while its site's chunk is unloaded is written to a world
 * journal and applied when the chunk next loads, before the site is used again; a block that changed meanwhile (a player
 * cut the tree) is skipped and the site's count follows the world, never the other way round.
 */
public final class ProductionService {
    private ProductionService() {
    }

    static final int MAX_POSITIONS = 256;

    // ---- surveys (loaded chunks only) ---------------------------------------------------------------------------------

    /**
     * Surveys one kind of resource around a loaded settlement. Only loaded columns are read; positions and counts are
     * bounded. Returns the site record to merge (or empty when the survey found nothing or could not run).
     */
    public static Optional<Site> survey(ServerLevel level, SettlementView v, SiteKind kind, RealmState s) {
        int radius = Math.min(RealmConfig.get(RealmConfig.SURVEY_RADIUS, 48), Math.max(16, v.radius() + 8));
        BlockPos anchor = v.anchor();
        if (!level.isLoaded(anchor)) return Optional.empty();
        List<Long> found = new ArrayList<>();
        String block = "";
        int count = 0, mature = 0;
        for (int dx = -radius; dx <= radius && found.size() < MAX_POSITIONS; dx += 1) {
            for (int dz = -radius; dz <= radius && found.size() < MAX_POSITIONS; dz += 1) {
                int x = anchor.getX() + dx, z = anchor.getZ() + dz;
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                switch (kind) {
                    case FARM -> {
                        for (int y = top; y >= top - 3; y--) {
                            BlockPos p = new BlockPos(x, y, z);
                            BlockState st = level.getBlockState(p);
                            if (st.getBlock() instanceof CropBlock crop && level.getBlockState(p.below()).is(Blocks.FARMLAND)) {
                                found.add(p.asLong()); count++;
                                if (crop.isMaxAge(st)) mature++;
                                block = key(st.getBlock());
                                break;
                            }
                        }
                    }
                    case GROVE -> {
                        for (int y = top; y >= top - 12; y--) {
                            BlockPos p = new BlockPos(x, y, z);
                            BlockState st = level.getBlockState(p);
                            if (st.is(BlockTags.LOGS) && isNatural(level, p)) { found.add(p.asLong()); count++; block = key(st.getBlock()); }
                            if (found.size() >= MAX_POSITIONS) break;
                        }
                    }
                    case QUARRY -> {
                        BlockPos p = new BlockPos(x, top - 1, z);
                        BlockState st = level.getBlockState(p);
                        if ((st.is(Blocks.STONE) || st.is(Blocks.ANDESITE) || st.is(Blocks.DIORITE) || st.is(Blocks.GRANITE)) && (dx * dx + dz * dz) > 64) {
                            found.add(p.asLong()); count++; block = key(st.getBlock());
                        }
                    }
                    case MINE -> {
                        for (int y = top - 2; y >= Math.max(level.getMinBuildHeight(), top - 24); y--) {
                            BlockPos p = new BlockPos(x, y, z);
                            BlockState st = level.getBlockState(p);
                            if (st.is(net.minecraftforge.common.Tags.Blocks.ORES)) { found.add(p.asLong()); count++; block = key(st.getBlock()); if (found.size() >= MAX_POSITIONS) break; }
                        }
                    }
                    case FISHERY, WELL -> {
                        BlockPos p = new BlockPos(x, top - 1, z);
                        var fluid = level.getFluidState(p);
                        if (fluid.is(Fluids.WATER) && fluid.isSource()) { found.add(p.asLong()); count++; block = "minecraft:water"; }
                    }
                    case PASTURE -> { }
                }
            }
        }
        if (kind == SiteKind.PASTURE) {
            var box = new net.minecraft.world.phys.AABB(anchor).inflate(radius, 16, radius);
            count = level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, box, a -> !a.isBaby()).size();
            if (count > 0) found.add(anchor.asLong());
        }
        if (kind == SiteKind.FISHERY && count < 20) return Optional.empty();
        if (kind == SiteKind.WELL && count < 1) return Optional.empty();
        if (count == 0) return Optional.empty();
        Site site = new Site();
        site.id = RealmState.stableId("site", v.id().toString(), kind.name());
        site.settlement = v.id();
        site.kind = kind;
        site.dimension = level.dimension().location().toString();
        site.center = anchor.asLong();
        site.capacity = kind == SiteKind.FISHERY || kind == SiteKind.WELL ? Math.min(count / 4, 64) : count;
        site.remaining = kind == SiteKind.FARM ? mature : site.capacity;
        site.positions = found;
        site.block = block;
        site.lastSurvey = s.clock;
        site.growthReadyAt = kind == SiteKind.FARM && mature < count ? s.clock + RealmState.DAY : s.clock;
        site.fingerprint = found.hashCode();
        return Optional.of(site);
    }

    static String key(Block block) {
        return String.valueOf(ForgeRegistries.BLOCKS.getKey(block));
    }

    /** A log with leaves above or beside it is a tree; a log in a wall is a building and is never surveyed. */
    static boolean isNatural(ServerLevel level, BlockPos log) {
        for (int i = 1; i <= 6; i++) {
            BlockPos up = log.above(i);
            BlockState st = level.getBlockState(up);
            if (st.is(BlockTags.LEAVES)) return true;
            if (!st.is(BlockTags.LOGS)) break;
        }
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) if (level.getBlockState(log.relative(dir)).is(BlockTags.LEAVES)) return true;
        return false;
    }

    /** Merges a fresh survey into the site record: the world is the authority, so counts never exceed what was observed. */
    static void mergeSurvey(RealmState s, Site fresh) {
        Site old = s.sites.get(fresh.id);
        if (old == null) { s.sites.put(fresh.id, fresh); return; }
        old.positions = fresh.positions;
        old.block = fresh.block;
        old.lastSurvey = fresh.lastSurvey;
        old.fingerprint = fresh.fingerprint;
        old.capacity = fresh.capacity;
        if (old.kind == SiteKind.FARM) old.remaining = Math.min(Math.max(old.remaining, fresh.remaining), fresh.capacity);
        else old.remaining = Math.min(old.remaining <= 0 && !old.depleted ? fresh.remaining : old.remaining, fresh.remaining);
        old.depleted = old.remaining <= 0 && old.kind == SiteKind.MINE;
    }

    // ---- world journal -------------------------------------------------------------------------------------------------

    /** Applies journaled edits of a chunk that is now loaded; a changed block is skipped (the world wins). */
    public static boolean applyJournal(ServerLevel level, RealmState s, long chunkKey) {
        String dim = level.dimension().location().toString();
        boolean changed = false;
        for (var it = s.worldEdits.values().iterator(); it.hasNext(); ) {
            WorldEdit e = it.next();
            if (!e.dimension.equals(dim)) continue;
            BlockPos pos = BlockPos.of(e.pos);
            if (net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4) != chunkKey || !level.isLoaded(pos)) continue;
            BlockState now = level.getBlockState(pos);
            if (key(now.getBlock()).equals(e.expected)) apply(level, pos, now, e.replacement);
            else {
                Site site = s.sites.get(e.site);
                if (site != null) site.positions.remove((Long) e.pos);
            }
            it.remove();
            changed = true;
        }
        return changed;
    }

    static void apply(ServerLevel level, BlockPos pos, BlockState now, String replacement) {
        if (replacement.equals("replant") && now.getBlock() instanceof CropBlock crop) {
            level.setBlock(pos, crop.getStateForAge(0), 3);
            return;
        }
        var block = ForgeRegistries.BLOCKS.getValue(ResourceLocation.tryParse(replacement));
        if (block != null) level.setBlock(pos, block.defaultBlockState(), 3);
    }

    // ---- execution ----------------------------------------------------------------------------------------------------

    /** Standing orders: every chain whose site exists and whose profession lives in the settlement gets one active order. */
    static void standingOrders(RealmState s, UUID settlement, UUID realm) {
        Set<String> professions = new HashSet<>();
        for (Person p : s.people.values()) if (settlement.equals(p.settlement) && p.status == PersonStatus.RESIDENT && p.adult) professions.add(p.profession);
        for (var chain : RealmDefinitions.active().chains().values()) {
            if (chain.site() != null && s.sites.values().stream().noneMatch(x -> settlement.equals(x.settlement) && x.kind == chain.site())) continue;
            if (!chain.professions().isEmpty() && chain.professions().stream().noneMatch(professions::contains) && !chain.professions().contains("any")) continue;
            boolean exists = s.orders.values().stream().anyMatch(o -> settlement.equals(o.settlement) && o.chain.equals(chain.id().toString())
                    && (o.status == OrderStatus.ACTIVE || o.status == OrderStatus.WAITING));
            if (exists) continue;
            WorkOrder o = new WorkOrder();
            o.id = UUID.randomUUID();
            o.settlement = settlement;
            o.realm = realm;
            o.chain = chain.id().toString();
            o.cyclesWanted = -1;
            o.priority = chain.priority();
            o.createdAt = s.clock;
            o.nextCycleAt = s.clock + chain.cycleTicks();
            o.reason = "standing";
            s.orders.put(o.id, o);
        }
    }

    /** Runs due cycles across settlements, at most {@code budget}, oldest due first. */
    static int run(MinecraftServer server, RealmState s, int budget, Effects fx) {
        List<WorkOrder> due = new ArrayList<>();
        for (WorkOrder o : s.orders.values())
            if ((o.status == OrderStatus.ACTIVE || o.status == OrderStatus.WAITING) && s.clock >= o.nextCycleAt && o.executorJob == null) due.add(o);
        due.sort(Comparator.comparingLong((WorkOrder o) -> o.nextCycleAt).thenComparing(o -> o.id));
        int ran = 0;
        for (WorkOrder o : due) {
            if (ran >= budget) break;
            var chain = RealmDefinitions.active().chains().get(ResourceLocation.tryParse(o.chain));
            if (chain == null) { o.status = OrderStatus.WAITING; o.waiting = "realm.mcakingdoms.production.wait.no_chain"; o.nextCycleAt = s.clock + RealmState.DAY; continue; }
            String waiting = cycle(server, s, o, chain, fx);
            ran++;
            if (waiting == null) {
                o.status = OrderStatus.ACTIVE;
                o.waiting = "";
                o.cyclesDone++;
                if (o.cyclesWanted > 0 && o.cyclesDone >= o.cyclesWanted) { o.status = OrderStatus.DONE; releaseWorkers(s, o); }
                Life life = s.life.get(o.settlement);
                long slowdown = life == null ? 100 : Math.max(25, life.productivityPercent);
                o.nextCycleAt = s.clock + chain.cycleTicks() * 100 / slowdown;
            } else {
                o.status = OrderStatus.WAITING;
                o.waiting = waiting;
                o.nextCycleAt = s.clock + Math.max(1_200, chain.cycleTicks() / 4);
                releaseWorkers(s, o);
            }
            fx.changed();
        }
        return ran;
    }

    static void releaseWorkers(RealmState s, WorkOrder o) {
        for (UUID w : o.workers) {
            Person p = s.people.get(w);
            if (p != null && o.id.equals(p.lease)) { p.lease = null; p.leaseKind = ""; }
        }
        o.workers.clear();
    }

    static boolean inTag(String item, String tag) {
        var it = RealmItems.item(item);
        var key = ResourceLocation.tryParse(tag);
        return it.isPresent() && key != null && it.get().builtInRegistryHolder().is(TagKey.create(Registries.ITEM, key));
    }

    /** Finds stacks in {@code stock} matching one ingredient, totalling {@code count}; empty when short. */
    static Optional<List<Stack>> pick(List<Stack> stock, RealmDefinitions.Ingredient ing, long count) {
        List<Stack> out = new ArrayList<>();
        long left = count;
        for (Stack st : stock) {
            if (left <= 0) break;
            if (!ing.matches(st.item, tag -> inTag(st.item, tag))) continue;
            long take = Math.min(left, st.count);
            out.add(st.withCount(take));
            left -= take;
        }
        return left > 0 ? Optional.empty() : Optional.of(out);
    }

    /**
     * One production cycle. Returns null when it ran, or the waiting reason (a translation key) when it could not; a
     * waiting cycle consumes nothing.
     */
    static String cycle(MinecraftServer server, RealmState s, WorkOrder o, RealmDefinitions.Chain chain, Effects fx) {
        // One producer per good and place: a chain whose output an active Townstead order of this settlement produces waits.
        if (TownsteadCooperation.townsteadProduces(server, s, o.settlement, chain.outputs().stream().map(RealmDefinitions.Ingredient::item).filter(java.util.Objects::nonNull).toList()))
            return "realm.mcakingdoms.production.wait.townstead_owns";
        // Workers: free adults of a fitting profession (or this order's current workers); captives, children, travellers
        // and soldiers are never spare labour, and the civilian floor is respected by the war planner.
        List<Person> crew = new ArrayList<>();
        for (Person p : s.people.values()) {
            if (crew.size() >= chain.workers()) break;
            if (!o.settlement.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT) continue;
            if (p.lease != null && !o.id.equals(p.lease) && !"work".equals(p.leaseKind)) continue;
            if (p.lease != null && !o.id.equals(p.lease)) continue; // working another order this cycle
            if (!chain.professions().isEmpty() && !chain.professions().contains("any") && !chain.professions().contains(p.profession)) continue;
            crew.add(p);
        }
        if (crew.size() < chain.workers()) return "realm.mcakingdoms.production.wait.workers";
        Site site = null;
        if (chain.site() != null) {
            for (Site x : s.sites.values()) if (o.settlement.equals(x.settlement) && x.kind == chain.site()) site = x;
            if (site == null) return "realm.mcakingdoms.production.wait.no_site";
            if (site.kind == SiteKind.FARM && site.remaining < chain.siteUnits() && s.clock >= site.growthReadyAt) {
                site.remaining = Math.min(site.capacity, site.remaining + site.replantPending);
                site.replantPending = 0;
            }
            if (site.kind == SiteKind.GROVE && site.replantPending > 0 && s.clock >= site.growthReadyAt) {
                site.remaining = Math.min(site.capacity, site.remaining + site.replantPending);
                site.replantPending = 0;
            }
            if (site.kind == SiteKind.FISHERY || site.kind == SiteKind.WELL || site.kind == SiteKind.PASTURE) {
                if (s.clock >= site.growthReadyAt) { site.remaining = site.capacity; site.growthReadyAt = s.clock + RealmState.DAY; }
            }
            if (site.remaining < chain.siteUnits()) return site.depleted ? "realm.mcakingdoms.production.wait.depleted" : "realm.mcakingdoms.production.wait.site";
        }
        List<Economy.Store> stores = new ArrayList<>(RealmService.settlementStores(s, o.settlement));
        stores.sort(Comparator.comparingInt(st -> st.kind == chain.store() ? 0 : 1));
        if (stores.isEmpty()) return "realm.mcakingdoms.production.wait.no_store";
        // Gather inputs, fuel and tools from the stores (exact stacks).
        Map<Economy.Store, List<Stack>> take = new LinkedHashMap<>();
        for (var ing : concat(chain.inputs(), chain.fuel())) {
            boolean ok = false;
            for (Economy.Store st : stores) {
                var found = pick(Stores.available(st), ing, ing.count());
                if (found.isPresent()) { take.computeIfAbsent(st, k -> new ArrayList<>()).addAll(found.get()); ok = true; break; }
            }
            if (!ok) return "realm.mcakingdoms.production.wait.inputs";
        }
        Map<Economy.Store, Stack> tools = new LinkedHashMap<>();
        for (var tool : chain.tools()) {
            boolean ok = false;
            for (Economy.Store st : stores) {
                for (Stack candidate : Stores.available(st)) {
                    if (!tool.matches(candidate.item, tag -> inTag(candidate.item, tag))) continue;
                    tools.put(st, candidate.withCount(1));
                    ok = true;
                    break;
                }
                if (ok) break;
            }
            if (!ok) return "realm.mcakingdoms.production.wait.tools";
        }
        // Outputs, reduced by hunger/grievance productivity, and recipe remainders.
        Life life = s.life.get(o.settlement);
        int productivity = life == null ? 100 : life.productivityPercent;
        List<Stack> outputs = new ArrayList<>();
        List<Stack> seedOut = new ArrayList<>();
        for (var out : chain.outputs()) {
            long n = Math.max(out.reserve() ? out.count() : 1, (long) out.count() * productivity / 100);
            Stack st = Stack.of(out.item(), n);
            outputs.add(st);
            if (out.reserve()) seedOut.add(st);
        }
        List<Stack> remainders = new ArrayList<>();
        for (var list : take.values()) for (Stack st : list) {
            if (st.item.endsWith("_bucket") && !st.item.equals("minecraft:bucket")) Stack.merge(remainders, List.of(Stack.of("minecraft:bucket", st.count)));
        }
        Economy.Store target = stores.get(0);
        List<Stack> arriving = new ArrayList<>(outputs);
        Stack.merge(arriving, remainders);
        // Simulate the whole cycle on copies before touching anything (all-or-nothing within the commit).
        if (!fitsAfter(target, take.getOrDefault(target, List.of()), arriving)) return "realm.mcakingdoms.production.wait.store_full";
        for (var e : take.entrySet()) Stores.take(e.getKey(), e.getValue());
        for (var e : tools.entrySet()) wear(e.getKey(), e.getValue(), chain.tools().get(0).wear());
        Stores.put(target, arriving);
        // Workers hold this order's lease while it runs; skill grows only from verified work.
        for (Person p : crew) {
            p.lease = o.id;
            p.leaseKind = "work";
            p.leaseSince = s.clock;
            p.skills.merge(chain.category(), 1, Integer::sum);
            o.workers.add(p.id);
        }
        if (site != null) harvest(server, s, site, chain.siteUnits(), fx);
        List<Stack> consumed = new ArrayList<>();
        take.values().forEach(l -> Stack.merge(consumed, l));
        s.record(o.realm, Economy.LedgerKind.PRODUCTION, "inputs " + RealmText.words(chain.category()), target.kind.name().toLowerCase(Locale.ROOT), outputs, 0, "", o.id,
                chain.id() + " consumed " + consumed);
        levy(s, o, target, outputs, seedOut);
        return null;
    }

    static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    static boolean fitsAfter(Economy.Store store, List<Stack> removed, List<Stack> added) {
        List<Stack> after = Stack.copyAll(store.contents);
        Stack.remove(after, removed);
        Stack.merge(after, added);
        return Stack.totalSlots(after) <= store.slots;
    }

    /** Wears one tool: its damage rises by {@code amount}; a tool at its durability breaks and leaves custody. */
    static void wear(Economy.Store store, Stack tool, int amount) {
        Stores.take(store, List.of(tool));
        if (tool.maxDamage <= 0) { Stores.put(store, List.of(tool)); return; }
        CompoundTag tag;
        try { tag = tool.nbt.isEmpty() ? new CompoundTag() : TagParser.parseTag(tool.nbt); }
        catch (com.mojang.brigadier.exceptions.CommandSyntaxException damaged) { tag = new CompoundTag(); }
        int damage = tag.getInt("Damage") + amount;
        if (damage >= tool.maxDamage) return; // broken: gone, as a broken tool is in play
        tag.putInt("Damage", damage);
        Stores.put(store, List.of(new Stack(tool.item, tag.toString(), 1, tool.max, tool.maxDamage)));
    }

    /** Takes units from a site: in the world now when loaded, otherwise through the journal at next load. */
    static void harvest(MinecraftServer server, RealmState s, Site site, int units, Effects fx) {
        site.remaining -= units;
        if (site.kind == SiteKind.FARM || site.kind == SiteKind.GROVE) {
            site.replantPending += units;
            site.growthReadyAt = s.clock + (site.kind == SiteKind.FARM ? RealmState.DAY : 3 * RealmState.DAY);
        }
        if (site.kind == SiteKind.MINE && site.remaining <= 0) {
            site.depleted = true;
            s.news(s.sovereignty.get(site.settlement), "realm.mcakingdoms.news.mine_depleted", Conflict.Visibility.REALM, "depleted|" + site.id, "");
        }
        if (site.kind == SiteKind.FISHERY || site.kind == SiteKind.WELL || site.kind == SiteKind.PASTURE) return;
        ServerLevel level = TravelService.level(server, site.dimension);
        int n = Math.min(units, site.positions.size());
        List<Long> taken = new ArrayList<>(site.positions.subList(0, n));
        // Farm plots stay (they are replanted); felled logs and mined blocks leave the site's positions.
        if (site.kind != SiteKind.FARM) site.positions.subList(0, n).clear();
        else { site.positions.subList(0, n).clear(); site.positions.addAll(taken); }
        for (int i = 0; i < taken.size(); i++) {
            long pos = taken.get(i);
            String replacement = switch (site.kind) {
                case FARM -> "replant";
                case GROVE -> i == taken.size() - 1 ? saplingFor(site.block) : "minecraft:air";
                case QUARRY -> "minecraft:air";
                case MINE -> "minecraft:stone";
                default -> "";
            };
            if (replacement.isEmpty()) continue;
            BlockPos p = BlockPos.of(pos);
            if (level != null && level.isLoaded(p)) {
                String expected = site.block;
                String rep = replacement;
                fx.later(srv -> {
                    BlockState now = level.getBlockState(p);
                    if (key(now.getBlock()).equals(expected) || (rep.equals("replant") && now.getBlock() instanceof CropBlock)) apply(level, p, now, rep);
                });
            } else if (s.worldEdits.size() < RealmState.EDITS) {
                WorldEdit e = new WorldEdit();
                e.id = UUID.randomUUID();
                e.site = site.id;
                e.dimension = site.dimension;
                e.pos = pos;
                e.expected = site.block;
                e.replacement = replacement;
                e.at = s.clock;
                s.worldEdits.put(e.id, e);
            }
        }
    }

    static String saplingFor(String log) {
        String sapling = log.replace("_log", "_sapling").replace("_stem", "_fungus");
        return ForgeRegistries.BLOCKS.containsKey(ResourceLocation.tryParse(sapling)) ? sapling : "minecraft:oak_sapling";
    }

    /**
     * The in-kind production levy on eligible net output: seed outputs and, while the settlement's food would last fewer
     * days than the ordinance protects, food are excluded; the rest is shared at the published rate with exact carry.
     */
    static void levy(RealmState s, WorkOrder o, Economy.Store from, List<Stack> outputs, List<Stack> seed) {
        if (o.realm == null) return;
        var ordinance = Fiscal.inForce(s, o.realm, s.clock).orElse(null);
        if (ordinance == null) return;
        Economy.Store treasury = RealmService.treasury(s, o.realm).orElse(null);
        if (treasury == null) return;
        boolean protectFood = PopulationService.foodDays(s, o.settlement) < ordinance.essentialReserveDays;
        List<Stack> eligible = new ArrayList<>();
        for (Stack out : outputs) {
            if (seed.stream().anyMatch(x -> x.sameKind(out))) continue;
            if (protectFood && RealmItems.nutrition(out) > 0) continue;
            eligible.add(out);
        }
        List<Stack> owed = Fiscal.productionLevy(s, o.realm, s.day(), eligible);
        if (owed.isEmpty()) return;
        if (!Stack.contains(Stores.available(from), owed) || !Stores.fits(treasury, owed)) return;
        Stores.move(from, treasury, owed);
        s.record(o.realm, Economy.LedgerKind.TAX, "production levy", "treasury", owed, 0, "", o.id, "in-kind levy");
    }

    /** Due surveys: one kind per settlement per pass, only while the settlement is loaded. */
    static void surveys(MinecraftServer server, RealmState s, SettlementView v) {
        ServerLevel level = server.getLevel(v.dimension());
        if (level == null || !level.isLoaded(v.anchor())) return;
        long since = s.cursors.getOrDefault("survey|" + v.id(), -RealmState.DAY);
        if (s.clock - since < RealmState.DAY / 2) return;
        int next = (int) (s.cursors.getOrDefault("survey.kind|" + v.id(), 0L) % SiteKind.values().length);
        SiteKind kind = SiteKind.values()[next];
        survey(level, v, kind, s).ifPresent(site -> mergeSurvey(s, site));
        s.cursors.put("survey.kind|" + v.id(), (long) next + 1);
        if (next == SiteKind.values().length - 1) s.cursors.put("survey|" + v.id(), s.clock);
    }

    public static Optional<SettlementView> view(MinecraftServer server, UUID settlement) {
        return McaKingdomsApi.get(server).getSettlement(settlement);
    }
}
