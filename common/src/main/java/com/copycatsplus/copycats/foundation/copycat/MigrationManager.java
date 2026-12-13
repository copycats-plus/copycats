package com.copycatsplus.copycats.foundation.copycat;

import com.copycatsplus.copycats.CCBlockEntityTypes;
import com.copycatsplus.copycats.CCBlocks;
import com.copycatsplus.copycats.Copycats;
import com.copycatsplus.copycats.config.CCConfigs;
import com.copycatsplus.copycats.foundation.copycat.multistate.MultiStateCopycatBlock;
import com.copycatsplus.copycats.foundation.copycat.multistate.MultiStateCopycatBlockEntity;
import com.simibubi.create.AllBlockEntityTypes;
import com.tterrag.registrate.util.entry.RegistryEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

import java.util.stream.Collectors;

public class MigrationManager {
    public static boolean migrationDisabled() {
        return CCConfigs.safeGetter(() -> CCConfigs.common().disableMigration.get(), false).get();
    }

    public static StructureBlockInfo migrateStructure(StructureBlockInfo info) {
        if (migrationDisabled()) return info;

        BlockState state = info.state();
        CompoundTag nbt = info.nbt();
        if (state.getBlock() instanceof MultiStateCopycatBlock mscb && nbt != null && nbt.contains("Material")) {
            BlockPos pos = info.pos();
            // No Level exists at palette stage: a freshly created BlockEntity has no
            // Level attached until it is placed in the world, so deriving registry
            // access from it NPEs in getLevel().registryAccess() (#414). Transform the
            // raw NBT directly instead (as Create keeps raw NBT until placement),
            // deferring BlockEntity load/validation to placement, where a Level exists.
            // Material is parsed with the builtin block lookup, the same fallback
            // Create's SyncedBlockEntity uses when level == null.
            MultiStateCopycatBlockEntity multiBe = CCBlockEntityTypes.MULTI_STATE_COPYCAT.create(pos, state);
            String firstProperty = multiBe.getMaterialItemStorage().getAllProperties().stream()
                    .filter(prop -> mscb.partExists(state, prop))
                    .findFirst()
                    .orElse(null);
            if (firstProperty == null) {
                Copycats.LOGGER.error("Failed to convert block({}) at @{} to a multistate copycat: no valid properties found",
                        state.getBlock().builtInRegistryHolder().key().location(), pos.toShortString());
            }
            BlockState material = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), nbt.getCompound("Material"));
            CompoundTag materialData = new CompoundTag();
            for (String property : multiBe.getMaterialItemStorage().getAllProperties()) {
                boolean exists = mscb.partExists(state, property);
                CompoundTag entry = new CompoundTag();
                entry.put("material", NbtUtils.writeBlockState(exists ? material
                        : multiBe.getMaterialItemStorage().getMaterialItem(property).material()));
                if (property.equals(firstProperty)) {
                    CompoundTag item = nbt.getCompound("Item").copy();
                    if (item.contains("id"))
                        item.putInt("count", 1);
                    entry.put("consumedItem", item);
                } else {
                    entry.put("consumedItem", new CompoundTag());
                }
                entry.putBoolean("enableCT", true);
                materialData.put(property, entry);
            }
            CompoundTag migrated = new CompoundTag();
            migrated.putString("id", CCBlockEntityTypes.MULTI_STATE_COPYCAT.getId().toString());
            migrated.put("material_data", materialData);
            return new StructureTemplate.StructureBlockInfo(pos, state, migrated);
        } else if (state.getBlock() instanceof CCCopycatBlock &&
                nbt != null &&
                nbt.contains("id") &&
                nbt.getString("id").equals(AllBlockEntityTypes.COPYCAT.getId().toString())) {
            BlockPos pos = info.pos();
            // Same NBT format under the new BlockEntity type: rewrite the raw tag
            // (see above) instead of round-tripping through a level-less BlockEntity.
            CompoundTag migrated = nbt.copy();
            migrated.putString("id", CCBlockEntityTypes.COPYCAT.getId().toString());
            return new StructureTemplate.StructureBlockInfo(pos, state, migrated);
        }
        return info;
    }

    public static BlockEntity migrateBlockEntity(LevelChunk chunk, BlockEntity blockEntity) {
        if (migrationDisabled()) return blockEntity;

        BlockPos pos = blockEntity.getBlockPos();
        BlockState state = chunk.getBlockState(pos);
        if (isCopycatAndNeedingConversion(state, blockEntity)) {
            if (CCBlocks.getAllRegisteredMultiStateBlocks().stream().map(RegistryEntry::get).collect(Collectors.toSet()).contains(state.getBlock())) {
                CompoundTag oldTag = blockEntity.saveWithFullMetadata(blockEntity.getLevel().registryAccess());

                // Create and initialize the new BlockEntity
                MultiStateCopycatBlockEntity newBlockEntity = CCBlockEntityTypes.MULTI_STATE_COPYCAT.create(pos, state);
                newBlockEntity.loadWithComponents(oldTag, blockEntity.getLevel().registryAccess());

                // Migrate data from the old BlockEntity
                newBlockEntity.migrateData((ICopycatBlockEntity) blockEntity);

                return newBlockEntity;
            } else {
                CompoundTag oldTag = blockEntity.saveWithFullMetadata(blockEntity.getLevel().registryAccess());

                CCCopycatBlockEntity newBlockEntity = CCBlockEntityTypes.COPYCAT.create(pos, state);
                newBlockEntity.loadWithComponents(oldTag, blockEntity.getLevel().registryAccess());

                return newBlockEntity;
            }
        }
        return blockEntity;
    }

    private static boolean isCopycatAndNeedingConversion(BlockState state, BlockEntity blockEntity) {
        ResourceLocation id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType());
        if (id == null) return false;
        ResourceKey<Block> resourceKey = state.getBlock().builtInRegistryHolder().key();
        if (id.toString().equalsIgnoreCase("create:copycat")) {
            if (resourceKey.location().getNamespace().equalsIgnoreCase(Copycats.MODID)) {
                return true;
            }
        }
        return false;
    }
}
