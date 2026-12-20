package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Standalone faces use the same uniform layer as MCA. */
public final class SoldierRenderer extends HumanoidMobRenderer<SoldierEntity, HumanoidModel<SoldierEntity>> {
    private static final ResourceLocation[] PEOPLE = new ResourceLocation[8];
    static {
        for (int i = 0; i < PEOPLE.length; i++) {
            String face = i == 0 ? "soldier_default" : "person_" + i;
            PEOPLE[i] = ResourceLocation.tryParse("mcakingdoms:textures/entity/warfare/" + face + ".png");
        }
    }

    public SoldierRenderer(EntityRendererProvider.Context context) {
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
        // Each uniform fully encloses the torso and both legs. Keep their animation pivots.
        model.body.visible = model.leftLeg.visible = model.rightLeg.visible = model.hat.visible = false;
    }

    @Override
    public ResourceLocation getTextureLocation(SoldierEntity entity) {
        return PEOPLE[Math.floorMod(entity.getUUID().hashCode(), PEOPLE.length)];
    }
}
