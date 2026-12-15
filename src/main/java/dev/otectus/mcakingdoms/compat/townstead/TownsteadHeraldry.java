package dev.otectus.mcakingdoms.compat.townstead;

import dev.otectus.mcakingdoms.api.CivicIdentityView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.SettlementView;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * The opt-in heraldry fallback (spec 11.1; {@code heraldryFallback}, off by default). When an MCA villager living in a
 * MCA: Kingdoms settlement equips a plain shield and no Townstead arms are proclaimed for that settlement's faction, the
 * shield takes the kingdom's mapped design ({@code mcakingdoms_townstead/livery}). Precedence: a decorated or named
 * shield is never touched (personal and local arms win); a settlement whose Townstead faction proclaims arms is left to
 * Townstead's own guard heraldry; with no mapped design nothing is invented. A painted shield is never repainted, so local
 * flags stay recognizable after a change of control. Painting grants no membership, enlistment or authority.
 */
public final class TownsteadHeraldry {
    private static final Map<MinecraftServer, TownsteadHeraldry> LISTENERS = new WeakHashMap<>();
    static final String MARK = "mcakingdoms_livery";
    private final MinecraftServer server;
    private final KingdomsService kingdoms;
    private final TownsteadServiceImpl townstead;
    private long painted;

    private TownsteadHeraldry(MinecraftServer server, KingdomsService kingdoms, TownsteadServiceImpl townstead) {
        this.server = server;
        this.kingdoms = kingdoms;
        this.townstead = townstead;
    }

    static TownsteadHeraldry listener(MinecraftServer server, KingdomsService kingdoms, TownsteadServiceImpl townstead) {
        TownsteadHeraldry listener = new TownsteadHeraldry(server, kingdoms, townstead);
        synchronized (LISTENERS) {
            LISTENERS.put(server, listener);
        }
        return listener;
    }

    static void unregister(MinecraftServer server) {
        TownsteadHeraldry listener;
        synchronized (LISTENERS) {
            listener = LISTENERS.remove(server);
        }
        if (listener != null) NeoForge.EVENT_BUS.unregister(listener);
    }

    static long painted(MinecraftServer server) {
        synchronized (LISTENERS) {
            TownsteadHeraldry listener = LISTENERS.get(server);
            return listener == null ? 0 : listener.painted;
        }
    }

    @SubscribeEvent
    public void equipped(LivingEquipmentChangeEvent event) {
        if (!TownsteadIntegrationConfig.HERALDRY_FALLBACK.get()) return;
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide() || entity.getServer() != server) return;
        if (event.getSlot() != EquipmentSlot.OFFHAND && event.getSlot() != EquipmentSlot.MAINHAND) return;
        ItemStack stack = event.getTo();
        if (!plain(stack)) return;
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (type == null || !type.getNamespace().equals("mca")) return;
        Optional<SettlementView> home = kingdoms.getCivicIdentity(entity).flatMap(CivicIdentityView::residenceSettlement).flatMap(kingdoms::getSettlement);
        if (home.isEmpty()) return;
        var design = TownsteadMappings.livery(home.get().kingdomId());
        if (design.isEmpty()) return;
        // Townstead's faction arms come first: its own guard heraldry paints plain shields where arms are proclaimed.
        if (townstead.states().usable(dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.READ_POLITICS)) {
            var dimension = home.get().dimension().location();
            for (int villageId : townstead.villageIds(home.get(), dimension)) {
                var faction = townstead.backendImpl().faction(server, dimension, villageId);
                if (faction.isPresent() && faction.get().emblem().isPresent()) return;
            }
        }
        paint(server, stack, design.get());
        painted++;
    }

    /** A shield with no pattern data, no base colour and no custom name: standard issue, nobody's personal arms. */
    static boolean plain(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.SHIELD) || stack.has(DataComponents.CUSTOM_NAME)) return false;
        if (stack.has(DataComponents.BASE_COLOR)) return false;
        BannerPatternLayers layers = stack.get(DataComponents.BANNER_PATTERNS);
        return layers == null || layers.layers().isEmpty();
    }

    static void paint(MinecraftServer server, ItemStack stack, TownsteadMappings.Livery design) {
        var registry = server.registryAccess().registryOrThrow(Registries.BANNER_PATTERN);
        BannerPatternLayers.Builder builder = new BannerPatternLayers.Builder();
        for (TownsteadMappings.Layer layer : design.layers()) {
            registry.getHolder(ResourceKey.create(Registries.BANNER_PATTERN, layer.pattern())).ifPresent(holder ->
                    builder.add(holder, DyeColor.byName(layer.color(), DyeColor.WHITE)));
        }
        stack.set(DataComponents.BANNER_PATTERNS, builder.build());
        stack.set(DataComponents.BASE_COLOR, DyeColor.byName(design.base(), DyeColor.WHITE));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(MARK, design.kingdom().toString()));
    }
}
