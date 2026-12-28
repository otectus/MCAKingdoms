package dev.otectus.mcakingdoms.warfare.service;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.compat.EntityFilters;
import dev.otectus.mcakingdoms.compat.mca.McaCompat;
import dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence;
import dev.otectus.mcakingdoms.core.SafeGround;
import dev.otectus.mcakingdoms.warfare.MilitaryTargetPolicy;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.*;

import static dev.otectus.mcakingdoms.warfare.domain.ForceModel.*;

/** Entity-side lease. The army owns orders. The villager owns all civilian data. */
public final class VillagerDuty {
    /** Cross-mod boolean contract: {@code true} in {@code persistentData} while a villager is on active kingdom duty. */
    public static final String KEY = "mcakingdoms:duty";
    /** Internal structured duty lease state; migrated automatically from legacy compound payloads at {@link #KEY}. */
    public static final String STATE_KEY = "mcakingdoms:duty_state";
    public static final String TAG_CRIME_DETAINED = "mcacrime:detained";
    public static final String TAG_KINGDOMS_DETAINED = "mcakingdoms:detained";
    private VillagerDuty() {}

    public record Combatant(UUID polityId, Optional<UUID> engagementId, boolean isWithdrawing, String stance) {}

    /** True if {@code entity} currently holds an active kingdom duty lease (boolean or legacy compound). */
    public static boolean isOnDuty(Entity entity) {
        return entity != null && isOnDuty(EntityFilters.peekPersistentData(entity));
    }

    public static boolean isOnDuty(CompoundTag persistent) {
        if (persistent == null || persistent.isEmpty()) return false;
        if (persistent.contains(STATE_KEY, Tag.TAG_COMPOUND)) return true;
        if (persistent.contains(KEY, Tag.TAG_COMPOUND)) return true;
        return persistent.getBoolean(KEY);
    }

    /**
     * Reads (and lazily migrates legacy compound-at-{@code mcakingdoms:duty}) duty state from {@code persistent},
     * ensuring the boolean contract {@code mcakingdoms:duty = true} is published whenever state is present.
     */
    public static CompoundTag dutyState(CompoundTag persistent) {
        if (persistent == null || persistent.isEmpty()) return null;
        if (persistent.contains(STATE_KEY, Tag.TAG_COMPOUND)) {
            if (!persistent.contains(KEY, Tag.TAG_BYTE) || !persistent.getBoolean(KEY)) {
                persistent.putBoolean(KEY, true);
            }
            return persistent.getCompound(STATE_KEY);
        }
        if (persistent.contains(KEY, Tag.TAG_COMPOUND)) {
            CompoundTag migrated = persistent.getCompound(KEY).copy();
            persistent.put(STATE_KEY, migrated);
            persistent.putBoolean(KEY, true);
            return migrated;
        }
        return null;
    }

    public static CompoundTag dutyState(Entity entity) {
        return entity == null ? null : dutyState(EntityFilters.peekPersistentData(entity));
    }

    public static void markOnDuty(CompoundTag persistent, CompoundTag state) {
        if (persistent == null || state == null) return;
        persistent.put(STATE_KEY, state);
        persistent.putBoolean(KEY, true);
    }

    public static void clearDuty(CompoundTag persistent) {
        if (persistent == null) return;
        persistent.remove(KEY);
        persistent.remove(STATE_KEY);
    }

    /** True when MCA: Crime or MCA: Kingdoms marks {@code entity} as detained/in custody. */
    public static boolean isDetained(Entity entity) {
        if (entity == null) return false;
        return isDetained(entity.getTags(), EntityFilters.peekPersistentData(entity));
    }

    public static boolean isDetained(Set<String> tags, CompoundTag persistent) {
        if (tags != null && (tags.contains(TAG_CRIME_DETAINED) || tags.contains(TAG_KINGDOMS_DETAINED))) {
            return true;
        }
        if (persistent == null || persistent.isEmpty()) return false;
        return hasTrueOrObjectMarker(persistent, TAG_CRIME_DETAINED)
                || hasTrueOrObjectMarker(persistent, TAG_KINGDOMS_DETAINED);
    }

