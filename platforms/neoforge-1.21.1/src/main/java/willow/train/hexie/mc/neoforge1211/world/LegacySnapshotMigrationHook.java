package willow.train.hexie.mc.neoforge1211.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.builder.archive.MissingBlockMigration;

/**
 * Thin NeoForge 1.21.1 world/snapshot migration hook delegating all block-ID, hinge, occupied,
 * retired block-entity, and backup path rules to {@link MissingBlockMigration}.
 *
 * <p>Repairs obsolete snapshot/working-state NBT only after backing up the complete original payload
 * to {@code <worldRoot>/hexie-backups/missing-blocks/}.
 */
public final class LegacySnapshotMigrationHook {
    private LegacySnapshotMigrationHook() {}

    public static CompoundTag migrate(ServerLevel level, CompoundTag original, String name) {
        return migrate(level, original, name, Set.of());
    }

    public static CompoundTag migrate(
            ServerLevel level,
            CompoundTag original,
            String name,
            Set<Tag> missingPositions) {
        Registry<Block> registry = level.registryAccess().registryOrThrow(Registries.BLOCK);
        MissingBlockMigration.BlockCapabilities capabilities = capabilitiesFor(registry);
        CompoundTag migrated = original.copy();
        boolean changed = migrateContainer(migrated, registry, capabilities);
        if (missingPositions != null && !missingPositions.isEmpty()) {
            for (String key : MissingBlockMigration.PRUNABLE_POSITION_LIST_KEYS) {
                ListTag entries = migrated.getList(key, Tag.TAG_COMPOUND);
                for (int i = entries.size() - 1; i >= 0; i--) {
                    if (missingPositions.contains(entries.getCompound(i).get("Pos"))) {
                        entries.remove(i);
                        changed = true;
                    }
                }
            }
        }
        if (!changed) {
            return original;
        }
        Path worldRoot = level.getServer().getWorldPath(LevelResource.ROOT);
        Path backupPath = MissingBlockMigration.backupFilePath(worldRoot, name);
        try {
            Files.createDirectories(backupPath.getParent());
            NbtIo.writeCompressed(original, backupPath);
        } catch (IOException failure) {
            throw new IllegalStateException(MissingBlockMigration.BACKUP_FAILURE_MESSAGE, failure);
        }
        return migrated;
    }

    private static boolean migrateContainer(
            Tag tag,
            Registry<Block> registry,
            MissingBlockMigration.BlockCapabilities capabilities) {
        boolean changed = false;
        if (tag instanceof CompoundTag compound) {
            if (compound.contains(MissingBlockMigration.SUPPORTS_KEY, Tag.TAG_LIST)
                    && compound.contains(MissingBlockMigration.BLOCKS_KEY, Tag.TAG_LIST)) {
                for (Tag value : compound.getList(MissingBlockMigration.BLOCKS_KEY, Tag.TAG_COMPOUND)) {
                    CompoundTag block = (CompoundTag) value;
                    changed |= migrateEntryPropertiesAndEntity(block, registry, capabilities);
                    if (!replaceMissingOrRetiredWithAir(block, capabilities)) {
                        continue;
                    }
                    changed = true;
                }
            }
            Set<Tag> removed = new HashSet<>();
            ListTag changes = compound.getList(MissingBlockMigration.CHANGED_BLOCKS_KEY, Tag.TAG_COMPOUND);
            for (int i = changes.size() - 1; i >= 0; i--) {
                CompoundTag block = changes.getCompound(i);
                changed |= migrateEntryPropertiesAndEntity(block, registry, capabilities);
                if (!isMissingOrRetired(block, capabilities)) {
                    continue;
                }
                if (block.contains("Pos")) {
                    removed.add(block.get("Pos").copy());
                }
                changes.remove(i);
                changed = true;
            }
            ListTag actors = compound.getList(MissingBlockMigration.ACTORS_KEY, Tag.TAG_COMPOUND);
            for (int i = actors.size() - 1; i >= 0; i--) {
                if (removed.contains(actors.getCompound(i).get("Pos"))) {
                    actors.remove(i);
                    changed = true;
                }
            }
            for (String key : MissingBlockMigration.STRUCTURE_CONTAINER_KEYS) {
                if (compound.contains(key)) {
                    changed |= migrateContainer(compound.get(key), registry, capabilities);
                }
            }
        } else if (tag instanceof ListTag list) {
            for (Tag value : list) {
                changed |= migrateContainer(value, registry, capabilities);
            }
        }
        return changed;
    }

    private static boolean migrateEntryPropertiesAndEntity(
            CompoundTag entry,
            Registry<Block> registry,
            MissingBlockMigration.BlockCapabilities capabilities) {
        if (!entry.contains("State", Tag.TAG_COMPOUND)) {
            return false;
        }
        CompoundTag state = entry.getCompound("State");
        BlockId id = parseBlockId(state.getString("Name"));
        if (id == null) {
            return false;
        }
        boolean changed = false;
        Optional<BlockId> remapped = MissingBlockMigration.remapLegacyBlockId(id);
        if (remapped.isPresent() && capabilities.isKnownBlock(remapped.get())) {
            id = remapped.get();
            state.putString("Name", id.toString());
            changed = true;
        }
        if (!capabilities.isKnownBlock(id) || MissingBlockMigration.isRetiredToAir(id)) {
            return changed;
        }
        changed |= restoreLegacyPanelHinge(state, id, capabilities);
        changed |= restoreLegacyPartLayout(state, id, registry, capabilities);
        changed |= removeRetiredRenderEntity(entry, id, capabilities);
        return changed;
    }

