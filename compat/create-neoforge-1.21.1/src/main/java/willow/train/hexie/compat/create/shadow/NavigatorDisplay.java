package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.AllItems;
import com.simibubi.create.content.contraptions.ContraptionHandler;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;

/** CRN owns the settings window and its update packet. The carriage owns the target and saved cells. */
public final class NavigatorDisplay {
    private NavigatorDisplay() {}

    static boolean isDisplay(BlockId id) {
        return "createrailwaysnavigator".equals(id.namespace())
                && ("advanced_display".equals(id.path()) || id.path().startsWith("advanced_display_"));
    }

    public static InteractionHand interact(Player player, InteractionHand hand, ConsistPickTarget.HitPayload hit,
                                           BlockStateData state) {
        if (!isDisplay(state.blockId()) || player.isSpectator() || !player.level().isClientSide()) return hand;
        InteractionHand active = hand == InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty()
                ? InteractionHand.OFF_HAND : hand;
        if (!AllItems.WRENCH.isIn(player.getItemInHand(active))) return hand;

        var cell = hit.localCell();
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        for (var ref : ContraptionHandler.loadedContraptions.get(player.level()).values()) {
            if (!(ref.get() instanceof ShadowCarriageEntity shadow) || shadow.isRemoved()
                    || !hit.carriageId().equals(shadow.hexieCarriageId().orElse(null))) continue;
            var contraption = shadow.getContraption();
            if (contraption == null || !contraption.getInteractors().containsKey(pos)) continue;
            var block = contraption.getBlocks().get(pos);
            if (block == null || !BuiltInRegistries.BLOCK.getKey(block.state().getBlock()).toString()
                    .equals(state.blockId().toString())) continue;

            // CRN looks up the controller through the virtual client world, even before the first render.
            contraption.getOrCreateClientContraptionLazy();
            shadow.handlePlayerInteraction(player, pos, Direction.valueOf(hit.hitFace().name()), active);
            return active;
        }
        return hand;
    }

    static BlockStateData saveSettings(BlockStateData cell, StructureBlockInfo block) {
        CompoundTag source = block.nbt();
        if (!hasSettings(source)) return cell;
        var tag = cell.payload().map(p -> BlockEntityPayloadCodec.toCompoundTag(cell.blockId(), p, block.state(), block.pos()))
                .orElseGet(CompoundTag::new);
        if (!tag.contains("id") && source.contains("id")) tag.putString("id", source.getString("id"));
        for (String key : List.of("IsController", "XSize", "YSize")) {
            if (source.contains(key)) tag.put(key, source.get(key).copy());
        }
        copySettings(source, tag);
        return BlockEntityPayloadCodec.fromCompoundTag(cell.blockId(), tag, block.state(), block.pos())
                .map(cell::withPayload).orElse(cell);
    }

    /** The editor updates its own virtual world. Other clients receive the ordinary carriage cell patch. */
    static boolean applySettings(MutablePair<StructureBlockInfo, MovementContext> actor, BlockStateData cell) {
        var ctx = actor.getRight();
        var state = BlockEntityEditMenu.resolveBlockState(cell);
        if (!state.is(ctx.state.getBlock())) return false;
        var tag = BlockEntityPayloadCodec.toCompoundTag(cell.blockId(), cell.payload().orElseThrow(), state, ctx.localPos);
        if (!hasSettings(tag)) return false;
        var current = ctx.blockEntityData;
        if (state == ctx.state && tag.getString("DisplayId").equals(current.getString("DisplayId"))
                && tag.getCompound("DisplaySettings").equals(current.getCompound("DisplaySettings"))) return false;
        copySettings(tag, current);
        ctx.state = state;
        var info = new StructureBlockInfo(ctx.localPos, state, current);
        ctx.contraption.getBlocks().put(ctx.localPos, info);
        actor.setLeft(info);
        return true;
    }

    private static boolean hasSettings(CompoundTag tag) {
        return tag != null && tag.contains("DisplayId", Tag.TAG_STRING) && tag.contains("DisplaySettings", Tag.TAG_COMPOUND);
    }

    private static void copySettings(CompoundTag source, CompoundTag tag) {
        // CRN reads legacy fields in preference to the new editor data. Keep the
        // original display links and never snapshot live arrivals.
        for (String key : List.of("DisplayTypeKey", "InfoType", "DisplayType", "Color",
                "PlatformWidth", "TrainNameWidth", "TimeDisplay")) tag.remove(key);
        tag.putString("DisplayId", source.getString("DisplayId"));
        tag.put("DisplaySettings", source.getCompound("DisplaySettings").copy());
    }
}
