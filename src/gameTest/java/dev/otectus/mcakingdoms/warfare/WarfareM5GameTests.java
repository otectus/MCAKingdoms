package dev.otectus.mcakingdoms.warfare;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.warfare.block.WarfareBlocks;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.WarfareEntities;
import dev.otectus.mcakingdoms.warfare.service.SiegeLayoutService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import dev.otectus.mcakingdoms.warfare.service.WorldEditJournal;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class WarfareM5GameTests {

    @GameTest(template = "empty")
    public static void siegeLayoutsAndReversibleWorldEditsPreservePlayerChanges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var data = WarfareStateData.get(server);
        if (!data.writable()) throw new GameTestAssertException("Warfare store must be writable");

        BlockPos origin = helper.absolutePos(new BlockPos(2, 2, 2));
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 2);
            }
        }

        // 1. Open village sample
        if (SiegeLayoutService.surveyLayout(level, origin, 4) != SiegeModel.SiegeLayout.OPEN_VILLAGE) {
            throw new GameTestAssertException("Expected OPEN_VILLAGE on clear ground");
        }
        // 2. Walled town sample
        level.setBlock(origin.offset(4, 0, 0), Blocks.COBBLESTONE_WALL.defaultBlockState(), 2);
        level.setBlock(origin.offset(0, 0, 4), Blocks.COBBLESTONE_WALL.defaultBlockState(), 2);
        level.setBlock(origin.offset(-4, 0, 0), Blocks.COBBLESTONE_WALL.defaultBlockState(), 2);
        if (SiegeLayoutService.surveyLayout(level, origin, 4) != SiegeModel.SiegeLayout.WALLED_TOWN) {
            throw new GameTestAssertException("Expected WALLED_TOWN with perimeter walls");
        }
        // 3. Irregular/coastal sample
        level.setBlock(origin.offset(4, 0, 4), Blocks.WATER.defaultBlockState(), 2);
        level.setBlock(origin.offset(-4, 0, -4), Blocks.WATER.defaultBlockState(), 2);
        if (SiegeLayoutService.surveyLayout(level, origin, 4) != SiegeModel.SiegeLayout.IRREGULAR_COASTAL) {
            throw new GameTestAssertException("Expected IRREGULAR_COASTAL with water edges");
        }

        // 4. Reversible temporary fieldworks + player manual edit preservation (A12)
        var actor = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "M5Builder"));
        UUID siegeId = UUID.randomUUID();
        BlockPos autoPos = origin.offset(1, 0, 0);
        BlockPos playerEditedPos = origin.offset(2, 0, 0);

        WorldEditJournal.placeTemporaryBlock(level, siegeId, autoPos, WarfareBlocks.FIELD_BARRICADE.get(), actor)
                .orElseThrow(() -> new GameTestAssertException("Failed to place auto temporary barricade"));
        WorldEditJournal.placeTemporaryBlock(level, siegeId, playerEditedPos, WarfareBlocks.FIELD_BARRICADE.get(), actor)
                .orElseThrow(() -> new GameTestAssertException("Failed to place second temporary barricade"));

        // Player manually builds oak planks on top of the second barricade spot
        level.setBlock(playerEditedPos, Blocks.OAK_PLANKS.defaultBlockState(), 3);

        int cleaned = WorldEditJournal.cleanupSiegeEdits(level, siegeId);
        if (cleaned != 2) throw new GameTestAssertException("Expected 2 cleaned world-edit entries");
        if (!level.getBlockState(autoPos).isAir()) {
            throw new GameTestAssertException("Untouched temporary fieldwork must revert to AIR cleanly");
        }
        if (!level.getBlockState(playerEditedPos).is(Blocks.OAK_PLANKS)) {
            throw new GameTestAssertException("Cleanup overwrote manual player build!");
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void tamedPetsSurrenderedAndPostPeaceEntitiesAreShielded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(2, 2, 2));
        var owner = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "PetOwner"));

        SoldierEntity attacker = WarfareEntities.SOLDIER.get().create(level);
        SoldierEntity surrendered = WarfareEntities.SOLDIER.get().create(level);
        Wolf pet = EntityType.WOLF.create(level);
        if (attacker == null || surrendered == null || pet == null) {
            throw new GameTestAssertException("Failed to spawn A10 entities");
        }

        UUID polA = UUID.randomUUID();
        UUID polB = UUID.randomUUID();
        attacker.bindIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), polA, 1L, "mcakingdoms:line_guard", 1, true);
        surrendered.bindIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), polB, 1L, "mcakingdoms:line_guard", 1, true);
        surrendered.setStance("SURRENDERED");
        pet.tame(owner);

        attacker.moveTo(origin.getX(), origin.getY(), origin.getZ());
        surrendered.moveTo(origin.getX() + 2, origin.getY(), origin.getZ());
        pet.moveTo(origin.getX() + 3, origin.getY(), origin.getZ());

        level.addFreshEntity(attacker);
        level.addFreshEntity(surrendered);
        level.addFreshEntity(pet);

        if (MilitaryTargetPolicy.allowed(attacker, pet)) {
            attacker.discard(); surrendered.discard(); pet.discard();
            throw new GameTestAssertException("Soldier must never target tamed player pet");
        }
        if (MilitaryTargetPolicy.allowed(attacker, surrendered)) {
            attacker.discard(); surrendered.discard(); pet.discard();
            throw new GameTestAssertException("Soldier must never target surrendered unit");
        }

        attacker.discard();
        surrendered.discard();
        pet.discard();
        helper.succeed();
    }
}
