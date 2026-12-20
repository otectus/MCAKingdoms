package dev.otectus.mcakingdoms.client.warfare;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.otectus.mcakingdoms.client.HeraldryClient;
import dev.otectus.mcakingdoms.client.HeraldryRenderer;
import dev.otectus.mcakingdoms.warfare.domain.RoleCatalog;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.*;
import net.minecraftforge.client.event.EntityRenderersEvent;
import java.util.*;

/** Baked once per renderer reload. Attachment transforms come from the animated parent, including MCA. */
public final class CompanyLayer<T extends LivingEntity> extends ItemInHandLayer<T, HumanoidModel<T>> {
    private record Group(String bone, int dye, int tier, String condition) {}
    private record Part(String bone, int dye, int tier, String condition, ModelPart mesh) {}
    private record Kit(ResourceLocation texture, List<Part> parts, ItemStack hand) {}
    private record Colours(RoleCatalog.RoleFamily role, int tier, String land, int primary, int secondary, ResourceLocation icon) {}
    private final Map<RoleCatalog.RoleFamily, Kit> kits;
    private final ItemStack shield = new ItemStack(Items.SHIELD);
    private final Map<String, Colours> colours = new LinkedHashMap<>();

    private CompanyLayer(LivingEntityRenderer<T, HumanoidModel<T>> parent, Map<RoleCatalog.RoleFamily, Kit> kits) {
        super(parent, Minecraft.getInstance().getEntityRenderDispatcher().getItemInHandRenderer());
        this.kits = kits;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void install(EntityRenderersEvent.AddLayers event) {
        var kits = new EnumMap<RoleCatalog.RoleFamily, Kit>(RoleCatalog.RoleFamily.class);
        for (var role : RoleCatalog.RoleFamily.values()) kits.put(role, bake(role.key));
        for (String id : List.of("mcakingdoms:soldier", "mca:male_villager", "mca:female_villager")) {
            BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse(id)).ifPresent(type -> {
                Object candidate = event.getRenderer((EntityType)type);
                if (candidate instanceof LivingEntityRenderer renderer && renderer.getModel() instanceof HumanoidModel)
                    renderer.addLayer(new CompanyLayer(renderer, kits));
            });
        }
    }

    private static Kit bake(String key) {
        String root = "mcakingdoms:textures/entity/warfare/";
        List<Part> parts = new ArrayList<>();
        try (var reader = Minecraft.getInstance().getResourceManager().openAsReader(ResourceLocation.tryParse(root + key + ".json"))) {
            Map<Group, CubeListBuilder> groups = new LinkedHashMap<>();
            for (var element : JsonParser.parseReader(reader).getAsJsonArray()) {
                var p = element.getAsJsonArray();
                String filter = p.get(12).getAsString();
                if (!filter.isEmpty() && !filter.equals("repair")) filter = "mcakingdoms:" + filter;
                Group group = new Group(p.get(0).getAsString(), p.get(1).getAsInt(), p.get(11).getAsInt(), filter);
                groups.computeIfAbsent(group, ignored -> CubeListBuilder.create()).texOffs(p.get(2).getAsInt(), p.get(3).getAsInt())
                        .addBox(p.get(4).getAsFloat(), p.get(5).getAsFloat(), p.get(6).getAsFloat(),
                                p.get(7).getAsFloat(), p.get(8).getAsFloat(), p.get(9).getAsFloat(),
                                new CubeDeformation(p.get(10).getAsFloat()));
            }
            groups.forEach((group, cubes) -> {
                MeshDefinition mesh = new MeshDefinition();
                mesh.getRoot().addOrReplaceChild("part", cubes, PartPose.ZERO);
                parts.add(new Part(group.bone, group.dye, group.tier, group.condition,
                        LayerDefinition.create(mesh, 128, 128).bakeRoot().getChild("part")));
            });
        } catch (Exception ex) {
            com.mojang.logging.LogUtils.getLogger().error("Invalid uniform {}", key, ex);
        }
        return new Kit(ResourceLocation.tryParse(root + "role_" + key + ".png"), List.copyOf(parts), new ItemStack(Uniform.issued(RoleCatalog.familyOf(key))));
    }