    private static boolean hasTrueOrObjectMarker(CompoundTag persistent, String key) {
        if (!persistent.contains(key)) return false;
        return persistent.contains(key, Tag.TAG_BYTE) ? persistent.getBoolean(key) : true;
    }

    /** Releases duty cleanly when a villager converts (e.g., zombifies) so the converted mob does not stay on duty. */
    public static void onEntityConverted(Entity source, Entity outcome) {
        if (source != null) {
            CompoundTag sourceData = EntityFilters.peekPersistentData(source);
            if (isOnDuty(sourceData)) {
                CompoundTag tag = dutyState(sourceData);
                if (source.level() instanceof ServerLevel level && tag != null) {
                    releaseInterruptedDutyInState(level, tag, source.getUUID(), true);
                }
                clearDuty(sourceData);
                if (source instanceof Uniform uniform) uniform.uniform("");
            }
        }
        if (outcome != null) {
            CompoundTag outcomeData = EntityFilters.peekPersistentData(outcome);
            if (isOnDuty(outcomeData)) {
                clearDuty(outcomeData);
                if (outcome instanceof Uniform uniform) uniform.uniform("");
            }
        }
    }

    private static void releaseInterruptedDutyInState(
            ServerLevel level, CompoundTag tag, UUID entityUuid, boolean converted) {
        if (!tag.hasUUID("Soldier")) return;
        WarfareStateData data = WarfareStateData.get(level.getServer());
        if (!data.writable()) return;
        UUID soldierId = tag.getUUID("Soldier");
        WarfareState next = data.snapshot();
        SoldierRecord sr = next.soldiers.get(soldierId);
        if (sr == null) return;
        long nowTick = next.clock.simTick();
        SoldierStatus nextStatus = converted ? SoldierStatus.RECOVERING : SoldierStatus.WITHDRAWN;
        if (converted && sr.homeSettlementId() != null) {
            next.wounds.put(soldierId, new AftermathModel.WoundRecord(
                    soldierId, sr.homeSettlementId(), AftermathModel.WoundStatus.CONVALESCING,
                    nowTick, Math.addExact(nowTick, WarfareClock.TICKS_PER_DAY), false,
                    "duty_converted:" + soldierId + ":" + nowTick, 1L));
            if (entityUuid != null) {
                next.residentLeases.remove(entityUuid);
            }
        }
        next.servicePeople.remove(soldierId);
        next.soldiers.put(soldierId, sr.withStatusAndMetrics(
                        nextStatus, sr.readiness() - 10, sr.cohesion() - 10, sr.fatigue() + 15,
                        sr.morale() - 10, converted ? 0.35 : sr.healthRatio(),
                        converted ? "entity_converted" : "detained_release")
                .withRepresentation(null, RepresentationState.STRATEGIC, sr.representationEpoch()));
        if (tag.hasUUID("Battle")) {
            UUID battleId = tag.getUUID("Battle");
            EngagementModel.Engagement eng = next.engagements.get(battleId);
            if (eng != null && !eng.concluded()) {
                next.engagements.put(battleId, eng.withSides(
                        EncounterHandoffManager.removeSoldierFromEngagementSide(eng.attackers(), soldierId),
                        EncounterHandoffManager.removeSoldierFromEngagementSide(eng.defenders(), soldierId)));
                long ceasefireTicks = Math.max(1200L,
                        dev.otectus.mcakingdoms.warfare.WarfareConfig.get(
                                dev.otectus.mcakingdoms.warfare.WarfareConfig.Timing.CEASEFIRE_TICKS, 12000));
                EncounterHandoffManager.concludeLiveIfSideEliminatedInState(next, battleId, ceasefireTicks);
            }
        }
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(level.getServer(), next);
    }

    public static Combatant combatant(Entity e) {
        if (e instanceof SoldierEntity s) return new Combatant(s.polityId(), s.engagementId(), s.isWithdrawing(), s.stance());
        if (!(e instanceof Villager v)) return null;
        var t = dutyState(v);
        if (t == null || !t.hasUUID("Polity") || !t.hasUUID("Battle")) return null;
        return new Combatant(t.getUUID("Polity"), Optional.of(t.getUUID("Battle")), false, "READY");
    }

    static boolean installed() {
        return net.minecraftforge.fml.ModList.get().isLoaded("mca");
    }

