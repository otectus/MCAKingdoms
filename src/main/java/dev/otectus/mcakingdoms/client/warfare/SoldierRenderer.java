package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.warfare.domain.RoleCatalog;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.Map;

/**
 * Humanoid renderer for Kingdoms-owned {@link SoldierEntity} instances,
 * selecting distinct original textures for all 9 soldier roles.
 */
public final class SoldierRenderer extends HumanoidMobRenderer<SoldierEntity, HumanoidModel<SoldierEntity>> {
    private static final ResourceLocation DEFAULT_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "textures/entity/warfare/soldier_default.png");
    private static final Map<RoleCatalog.RoleFamily, ResourceLocation> ROLE_TEXTURES = new EnumMap<>(RoleCatalog.RoleFamily.class);

    static {
        for (RoleCatalog.RoleFamily f : RoleCatalog.RoleFamily.values()) {
            ROLE_TEXTURES.put(f, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "textures/entity/warfare/role_" + f.key + ".png"));
        }
    }

    public SoldierRenderer(EntityRendererProvider.Context context) {
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
    }

    @Override
    public ResourceLocation getTextureLocation(SoldierEntity entity) {
        return ROLE_TEXTURES.getOrDefault(entity.roleFamily(), DEFAULT_TEXTURE);
    }
}
