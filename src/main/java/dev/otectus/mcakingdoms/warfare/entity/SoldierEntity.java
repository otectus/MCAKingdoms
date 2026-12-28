package dev.otectus.mcakingdoms.warfare.entity;

import dev.otectus.mcakingdoms.warfare.MilitaryTargetPolicy;
import dev.otectus.mcakingdoms.warfare.domain.ForceModel;
import dev.otectus.mcakingdoms.warfare.domain.FormationEngine;
import dev.otectus.mcakingdoms.warfare.domain.RoleCatalog;
import dev.otectus.mcakingdoms.warfare.service.EncounterHandoffManager;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.*;

/**
 * Native Kingdoms soldier materialized strictly during active live encounters.
 * Supports all 9 roles x 3 tiers with finite ammunition/medical stock, throttled formation slots,
 * epoch fencing, and bound non-droppable service equipment (§6, §8, §9).
 */
public class SoldierEntity extends PathfinderMob implements RangedAttackMob, Uniform {
    private static final EntityDataAccessor<String> DATA_UNIFORM =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.STRING);

    public String uniform() { return entityData.get(DATA_UNIFORM); }
    public void uniform(String value) { entityData.set(DATA_UNIFORM, value); }

    private static final EntityDataAccessor<String> DATA_ROLE =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_TIER =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_POLITY =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_WITHDRAWING =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<String> DATA_STANCE =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_AMMO =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_MEDICAL =
            SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);

    private UUID soldierId;
    private UUID companyId;
    private UUID engagementId;
    private UUID polityId;
    private long representationEpoch;
    private boolean boundServiceEquipment = true;
    private int formationSlotIndex = 0;

    public SoldierEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 24.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.31D)
                .add(Attributes.ATTACK_DAMAGE, 4.0D)
                .add(Attributes.ARMOR, 4.0D)
                .add(Attributes.FOLLOW_RANGE, 32.0D);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(DATA_UNIFORM, "");
        this.entityData.define(DATA_ROLE, "mcakingdoms:line_guard");
        this.entityData.define(DATA_TIER, 1);
        this.entityData.define(DATA_POLITY, "");
        this.entityData.define(DATA_WITHDRAWING, false);
        this.entityData.define(DATA_STANCE, "READY");
        this.entityData.define(DATA_AMMO, 0);
        this.entityData.define(DATA_MEDICAL, 0);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        GroundPathNavigation nav = new GroundPathNavigation(this, level);
        nav.setCanOpenDoors(true);
        nav.setCanPassDoors(true);
        nav.setCanWalkOverFences(false);
        return nav;
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        this.goalSelector.addGoal(2, new MedicStabilizeGoal(this));
        this.goalSelector.addGoal(3, new RangedBowAttackGoal<>(this, 1.0D, 20, 15.0F) {
            @Override
            public boolean canUse() {
                return roleFamily() == RoleCatalog.RoleFamily.RANGED_GUARD && ammoCount() > 0 && super.canUse();
            }

            @Override
            public boolean canContinueToUse() {
                return roleFamily() == RoleCatalog.RoleFamily.RANGED_GUARD && ammoCount() > 0 && super.canContinueToUse();
            }
        });
        this.goalSelector.addGoal(4, new MeleeAttackGoal(this, 1.15D, false));
        this.goalSelector.addGoal(5, new FormationSlotGoal(this));
        this.goalSelector.addGoal(6, new WaterAvoidingRandomStrollGoal(this, 0.85D));
        this.goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(8, new RandomLookAroundGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
        this.targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(
                this, Mob.class, 10, true, false, this::canTargetSoldier));
    }

    private boolean canTargetSoldier(LivingEntity candidate) {
        var other = dev.otectus.mcakingdoms.warfare.service.VillagerDuty.combatant(candidate);
        if (other == null || isWithdrawing() || other.isWithdrawing()
                || !other.engagementId().equals(engagementId()) || Objects.equals(polityId, other.polityId())) return false;
        return MilitaryTargetPolicy.allowed(this, candidate);
    }

    @Override
    public void performRangedAttack(LivingEntity target, float distanceFactor) {
        if (ammoCount() <= 0) return;
        ItemStack bow = this.getMainHandItem();
        if (!bow.is(Items.BOW)) bow = new ItemStack(Items.BOW);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(this, bow, distanceFactor);
        double dx = target.getX() - this.getX();
        double dy = target.getY(0.333D) - arrow.getY();
        double dz = target.getZ() - this.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + horiz * 0.2D, dz, 1.6F, (float) (14 - this.level().getDifficulty().getId() * 4));
        this.playSound(SoundEvents.SKELETON_SHOOT, 1.0F, 1.0F / (this.getRandom().nextFloat() * 0.4F + 0.8F));
        this.level().addFreshEntity(arrow);
        setAmmoCount(ammoCount() - 1);
    }

    public void bindIdentity(UUID soldierId, UUID companyId, UUID engagementId, UUID polityId,
                             long representationEpoch, String roleId, int tier, boolean boundStock) {
        this.soldierId = Objects.requireNonNull(soldierId, "soldierId");
        this.companyId = Objects.requireNonNull(companyId, "companyId");
        this.engagementId = Objects.requireNonNull(engagementId, "engagementId");
        this.polityId = Objects.requireNonNull(polityId, "polityId");
        this.representationEpoch = representationEpoch;
        this.boundServiceEquipment = boundStock;

        RoleCatalog.RoleTierProfile profile = RoleCatalog.profile(roleId, tier);
        this.entityData.set(DATA_ROLE, profile.id());
        this.entityData.set(DATA_TIER, profile.tier());
        this.entityData.set(DATA_POLITY, polityId.toString());
        this.entityData.set(DATA_WITHDRAWING, false);
        this.entityData.set(DATA_STANCE, "READY");
        this.entityData.set(DATA_AMMO, profile.defaultAmmo());
        this.entityData.set(DATA_MEDICAL, profile.defaultMedicalStock());

        setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Uniform.issued(profile.family())));
        setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,
                profile.family() == RoleCatalog.RoleFamily.LOCAL_WATCH ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY);
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            this.setDropChance(slot, boundStock ? 0.0F : 0.085F);
        }
    }

    @Override
    protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
        if (!this.level().isClientSide && hand == net.minecraft.world.InteractionHand.MAIN_HAND) {
            RoleCatalog.RoleFamily family = roleFamily();
            net.minecraft.network.chat.Component roleLabel = net.minecraft.network.chat.Component.translatableWithFallback(
                    "warfare.mcakingdoms.soldier.role." + family.key, family.shortLabel);
            net.minecraft.network.chat.Component stanceLabel = net.minecraft.network.chat.Component.translatableWithFallback(
                    "warfare.mcakingdoms.soldier.stance." + stance().toLowerCase(Locale.ROOT), stance());
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                    "warfare.mcakingdoms.soldier.inspect",
                    "%s (T%s) · %s · Ammo %s · Medical %s",
                    roleLabel, tier(), stanceLabel, ammoCount(), medicalStock()));
        }
        return net.minecraft.world.InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    public RoleCatalog.RoleFamily roleFamily() { return RoleCatalog.familyOf(roleId()); }
    public Optional<UUID> soldierId() { return Optional.ofNullable(soldierId); }
    public Optional<UUID> companyId() { return Optional.ofNullable(companyId); }
    public Optional<UUID> engagementId() { return Optional.ofNullable(engagementId); }
    public UUID polityId() { return polityId; }
    public long representationEpoch() { return representationEpoch; }
    public String roleId() { return this.entityData.get(DATA_ROLE); }
    public int tier() { return this.entityData.get(DATA_TIER); }
    public boolean isWithdrawing() { return this.entityData.get(DATA_WITHDRAWING); }
    public String stance() { return this.entityData.get(DATA_STANCE); }
    public void setStance(String stance) { this.entityData.set(DATA_STANCE, stance == null ? "READY" : stance); }
    public int ammoCount() { return this.entityData.get(DATA_AMMO); }
    public void setAmmoCount(int v) { this.entityData.set(DATA_AMMO, Math.max(0, v)); }
    public int medicalStock() { return this.entityData.get(DATA_MEDICAL); }
    public void setMedicalStock(int v) { this.entityData.set(DATA_MEDICAL, Math.max(0, v)); }
    public int formationSlotIndex() { return formationSlotIndex; }
    public void setFormationSlotIndex(int idx) { this.formationSlotIndex = Math.max(0, idx); }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide && this.level() instanceof ServerLevel sl && this.tickCount % 20 == 5) {
            if (soldierId != null) {
                var state = WarfareStateData.get(sl.getServer()).current();
                var record = state.soldiers.get(soldierId);
                if (record == null || record.representationEpoch() != representationEpoch
                        || (record.representation() != ForceModel.RepresentationState.LIVE
                        && record.representation() != ForceModel.RepresentationState.PREPARING_LIVE)) {
                    this.discard();
                } else if (uniform().isEmpty() && state.polities.containsKey(polityId)) {
                    uniform(Uniform.describe(sl.getServer(), state.polities.get(polityId).kingdomId(), record.roleId(), record.tier()));
                } else if (record.fatigue() >= 75) {
                    this.entityData.set(DATA_STANCE, "FATIGUED");
                }
            }
        }
    }

    public void triggerOrderlyWithdrawal() {
        this.entityData.set(DATA_WITHDRAWING, true);
        this.entityData.set(DATA_STANCE, "RETURNING");
        this.setTarget(null);
        if (this.level() instanceof ServerLevel sl && engagementId != null && soldierId != null) {
            EncounterHandoffManager.recordLiveWithdrawal(sl.getServer(), engagementId, soldierId, representationEpoch);
        }
        this.discard();
    }

    @Override
    public void die(DamageSource source) {
        if (!this.level().isClientSide && this.level() instanceof ServerLevel sl
                && engagementId != null && soldierId != null) {
            EncounterHandoffManager.recordLiveCasualty(sl.getServer(), engagementId, soldierId, representationEpoch);
        }
        super.die(source);
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    protected boolean shouldDropLoot() {
        return !boundServiceEquipment;
    }

    @Override
    protected void dropCustomDeathLoot(DamageSource source, int lootingLevel, boolean hitByPlayer) {
        if (!boundServiceEquipment) {
            super.dropCustomDeathLoot(source, lootingLevel, hitByPlayer);
        }
    }

    @Override
    public boolean shouldDropExperience() {
        return false;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (soldierId != null) tag.putUUID("SoldierId", soldierId);
        if (companyId != null) tag.putUUID("CompanyId", companyId);
        if (engagementId != null) tag.putUUID("EngagementId", engagementId);
        if (polityId != null) tag.putUUID("PolityId", polityId);
        tag.putLong("RepEpoch", representationEpoch);
        tag.putString("Uniform", uniform());
        tag.putString("RoleId", roleId());
        tag.putInt("Tier", tier());
        tag.putBoolean("BoundStock", boundServiceEquipment);
        tag.putBoolean("Withdrawing", isWithdrawing());
        tag.putString("Stance", stance());
        tag.putInt("AmmoCount", ammoCount());
        tag.putInt("MedicalStock", medicalStock());
        tag.putInt("FormationSlot", formationSlotIndex);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        soldierId = tag.hasUUID("SoldierId") ? tag.getUUID("SoldierId") : null;
        companyId = tag.hasUUID("CompanyId") ? tag.getUUID("CompanyId") : null;
        engagementId = tag.hasUUID("EngagementId") ? tag.getUUID("EngagementId") : null;
        polityId = tag.hasUUID("PolityId") ? tag.getUUID("PolityId") : null;
        representationEpoch = tag.getLong("RepEpoch");
        uniform(tag.getString("Uniform"));
        if (tag.contains("RoleId")) this.entityData.set(DATA_ROLE, tag.getString("RoleId"));
        if (tag.contains("Tier")) this.entityData.set(DATA_TIER, Math.max(1, Math.min(3, tag.getInt("Tier"))));
        if (polityId != null) this.entityData.set(DATA_POLITY, polityId.toString());
        boundServiceEquipment = !tag.contains("BoundStock") || tag.getBoolean("BoundStock");
        this.entityData.set(DATA_WITHDRAWING, tag.getBoolean("Withdrawing"));
        if (tag.contains("Stance")) this.entityData.set(DATA_STANCE, tag.getString("Stance"));
        this.entityData.set(DATA_AMMO, Math.max(0, tag.getInt("AmmoCount")));
        this.entityData.set(DATA_MEDICAL, Math.max(0, tag.getInt("MedicalStock")));
        this.formationSlotIndex = Math.max(0, tag.getInt("FormationSlot"));
    }

    /** Stabilizes injured allies using finite medical supplies (never reverses death). */
    private static final class MedicStabilizeGoal extends Goal {
        private final SoldierEntity medic;
        private Mob patient;
        private int cooldown;
        private int repathTicks;

        private MedicStabilizeGoal(SoldierEntity medic) {
            this.medic = medic;
            this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (medic.roleFamily() != RoleCatalog.RoleFamily.MEDIC_BEARER || medic.medicalStock() <= 0 || medic.isWithdrawing()) {
                return false;
            }
            if (cooldown > 0) {
                cooldown--;
                return false;
            }
            List<Mob> nearby = medic.level().getEntitiesOfClass(
                    Mob.class, medic.getBoundingBox().inflate(10.0D),
                    m -> {
                        if (m == medic || !m.isAlive() || m.getHealth() >= m.getMaxHealth() - 1.0F) return false;
                        var unit = dev.otectus.mcakingdoms.warfare.service.VillagerDuty.combatant(m);
                        return unit != null && Objects.equals(unit.polityId(), medic.polityId())
                                && Objects.equals(unit.engagementId(), medic.engagementId());
                    });
            if (nearby.isEmpty()) return false;
            nearby.sort(Comparator.comparingDouble(medic::distanceToSqr));
            this.patient = nearby.get(0);
            return true;
        }

        @Override
        public boolean canContinueToUse() {
            return patient != null && patient.isAlive()
                    && patient.getHealth() < patient.getMaxHealth() - 0.5F
                    && medic.medicalStock() > 0 && !medic.isWithdrawing();
        }

        @Override
        public void start() {
            repathTicks = 0;
            if (patient != null && medic.medicalStock() > 0) {
                medic.getNavigation().moveTo(patient, 1.05D);
            }
        }

        @Override
        public void stop() {
            patient = null;
        }

        @Override
        public void tick() {
            if (patient == null || !patient.isAlive() || medic.medicalStock() <= 0) return;
            medic.getLookControl().setLookAt(patient, 30.0F, 30.0F);
            if (medic.distanceToSqr(patient) <= 6.25D) {
                patient.heal(6.0F);
                medic.setMedicalStock(medic.medicalStock() - 1);
                cooldown = 60;
                patient = null;
            } else if (++repathTicks >= 15 || !medic.getNavigation().isInProgress()) {
                repathTicks = 0;
                medic.getNavigation().moveTo(patient, 1.05D);
            }
        }
    }

    /** Throttled slot positioning toward the active company FieldOrder without tick-by-tick thrashing. */
    private static final class FormationSlotGoal extends Goal {
        private final SoldierEntity soldier;
        private int interval;

        private FormationSlotGoal(SoldierEntity soldier) {
            this.soldier = soldier;
            this.setFlags(EnumSet.of(Goal.Flag.MOVE));
        }

        @Override
        public boolean canUse() {
            if (soldier.isWithdrawing() || soldier.getTarget() != null || soldier.companyId().isEmpty()) {
                return false;
            }
            if (!(soldier.level() instanceof ServerLevel sl)) return false;
            return WarfareStateData.get(sl.getServer()).current().activeOrderForCompany(soldier.companyId().get()) != null;
        }

        @Override
        public boolean canContinueToUse() {
            return canUse();
        }

        @Override
        public void tick() {
            if (interval > 0) {
                interval--;
                return;
            }
            interval = 15;
            if (!(soldier.level() instanceof ServerLevel sl) || soldier.companyId().isEmpty()) return;
            UUID cid = soldier.companyId().get();
            var state = WarfareStateData.get(sl.getServer()).current();
            var order = state.activeOrderForCompany(cid);
            if (order != null) {
                var company = state.companies.get(cid);
                int size = company == null ? 1 : Math.max(1, company.soldierIds().size());
                boolean narrow = sl.getBlockState(soldier.blockPosition()).getCollisionShape(sl, soldier.blockPosition()).isEmpty()
                        && sl.getBlockState(soldier.blockPosition().north()).blocksMotion()
                        && sl.getBlockState(soldier.blockPosition().south()).blocksMotion();
                var slots = FormationEngine.computeSlots(order.formation(), size, order.facingYaw(), 1.5, narrow);
                int idx = Math.min(soldier.formationSlotIndex(), slots.size() - 1);
                if (idx >= 0) {
                    var slot = slots.get(idx);
                    double tx = order.targetX() + 0.5 + slot.dx();
                    double tz = order.targetZ() + 0.5 + slot.dz();
                    if (soldier.distanceToSqr(tx, order.targetY(), tz) > 2.25D) {
                        soldier.getNavigation().moveTo(tx, order.targetY(), tz, 1.0D);
                    }
                }
            }
        }
    }
}