    static boolean available(ServerLevel level, WarfareState state, SoldierRecord sr) {
        if (sr.source() == PersonnelSource.RESIDENT_LEASE) {
            UUID id = sr.linkedResidentUuid();
            if (id == null) return false;
            var lease = state.residentLeases.get(id);
            return lease != null && lease.active() && lease.soldierId().equals(sr.soldierId())
                    && level.getEntity(id) instanceof Villager v && eligible(v);
        }
        var person = state.servicePeople.get(sr.soldierId());
        if (person != null && (!installed() || person.snapshot().isEmpty())) return false;
        UUID id = person == null ? generatedId(sr) : person.uuid();
        for (var dimension : level.getServer().getAllLevels()) if (dimension.getEntity(id) != null) return false;
        return true;
    }

    static boolean eligible(Villager v) {
        boolean mcaVillager = installed()
                && "mca".equals(BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).getNamespace());
        if (mcaVillager) {
            if (McaFamilyEvidence.ageState(v).filter("ADULT"::equals).isEmpty()) return false;
            if (McaCompat.isVillagerFollowing(v)) return false;
        }
        if (isOnDuty(v) || isDetained(v)) return false;
        CompoundTag persistent = EntityFilters.peekPersistentData(v);
        boolean companionOrKept = persistent != null && (persistent.getBoolean("mcakingdoms:companion")
                || persistent.contains("mcakingdoms:lv_kept"));
        return v.isAlive() && !v.isBaby() && !v.isTrading() && !v.isPassenger() && !v.isVehicle()
                && !v.isNoAi() && !v.isLeashed() && !companionOrKept;
    }

    static UUID generatedId(SoldierRecord sr) {
        return WarfareIds.deterministic("service_person:" + sr.soldierId());
    }

    private static Villager create(ServerLevel level, BlockPos spot, SoldierRecord sr) throws ReflectiveOperationException {
        Class<?> factory = Class.forName(McaCompat.root().orElseThrow() + ".entity.VillagerFactory");
        Object builder = factory.getMethod("newVillager", Level.class).invoke(null, level);
        builder = factory.getMethod("withAge", int.class).invoke(builder, 0);
        builder = factory.getMethod("withName", String.class).invoke(builder, sr.callSign());
        builder = factory.getMethod("withPosition", double.class, double.class, double.class).invoke(builder, spot.getX() + .5, (double)spot.getY(), spot.getZ() + .5);
        Villager v = (Villager)factory.getMethod("build").invoke(builder);
        v.setUUID(generatedId(sr));
        v.finalizeSpawn(level, level.getCurrentDifficultyAt(spot), MobSpawnType.MOB_SUMMONED, null, null);
        v.setAge(0);
        v.setPersistenceRequired();
        return v;
    }

    static Villager deploy(ServerLevel level, WarfareState state, SoldierRecord sr, UUID polity, BlockPos spot, int slot) {
        boolean resident = sr.source() == PersonnelSource.RESIDENT_LEASE;
        var person = state.servicePeople.get(sr.soldierId());
        try {
            Villager v;
            if (resident) {
                if (!available(level, state, sr)) return null;
                v = (Villager)level.getEntity(sr.linkedResidentUuid());
            } else if (person == null) {
                v = create(level, spot, sr);
            } else {
                if (!available(level, state, sr)) return null;
                var tag = TagParser.parseTag(person.snapshot());
                if (!(EntityType.create(tag, level).orElse(null) instanceof Villager restored)
                        || !person.uuid().equals(restored.getUUID())) return null;
                v = restored;
            }
            if (!eligible(v) || !resident && !generatedId(sr).equals(v.getUUID())) return null;
            CompoundTag t = new CompoundTag();
            t.putUUID("Soldier", sr.soldierId());
            t.putUUID("Company", sr.companyId());
            t.putUUID("Battle", sr.currentEngagementId());
            t.putUUID("Polity", polity);
            t.putLong("Epoch", sr.representationEpoch());
            t.putInt("Slot", slot);
            t.putLong("Return", v.blockPosition().asLong());
            t.putBoolean("Resident", resident);
            t.putString("Kingdom", state.polities.get(polity).kingdomId());
            var profile = RoleCatalog.profile(sr.roleId(), sr.tier());
            t.putInt("Ammo", profile.defaultAmmo());
            t.putInt("Medical", profile.defaultMedicalStock());
            dress(v, t, sr, level);
            if (v.isSleeping()) v.stopSleeping();
            v.getNavigation().stop();
            v.setTarget(null);
            markOnDuty(v.getPersistentData(), t);
            v.moveTo(spot.getX() + .5, spot.getY(), spot.getZ() + .5, 0, 0);
            float health = (float)(v.getMaxHealth() * sr.healthRatio());
            v.setHealth(Math.max(1, resident ? Math.min(v.getHealth(), health) : health));
            if (!resident && !level.addFreshEntity(v)) return null;
            LogUtils.getLogger().info("Native duty type={} uuid={} soldier={} company={} epoch={}",
                    BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()), v.getUUID(), sr.soldierId(), sr.companyId(), sr.representationEpoch());
            return v;
        } catch (Exception | LinkageError failure) {
            LogUtils.getLogger().error("Cannot resolve service person {}", sr.soldierId(), failure);
            return null;
        }
    }

    private static void dress(Villager v, CompoundTag tag, SoldierRecord sr, ServerLevel level) {
        ((Uniform)v).uniform(Uniform.describe(level.getServer(), tag.getString("Kingdom"), sr.roleId(), sr.tier()));
    }

    /** Finish a loaded return before the proximity scheduler chooses the next active roster. */
    static void reconcileReturn(ServerLevel level, Villager v, WarfareStateData data) {
        var tag = dutyState(v);
        if (tag == null) return;
        if (isDetained(v)) {
            releaseForDetention(v);
            return;
        }
        var sr = data.current().soldiers.get(tag.getUUID("Soldier"));
        if (sr == null || sr.representation() != RepresentationState.STRATEGIC
                || sr.representationEpoch() < tag.getLong("Epoch")) return;
        if (tag.getBoolean("Resident")) {
            if (!v.getUUID().equals(sr.linkedResidentUuid())) return;
        } else {
            var person = data.current().servicePeople.get(sr.soldierId());
            if (person == null || !person.uuid().equals(v.getUUID()) || sr.status() == SoldierStatus.DEAD) return;
        }
        standDown(level, v, tag, sr, data);
    }

    /** Yields duty cleanly when MCA: Crime detains a villager without teleporting them out of custody. */
    private static void releaseForDetention(Villager v) {
        v.getNavigation().stop();
        v.setTarget(null);
        CompoundTag persistent = EntityFilters.peekPersistentData(v);
        CompoundTag tag = dutyState(persistent);
        if (v.level() instanceof ServerLevel level && tag != null) {
            releaseInterruptedDutyInState(level, tag, v.getUUID(), false);
        }
        clearDuty(persistent);
        if (v instanceof Uniform uniform) uniform.uniform("");
    }

    public static boolean tick(Villager v) {
        if (!(v.level() instanceof ServerLevel level)) return false;
        if (isDetained(v)) {
            if (isOnDuty(v)) releaseForDetention(v);
            return false;
        }
        var tag = dutyState(v);
        if (tag == null) {
            CompoundTag persistent = EntityFilters.peekPersistentData(v);
            if (persistent != null && persistent.getBoolean(KEY)) {
                // Stale boolean flag without structured duty state: clear so villager is never stuck on duty.
                clearDuty(persistent);
            }
            if (v.tickCount % 100 == 0 && persistent != null && persistent.getBoolean("mcakingdoms:military_lease")) {
                var store = WarfareStateData.get(level.getServer());
                var lease = store.current().residentLeases.get(v.getUUID());
                if (store.writable() && lease != null && !lease.active()) persistent.remove("mcakingdoms:military_lease");
            }
            return false;
        }
        var data = WarfareStateData.get(level.getServer());
        var state = data.current();
        var sr = state.soldiers.get(tag.getUUID("Soldier"));
        if (!data.writable() || sr == null) {
            if (data.writable() && sr == null) {
                clearDuty(v.getPersistentData());
                if (v instanceof Uniform uniform) uniform.uniform("");
                return false;
            }
            return true;
        }
        var person = state.servicePeople.get(sr.soldierId());
        if (tag.getBoolean("Resident")) {
            if (!v.getUUID().equals(sr.linkedResidentUuid())) return true;
        } else if (person == null || !person.uuid().equals(v.getUUID())) return true;
        else if (!person.snapshot().isEmpty() || person.epoch() != tag.getLong("Epoch") || sr.status() == SoldierStatus.DEAD) {
            v.discard();
            return true;
        }
        var eng = state.engagements.get(tag.getUUID("Battle"));
        if (eng == null || eng.concluded() || v.isBaby() || !sr.fitForDuty() || !eng.id().equals(sr.currentEngagementId())
                || sr.representationEpoch() != tag.getLong("Epoch")
                || sr.representation() != RepresentationState.LIVE) {
            if (v.tickCount % 20 == 0) standDown(level, v, tag, sr, data);
            return true;
        }
        if (((Uniform)v).uniform().isEmpty() || v.tickCount % 100 == 0) dress(v, tag, sr, level);
        if ((v.tickCount + v.getId()) % 10 == 0) orders(v, tag, sr, state);
        v.getNavigation().tick();
        v.getMoveControl().tick();
        v.getLookControl().tick();
        v.getJumpControl().tick();
        return true;
    }

    private static void standDown(ServerLevel level, Villager v, CompoundTag tag, SoldierRecord sr, WarfareStateData data) {
        v.getNavigation().stop();
        v.setTarget(null);
        if (tag.getBoolean("Resident")) {
            var origin = BlockPos.of(tag.getLong("Return"));
            if (v.isPassenger()) v.stopRiding();
            if (!level.isLoaded(origin)) {
                // Returning an already resolved person is an explicit teleport, never a census search.
                level.getChunkAt(origin);
                return;
            }
            var home = SafeGround.find(level, origin, 6);
            if (home.isEmpty()) {
                var town = data.current().settlements.get(sr.homeSettlementId());
                if (town != null) home = SafeGround.find(level, new BlockPos(town.anchorX(), town.anchorY(), town.anchorZ()), 8);
                if (home.isEmpty()) home = SafeGround.find(level, v.blockPosition(), 4);
            }
            if (home.isEmpty()) return;
            var pos = home.get();
            v.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            clearDuty(v.getPersistentData());
            ((Uniform)v).uniform("");
            var lease = data.current().residentLeases.get(v.getUUID());
            if (lease == null || !lease.active()) v.getPersistentData().remove("mcakingdoms:military_lease");
            if (sr.fitForDuty() && v.getHealth() < v.getMaxHealth()) {
                var next = data.snapshot();
                next.soldiers.put(sr.soldierId(), sr.withStatusAndMetrics(sr.status(), sr.readiness(),
                        sr.cohesion(), sr.fatigue(), sr.morale(), v.getHealth() / v.getMaxHealth(), null));
                data.commit(level.getServer(), next);
            }
            return;
        }
        var person = data.current().servicePeople.get(sr.soldierId());
        if (person != null && (!person.uuid().equals(v.getUUID()) || !person.snapshot().isEmpty()
                || person.epoch() != tag.getLong("Epoch"))) {
            if (person.uuid().equals(v.getUUID())) v.discard();
            return;
        }
        if (v.isPassenger()) v.stopRiding();
        var next = data.snapshot();
        CompoundTag snapshot = new CompoundTag();
        clearDuty(v.getPersistentData());
        try {
            if (!v.save(snapshot)) return;
        } finally {
            markOnDuty(v.getPersistentData(), tag);
        }
        next.servicePeople.put(sr.soldierId(), new WarfareState.ServicePerson(v.getUUID(), snapshot.toString(), tag.getLong("Epoch")));
        if (sr.fitForDuty() && sr.representationEpoch() <= tag.getLong("Epoch") + 1) next.soldiers.put(sr.soldierId(), sr.withStatusAndMetrics(sr.status(),
                sr.readiness(), sr.cohesion(), sr.fatigue(), sr.morale(), v.getHealth() / v.getMaxHealth(), null));
        if (data.commit(level.getServer(), next)) {
            clearDuty(v.getPersistentData());
            v.discard();
        }
    }

    public static boolean casualty(Villager v) {
        if (!(v.level() instanceof ServerLevel level)) return false;
        var tag = dutyState(v);
        if (tag == null) return false;
        var id = tag.getUUID("Soldier");
        var server = level.getServer();
        EncounterHandoffManager.recordLiveCasualty(server, tag.getUUID("Battle"), id, tag.getLong("Epoch"));
        var data = WarfareStateData.get(server);
        var sr = data.current().soldiers.get(id);
        if (sr == null || sr.status() == SoldierStatus.DEAD) {
            clearDuty(v.getPersistentData());
            if (v instanceof Uniform uniform) uniform.uniform("");
            return false;
        }
        v.setHealth(Math.max(1, v.getMaxHealth() * .35f));
        v.clearFire();
        if (sr.status() == SoldierStatus.RECOVERING) standDown(level, v, tag, sr, data);
        return true;
    }

    private static void orders(Villager v, CompoundTag t, SoldierRecord sr, WarfareState state) {
        var role = RoleCatalog.familyOf(sr.roleId());
        var allies = t.getUUID("Polity");
        LivingEntity enemy = null, patient = null;
        double range = 32 * 32, aidRange = 100;
        for (Mob other : v.level().getEntitiesOfClass(Mob.class, v.getBoundingBox().inflate(32))) {
            if (other == v || !other.isAlive()) continue;
            var unit = combatant(other);
            if (unit == null || !unit.engagementId().equals(Optional.of(sr.currentEngagementId()))) continue;
            double d = v.distanceToSqr(other);
            if (allies.equals(unit.polityId())) {
                if (d < aidRange && other.getHealth() < other.getMaxHealth() - 1) {
                    aidRange = d;
                    patient = other;
                }
            } else if (d < range && MilitaryTargetPolicy.allowed(v, other) && v.hasLineOfSight(other)) {
                range = d;
                enemy = other;
            }
        }
        if (patient != null && role == RoleCatalog.RoleFamily.MEDIC_BEARER && t.getInt("Medical") > 0
                && v.level().getGameTime() >= t.getLong("AidAt")) {
            if (aidRange > 6.25) v.getNavigation().moveTo(patient, 1.05);
            else {
                patient.heal(6);
                t.putInt("Medical", t.getInt("Medical") - 1);
                t.putLong("AidAt", v.level().getGameTime() + 60);
            }
            return;
        }
        if (enemy != null) {
            v.getLookControl().setLookAt(enemy, 30, 30);
            boolean ranged = role.ranged && t.getInt("Ammo") > 0;
            if (range > (ranged ? 225 : 4)) v.getNavigation().moveTo(enemy, 1.15);
            else {
                v.getNavigation().stop();
                if ((v.tickCount + v.getId()) % 20 != 0) return;
                v.swing(InteractionHand.MAIN_HAND);
                if (ranged) {
                    var arrow = ProjectileUtil.getMobArrow(v, new ItemStack(Items.ARROW), 1f);
                    arrow.shoot(enemy.getX() - v.getX(), enemy.getY(.333) - arrow.getY() + Math.sqrt(range) * .2,
                            enemy.getZ() - v.getZ(), 1.6f, 14 - v.level().getDifficulty().getId() * 4);
                    if (v.level().addFreshEntity(arrow)) t.putInt("Ammo", t.getInt("Ammo") - 1);
                } else {
                    float damage = switch (role) {
                        case LOCAL_WATCH -> 9;
                        case ENGINEER -> 13;
                        case LINE_GUARD, MOUNTED_PATROL, OFFICER_STANDARD -> 10;
                        default -> 4;
                    };
                    enemy.hurt(v.damageSources().mobAttack(v), damage);
                }
            }
            return;
        }
        var order = state.activeOrderForCompany(sr.companyId());
        if (order != null) {
            var company = state.companies.get(sr.companyId());
            if (company == null) return;
            var slots = FormationEngine.computeSlots(order.formation(), Math.max(1, company.soldierIds().size()), order.facingYaw(), 1.5, false);
            var slot = slots.get(Math.min(t.getInt("Slot"), slots.size() - 1));
            double x = order.targetX() + .5 + slot.dx(), z = order.targetZ() + .5 + slot.dz();
            if (v.distanceToSqr(x, order.targetY(), z) > 2.25) v.getNavigation().moveTo(x, order.targetY(), z, 1);
        }
    }
}
