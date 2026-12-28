package willow.train.hexie.compat.aeronautics.mixin.sable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.util.BoundedBitVolume3i;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.custom.sticker.StickerTransform.Rotation90;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.world.BlockAttachmentTransfer;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
abstract class MixinSableBlockAttachments {
    // Sable has already found the entities and built the occupancy mask for this move.
    @Inject(method = "moveOtherStuff", at = @At("TAIL"), remap = false)
    private static void hexie$moveOccupiedSeats(ServerLevel level, AssemblyTransform transform,
                                                 Iterable<BlockPos> blocks, BoundingBox3ic bounds, CallbackInfo ci,
                                                 @Local List<Entity> entities, @Local BoundedBitVolume3i volume) {
        if (level != transform.getLevel()) return;
        for (var entity : entities) {
            if (!(entity instanceof HexieSeatEntity seat) || seat.attachedCarriageId().isPresent()) continue;
            var anchor = seat.seatAnchor();
            if (!volume.getOccupied(anchor.getX(), anchor.getY(), anchor.getZ())) continue;
            seat.moveBlockAnchor(transform.apply(anchor));
            var console = seat.consolePosOptional().orElse(null);
            if (console != null && volume.getOccupied(console.getX(), console.getY(), console.getZ())) {
                seat.moveCabConsole(transform.apply(console));
            }
            var point = transform.apply(seat.position());
            seat.moveTo(point.x, point.y, point.z, seat.rotate(transform.getRotation()), seat.getXRot());
        }
    }

    @ModifyExpressionValue(method = "moveBlocks", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;saveWithFullMetadata("
                    + "Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/nbt/CompoundTag;"))
    private static CompoundTag hexie$relocateBlockData(CompoundTag tag,
                                                       @Local(argsOnly = true) AssemblyTransform transform,
                                                       @Local BlockEntity source, @Local(ordinal = 2) BlockPos destination) {
        BlockAttachmentTransfer.relocateBlockData(source, tag, destination, transform.getRotation());
        return tag;
    }

    @Inject(method = "moveBlocks", at = @At("RETURN"), remap = false)
    private static void hexie$moveAttachments(ServerLevel level, AssemblyTransform transform,
                                               Iterable<BlockPos> blocks, CallbackInfo ci,
                                               @Local(ordinal = 0) BlockPos first,
                                               @Local(ordinal = 0) Vector2i min,
                                               @Local(ordinal = 1) Vector2i max) {
        // Reuse Sable's destination chunk bounds. A quarter turn maps opposite corners to opposite corners.
        Rotation90 rotation = Rotation90.fromName(transform.getRotation().name());
        Rotation inverse = Rotation.valueOf(rotation.inverse().name());
        BlockPos pivot = transform.apply(first);
        BlockPos a = new BlockPos(min.x << 4, pivot.getY(), min.y << 4);
        BlockPos b = new BlockPos((max.x << 4) + 15, pivot.getY(), (max.y << 4) + 15);
        BlockAttachmentTransfer.move(level, transform.getLevel(), blocks,
                first.offset(a.subtract(pivot).rotate(inverse)), first.offset(b.subtract(pivot).rotate(inverse)),
                rotation.quarterTurns(), transform::apply);
    }
}
