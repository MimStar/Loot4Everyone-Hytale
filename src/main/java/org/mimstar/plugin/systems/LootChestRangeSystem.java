package org.mimstar.plugin.systems;

import com.hypixel.hytale.builtin.worldgen.chunk.ChunkGenerator;
import com.hypixel.hytale.builtin.worldgen.chunk.ZoneBiomeResult;
import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.protocol.packets.interface_.EventTitleStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.worldgen.IWorldGen;
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.mimstar.plugin.Loot4Everyone;
import org.mimstar.plugin.components.PlayerLoot;
import org.mimstar.plugin.resources.LootChestConfig;
import org.mimstar.plugin.resources.LootChestTemplate;

import javax.annotation.Nonnull;
import java.awt.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class LootChestRangeSystem extends EntityTickingSystem<EntityStore> {

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer) {

        commandBuffer.run(deferredStore -> {
            try {
                Player player = archetypeChunk.getComponent(index, Player.getComponentType());
                PlayerLoot playerLoot = archetypeChunk.getComponent(index, Loot4Everyone.get().getPlayerLootcomponentType());
                PlayerRef playerRef = archetypeChunk.getComponent(index, PlayerRef.getComponentType());

                if (player == null || playerLoot == null || playerRef == null) return;

                playerLoot.incrementTimer();

                if (playerLoot.getTimer() < 20) {
                    return;
                }

                TransformComponent transformComponent = deferredStore.getComponent(player.getReference(), TransformComponent.getComponentType());

                assert transformComponent != null;

                Vector3d playerPos = transformComponent.getPosition();

                var world = player.getWorld();
                var chunkStore = world.getChunkStore();

                LootChestConfig lootChestConfig = chunkStore.getStore().getResource(Loot4Everyone.get().getLootChestConfigResourceType());

                long nextLootReset = lootChestConfig.getNextLootReset();
                int mode = lootChestConfig.getLootResetMode();

                if (mode != 0 && nextLootReset != -1) {

                    long currentTimestamp;
                    LocalDateTime baseTime;

                    if (mode == 1) {
                        WorldTimeResource worldTimeResource = world.getEntityStore().getStore().getResource(WorldTimeResource.getResourceType());
                        baseTime = worldTimeResource.getGameDateTime();
                    } else {
                        baseTime = LocalDateTime.now();
                    }
                    currentTimestamp = baseTime.atZone(ZoneId.systemDefault()).toEpochSecond();

                    if (currentTimestamp >= nextLootReset) {

                        LocalDateTime nextResetDateTime = baseTime
                                .plusDays(lootChestConfig.getNextLootResetDaysInterval())
                                .plusHours(lootChestConfig.getNextLootResetHoursInterval())
                                .plusMinutes(lootChestConfig.getNextLootResetMinutesInterval())
                                .plusSeconds(lootChestConfig.getNextLootResetSecondsInterval());

                        long newResetTimestamp = nextResetDateTime.atZone(ZoneId.systemDefault()).toEpochSecond();

                        lootChestConfig.setNextLootReset(newResetTimestamp);
                        LootResetManager.runGlobalReset(world.getEntityStore().getStore());

                        Loot4Everyone.LOGGER.atInfo().log("Reset happened!");
                    }
                }

                var spatialResourceType = BlockModule.get().getItemContainerSpatialResourceType();
                var spatial = chunkStore.getStore().getResource(spatialResourceType);

                List<Ref<ChunkStore>> objectList = SpatialResource.getThreadLocalReferenceList();
                spatial.getSpatialStructure().collect(playerPos, 5.0, objectList);

                if (!objectList.isEmpty()) {
                    Ref<ChunkStore> ref = objectList.getFirst();
                    if (ref.isValid()) {
                        BlockModule.BlockStateInfo blockInfo = ref.getStore().getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
                        if (blockInfo != null) {
                            Ref<ChunkStore> chunkRef = blockInfo.getSectionRef();
                            if (chunkRef.isValid()) {
                                ItemContainerBlock itemContainerState = ref.getStore().getComponent(ref, ItemContainerBlock.getComponentType());

                                if (itemContainerState != null) {
                                    LootChestTemplate lootChestTemplate = world.getChunkStore().getStore().getResource(Loot4Everyone.get().getlootChestTemplateResourceType());

                                    ChunkSection chunkSection = ref.getStore().getComponent(blockInfo.getSectionRef(), ChunkSection.getComponentType());

                                    Vector3i blockPosition = new Vector3i(
                                            ChunkUtil.worldCoordFromLocalCoord(chunkSection.getX(), ChunkUtil.xFromIndex(blockInfo.getIndex())),
                                            ChunkUtil.worldCoordFromLocalCoord(chunkSection.getY(), ChunkUtil.yFromIndex(blockInfo.getIndex())),
                                            ChunkUtil.worldCoordFromLocalCoord(chunkSection.getZ(), ChunkUtil.zFromIndex(blockInfo.getIndex()))
                                    );

                                    int x = blockPosition.x();
                                    int y = blockPosition.y();
                                    int z = blockPosition.z();

                                    if (lootChestTemplate.hasTemplate(x, y, z)) {

                                        if (!playerLoot.isDiscovered(x, y, z, world.getName())) {
                                            String dropListName = lootChestTemplate.getDropList(x, y, z);

                                            if ("undefined".equals(dropListName)) {
                                                IWorldGen iWorldGen = world.getChunkStore().getGenerator();
                                                int seed = (int) world.getWorldConfig().getSeed();
                                                String zoneName = "";
                                                if (iWorldGen instanceof ChunkGenerator chunkGenerator) {
                                                    ZoneBiomeResult result = chunkGenerator.getZoneBiomeResultAt(seed, x, z);
                                                    zoneName = result.getZoneResult().getZone().name(); // Ex: Zone1_Tier1
                                                }

                                                if (zoneName.contains("Tier5")){
                                                    int randomTier = ThreadLocalRandom.current().nextInt(1,5);
                                                    zoneName = zoneName.replace("Tier5","Tier" + randomTier);
                                                }
                                                else if (!zoneName.contains("Zone") || !zoneName.contains("Tier")){
                                                    int randomZone = ThreadLocalRandom.current().nextInt(1,5);
                                                    int randomTier = ThreadLocalRandom.current().nextInt(1,5);
                                                    zoneName = "Zone" + randomZone + "_Tier" + randomTier;
                                                }

                                                dropListName = zoneName.replace("_", "_Encounters_");

                                                lootChestTemplate.setDropList(x, y, z, dropListName);
                                            }

                                            playerLoot.setDiscovered(x, y, z, world.getName(), true);

                                            if (lootChestConfig.isMessageAppear()){
                                                EventTitleUtil.showEventTitleToPlayer(playerRef, Message.raw("New loot chest discovered!"), Message.raw(dropListName), EventTitleStyle.Major);
                                                int soundEventIndex = SoundEvent.getAssetMap().getIndex("SFX_Memories_Unlock_Local");
                                                if (soundEventIndex > 0) {
                                                    SoundUtil.playSoundEvent2dToPlayer(playerRef, soundEventIndex, SoundCategory.SFX);
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (lootChestConfig.isParticlesAppear()) {
                    List<Ref<ChunkStore>> objectList1 = SpatialResource.getThreadLocalReferenceList();
                    spatial.getSpatialStructure().collect(playerPos, 15.0, objectList1);
                    if (!objectList1.isEmpty()) {
                        for (Ref<ChunkStore> ref : objectList1) {
                            if (ref.isValid()) {
                                BlockModule.BlockStateInfo blockInfo = ref.getStore().getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
                                if (blockInfo != null) {
                                    Ref<ChunkStore> chunkRef = blockInfo.getSectionRef();
                                    if (chunkRef.isValid()) {
                                        ItemContainerBlock itemContainerState = ref.getStore().getComponent(ref, ItemContainerBlock.getComponentType());

                                        if (itemContainerState != null) {

                                            ChunkSection chunkSection = ref.getStore().getComponent(blockInfo.getSectionRef(), ChunkSection.getComponentType());

                                            Vector3i blockPosition = new Vector3i(
                                                    ChunkUtil.worldCoordFromLocalCoord(chunkSection.getX(), ChunkUtil.xFromIndex(blockInfo.getIndex())),
                                                    ChunkUtil.worldCoordFromLocalCoord(chunkSection.getY(), ChunkUtil.yFromIndex(blockInfo.getIndex())),
                                                    ChunkUtil.worldCoordFromLocalCoord(chunkSection.getZ(), ChunkUtil.zFromIndex(blockInfo.getIndex()))
                                            );

                                            int x = blockPosition.x();
                                            int y = blockPosition.y();
                                            int z = blockPosition.z();

                                            LootChestTemplate lootChestTemplate = world.getChunkStore().getStore().getResource(Loot4Everyone.get().getlootChestTemplateResourceType());

                                            if (lootChestTemplate.hasTemplate(x, y, z)) {

                                                if (playerLoot.isFirstTime(x, y, z, world.getName())) {
                                                    double particle_x = blockPosition.x() + 0.5;
                                                    double particle_y = blockPosition.y() + 1.5;
                                                    double particle_z = blockPosition.z() + 0.5;

                                                    String color = lootChestConfig.getParticlesColor();

                                                    if (color.startsWith("#")) {
                                                        color = color.substring(1);
                                                    }

                                                    byte r = (byte) Integer.parseInt(color.substring(0, 2), 16);
                                                    byte g = (byte) Integer.parseInt(color.substring(2, 4), 16);
                                                    byte b = (byte) Integer.parseInt(color.substring(4, 6), 16);

                                                    ParticleUtil.spawnParticleEffect("Chest_Sparks", new Vector3d(particle_x, particle_y, particle_z), 0, 0, 0, 1, new Color(r,g,b), Collections.singletonList(player.getReference()), commandBuffer);
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(Player.getComponentType());
    }
}