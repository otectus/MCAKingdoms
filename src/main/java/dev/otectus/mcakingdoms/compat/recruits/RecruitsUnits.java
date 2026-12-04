package dev.otectus.mcakingdoms.compat.recruits;

import com.talhanation.recruits.entities.AbstractRecruitEntity;
import dev.otectus.mcakingdoms.realm.world.UnitPort;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Recruits soldiers behind {@link UnitPort}, for Living Realms armies. Uses only members present in both Recruits 1.15.2
 * and 1.16.0 ({@code AbstractRecruitEntity#getOwnerUUID}); loaded by reflection from {@code RecruitsRealms} when Recruits is
 * installed. Villager Workers workers are Recruits entities too and are excluded: they are not soldiers.
 */
public final class RecruitsUnits implements UnitPort {
    public RecruitsUnits() {
        AbstractRecruitEntity.class.getName();
    }

    @Override
    public String provider() {
        return "recruits " + ModList.get().getModContainerById("recruits").map(m -> m.getModInfo().getVersion().toString()).orElse("?");
    }

    static boolean soldier(AbstractRecruitEntity e) {
        return !e.getClass().getName().startsWith("com.talhanation.workers.");
    }

    static Unit view(AbstractRecruitEntity e) {
        return new Unit(e.getUUID(), e.getOwnerUUID(), String.valueOf(ForgeRegistries.ENTITY_TYPES.getKey(e.getType())), e.blockPosition(), e.isAlive());
    }

    @Override
    public List<Unit> ownedNear(ServerLevel level, UUID owner, BlockPos pos, int radius) {
        List<Unit> out = new ArrayList<>();
        for (AbstractRecruitEntity e : level.getEntitiesOfClass(AbstractRecruitEntity.class, new AABB(pos).inflate(radius),
                x -> x.isAlive() && soldier(x) && owner.equals(x.getOwnerUUID()))) out.add(view(e));
        return out;
    }

    @Override
    public Optional<Unit> unit(ServerLevel level, UUID id) {
        return level.getEntity(id) instanceof AbstractRecruitEntity e && soldier(e) ? Optional.of(view(e)) : Optional.empty();
    }
}