    private static boolean restoreLegacyPanelHinge(
            CompoundTag state,
            BlockId id,
            MissingBlockMigration.BlockCapabilities capabilities) {
        Optional<String> defaultHinge = MissingBlockMigration.defaultLegacyPanelHinge(id, capabilities);
        if (defaultHinge.isEmpty() || !state.contains("Properties", Tag.TAG_COMPOUND)) {
            return false;
        }
        CompoundTag properties = state.getCompound("Properties");
        if (properties.contains(MissingBlockMigration.PROPERTY_HINGE)) {
            return false;
        }
        properties.putString(MissingBlockMigration.PROPERTY_HINGE, defaultHinge.get());
        return true;
    }

    private static boolean restoreLegacyPartLayout(
            CompoundTag state,
            BlockId id,
            Registry<Block> registry,
            MissingBlockMigration.BlockCapabilities capabilities) {
        if (!capabilities.hasOccupiedProperty(id)) {
            return false;
        }
        CompoundTag properties = state.getCompound("Properties");
        if (properties.contains(MissingBlockMigration.PROPERTY_OCCUPIED)) {
            return false;
        }
        properties.putString(MissingBlockMigration.PROPERTY_OCCUPIED, MissingBlockMigration.OCCUPIED_FALSE);
        state.put("Properties", properties);
        return true;
    }

    private static boolean removeRetiredRenderEntity(
            CompoundTag entry,
            BlockId id,
            MissingBlockMigration.BlockCapabilities capabilities) {
        if (!entry.contains("BlockEntity", Tag.TAG_COMPOUND)) {
            return false;
        }
        String entityId = entry.getCompound("BlockEntity").getString("id");
        if (!MissingBlockMigration.isRetiredBlockEntityId(id, entityId, capabilities)) {
            return false;
        }
        entry.remove("BlockEntity");
        return true;
    }

    private static boolean replaceMissingOrRetiredWithAir(
            CompoundTag entry,
            MissingBlockMigration.BlockCapabilities capabilities) {
        if (!isMissingOrRetired(entry, capabilities)) {
            return false;
        }
        CompoundTag air = new CompoundTag();
        air.putString("Name", BlockId.AIR.toString());
        entry.put("State", air);
        entry.remove("BlockEntity");
        return true;
    }

    private static boolean isMissingOrRetired(
            CompoundTag entry,
            MissingBlockMigration.BlockCapabilities capabilities) {
        if (!entry.contains("State", Tag.TAG_COMPOUND)) {
            return false;
        }
        String rawName = entry.getCompound("State").getString("Name");
        if (rawName.isBlank()) {
            return false;
        }
        BlockId id = parseBlockId(rawName);
        if (id == null) {
            return true;
        }
        if (MissingBlockMigration.isRetiredToAir(id)) {
            return true;
        }
        Optional<BlockId> remapped = MissingBlockMigration.remapLegacyBlockId(id);
        if (remapped.isPresent()) {
            return !capabilities.isKnownBlock(remapped.get());
        }
        return !capabilities.isKnownBlock(id);
    }

    private static BlockId parseBlockId(String rawName) {
        ResourceLocation rl = ResourceLocation.tryParse(rawName);
        if (rl == null) {
            return null;
        }
        try {
            return BlockId.parse(rl.toString());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static MissingBlockMigration.BlockCapabilities capabilitiesFor(Registry<Block> registry) {
        return new MissingBlockMigration.BlockCapabilities() {
            @Override
            public boolean isKnownBlock(BlockId id) {
                if (id == null) {
                    return false;
                }
                if (id.isAir()) {
                    return true;
                }
                ResourceLocation rl = ResourceLocation.tryBuild(id.namespace(), id.path());
                return rl != null && registry.containsKey(rl);
            }

            @Override
            public boolean hasOccupiedProperty(BlockId id) {
                if (MissingBlockMigration.isBuiltInOccupiedPropertyBlock(id)) {
                    return true;
                }
                ResourceLocation rl = id == null ? null : ResourceLocation.tryBuild(id.namespace(), id.path());
                if (rl == null || !registry.containsKey(rl)) {
                    return false;
                }
                return registry.get(rl).defaultBlockState().getBlock()
                        .getStateDefinition().getProperty(MissingBlockMigration.PROPERTY_OCCUPIED) != null;
            }

            @Override
            public boolean hasBlockEntity(BlockId id) {
                if (id == null) {
                    return false;
                }
                ResourceLocation rl = ResourceLocation.tryBuild(id.namespace(), id.path());
                if (rl == null || !registry.containsKey(rl)) {
                    return MissingBlockMigration.isBuiltInEntityBlock(id);
                }
                return registry.get(rl).defaultBlockState().hasBlockEntity();
            }
        };
    }
}
