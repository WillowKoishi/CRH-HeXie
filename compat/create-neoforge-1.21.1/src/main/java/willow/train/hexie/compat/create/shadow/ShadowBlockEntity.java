package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.consist.CarriageLocalLevel;

/** A temporary block entity in carriage coordinates and its original extension data. */
record ShadowBlockEntity(BlockEntity entity, @Nullable CompoundTag original) {
    static @Nullable ShadowBlockEntity load(CarriageLocalLevel local, BlockPos pos,
                                             BlockState state, BlockStateData data) {
        if (!(state.getBlock() instanceof EntityBlock factory)) return null;
        BlockEntity entity = factory.newBlockEntity(pos, state);
        if (entity == null) return null;
        CompoundTag tag = null;
        var payload = data.payload().orElse(null);
        if (payload instanceof OpaqueNbtFallback raw && !raw.isEmpty()) {
            tag = BlockEntityPayloadCodec.decodeBlockTag(raw, data.blockId(), state);
            if (tag == null) throw new IllegalArgumentException("Unreadable block entity payload");
        } else if (payload != null) {
            tag = BlockEntityPayloadCodec.toCompoundTag(data.blockId(), payload, state, pos);
        }
        local.setBlockEntity(entity);
        if (tag != null) entity.loadWithComponents(tag, local.registryAccess());
        return new ShadowBlockEntity(entity, tag);
    }

    CompoundTag snapshot(CarriageLocalLevel local) {
        CompoundTag saved = entity.saveWithFullMetadata(local.registryAccess());
        return keepExtensions(saved, saved);
    }

    /** A forced flush of an untouched container must preserve even an absent or sparse payload. */
    @Nullable CompoundTag unload(CarriageLocalLevel local, TrainCargoManager cargo, StructureBlockInfo info) {
        CompoundTag before = entity.saveWithFullMetadata(local.registryAccess());
        cargo.unmount(local, info, info.pos(), entity);
        CompoundTag after = entity.saveWithFullMetadata(local.registryAccess());
        return after.equals(before) ? null : keepExtensions(before, after);
    }

    private CompoundTag keepExtensions(CompoundTag before, CompoundTag after) {
        if (original == null) return after;
        for (String key : original.getAllKeys()) {
            // Restore only fields unknown to the block entity. A field removed by unloading
            // (such as the last item or fluid in a tank) must stay absent.
            if (before.contains(key) || after.contains(key)) continue;
            var value = original.get(key);
            if (value != null) after.put(key, value.copy());
        }
        return after;
    }
}