    private void issued(T entity, HumanoidArm arm, ItemStack item, PoseStack pose, MultiBufferSource buffers, int light) {
        renderArmWithItem(entity, item, arm == HumanoidArm.RIGHT ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                : ItemDisplayContext.THIRD_PERSON_LEFT_HAND, arm, pose, buffers, light);
    }

    private Colours parse(String key) {
        if (colours.size() >= 256) colours.clear();
        String[] p = key.split(",", 6);
        if (p.length != 6) return null;
        try {
            var c = new Colours(RoleCatalog.familyOf(p[0]), Integer.parseInt(p[1]), p[2],
                    Integer.parseInt(p[3]), Integer.parseInt(p[4]), ResourceLocation.tryParse(p[5]));
            colours.put(key, c);
            return c;
        } catch (NumberFormatException ex) { return null; }
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, T entity, float swing,
                       float amount, float partial, float age, float yaw, float pitch) {
        if (!(entity instanceof Uniform unit) || entity.isInvisible()) return;
        String key = unit.uniform();
        if (key.isEmpty() && entity instanceof SoldierEntity soldier)
            key = soldier.roleId() + "," + soldier.tier() + ",,13024615,3950431,mcakingdoms:external";
        if (key.isEmpty()) return;
        Colours c = colours.get(key);
        if (c == null) c = parse(key);
        if (c == null) return;
        Kit kit = kits.get(c.role);
        if (!(entity instanceof SoldierEntity)) {
            HumanoidArm arm = entity.getMainArm();
            if (entity.getMainHandItem().isEmpty()) issued(entity, arm, kit.hand, pose, buffers, light);
            if (c.role == RoleCatalog.RoleFamily.LOCAL_WATCH && entity.getOffhandItem().isEmpty())
                issued(entity, arm.getOpposite(), shield, pose, buffers, light);
        }
        var model = getParentModel();
        var consumer = buffers.getBuffer(RenderType.entityCutout(kit.texture));
        for (var piece : kit.parts) {
            if (piece.tier > c.tier) continue;
            if (piece.condition.equals("repair")) {
                if (c.tier != 1 && (entity.getUUID().hashCode() & 3) != 0) continue;
            } else if (!piece.condition.isEmpty() && !c.land.equals(piece.condition)) continue;
            if (piece.bone.equals("head") && !entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) continue;
            ModelPart anchor = switch (piece.bone) {
                case "head" -> model.head;
                case "left_arm" -> model.leftArm;
                case "right_arm" -> model.rightArm;
                case "left_leg" -> model.leftLeg;
                case "right_leg" -> model.rightLeg;
                default -> model.body;
            };
            int rgb = piece.dye == 1 ? c.primary : piece.dye == 2 ? c.secondary : 0xffffff;
            pose.pushPose();
            anchor.translateAndRotate(pose);
            piece.mesh.render(pose, consumer, light, OverlayTexture.NO_OVERLAY,
                    ((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, 1f);
            pose.popPose();
        }
        if (c.icon != null && !c.land.isEmpty() && c.tier >= 2
                && Minecraft.getInstance().getEntityRenderDispatcher().distanceToSqr(entity) < 24 * 24) {
            pose.pushPose();
            model.leftArm.translateAndRotate(pose);
            pose.scale(1/16f, -1/16f, 1/16f);
            var crest = buffers.getBuffer(RenderType.entityCutoutNoCull(HeraldryRenderer.texture(c.icon)));
            HeraldryClient.Sigil.quad(pose, crest, -.85f, -1.85f, 2.85f, 1.85f, -2.82f, true, light, OverlayTexture.NO_OVERLAY);
            HeraldryClient.Sigil.quad(pose, crest, -.85f, -1.85f, 2.85f, 1.85f, 2.82f, false, light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
    }
}
