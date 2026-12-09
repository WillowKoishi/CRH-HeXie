package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.HashMap;
import java.util.Map;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.blocks.BallastData;
import willow.train.hexie.compat.create.blocks.StandardTrackBallastPlacement;
import willow.train.hexie.compat.create.client.BallastTrackModel;

@Mixin(value = TrackBlockEntity.class, remap = false)
public abstract class MixinTrackBallastData implements BallastData {
    @Unique
    private BlockState hexie$ballast = Blocks.COBBLESTONE.defaultBlockState();

    @Unique
    private final Map<BlockPos, BlockState> hexie$curves = new HashMap<>();

    @Override
    public BlockState hexie$getBallast(BlockPos target) {
        return target == null ? hexie$ballast : hexie$curves.getOrDefault(target, Blocks.COBBLESTONE.defaultBlockState());
    }

    @Override
    public void hexie$setBallast(BlockPos target, BlockState state) {
        if (target == null) {
            hexie$ballast = state;
        } else {
            hexie$curves.put(target.immutable(), state);
        }
        var track = (TrackBlockEntity) (Object) this;
        track.notifyUpdate();
        CatnipServices.PLATFORM.executeOnClientOnly(
                () -> () -> BallastTrackModel.ballastDataRead(track, true));
    }

    @Inject(method = "write", at = @At("RETURN"), require = 1)
    private void hexie$write(CompoundTag tag, HolderLookup.Provider registries, boolean packet, CallbackInfo ci) {
        if (!hexie$ballast.is(Blocks.COBBLESTONE)) {
            tag.put("HexieBallast", NbtUtils.writeBlockState(hexie$ballast));
        }
        CompoundTag curves = new CompoundTag();
        BlockPos origin = ((TrackBlockEntity) (Object) this).getBlockPos();
        hexie$curves.forEach((pos, state) ->
                curves.put(Long.toString(pos.subtract(origin).asLong()), NbtUtils.writeBlockState(state)));
        if (!curves.isEmpty()) {
            tag.put("HexieCurveBallastRelative", curves);
        }
    }

    @Inject(method = "read", at = @At("RETURN"), require = 1)
    private void hexie$read(CompoundTag tag, HolderLookup.Provider registries, boolean packet, CallbackInfo ci) {
        var blockLookup = registries.lookupOrThrow(Registries.BLOCK);
        hexie$ballast = tag.contains("HexieBallast")
                ? NbtUtils.readBlockState(blockLookup, tag.getCompound("HexieBallast"))
                : Blocks.COBBLESTONE.defaultBlockState();
        hexie$curves.clear();
        BlockPos origin = ((TrackBlockEntity) (Object) this).getBlockPos();
        boolean relative = tag.contains("HexieCurveBallastRelative");
        CompoundTag curves = tag.getCompound(relative ? "HexieCurveBallastRelative" : "HexieCurveBallast");
        for (String key : curves.getAllKeys()) {
            try {
                BlockPos pos = BlockPos.of(Long.parseLong(key));
                hexie$curves.put(relative ? origin.offset(pos) : pos,
                        NbtUtils.readBlockState(blockLookup, curves.getCompound(key)));
            } catch (NumberFormatException ignored) {
                // Skip malformed legacy keys.
            }
        }
        var track = (TrackBlockEntity) (Object) this;
        CatnipServices.PLATFORM.executeOnClientOnly(
                () -> () -> BallastTrackModel.ballastDataRead(track, packet));
    }

    @Inject(method = "removeConnection", at = @At("HEAD"), require = 1)
    private void hexie$removeTexture(BlockPos target, CallbackInfo ci) {
        hexie$curves.remove(target);
    }

    @Inject(method = "addConnection", at = @At(value = "INVOKE",
            target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
            shift = At.Shift.AFTER), require = 1)
    private void hexie$rememberNewCurve(BezierConnection connection, CallbackInfo ci) {
        StandardTrackBallastPlacement.connectionAdded((TrackBlockEntity) (Object) this, connection);
    }

    @Inject(method = "removeConnection", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"),
            cancellable = true, require = 1)
    private void hexie$keepPaintedTrack(BlockPos target, CallbackInfo ci) {
        if (!hexie$ballast.is(Blocks.COBBLESTONE)) {
            ci.cancel();
        }
    }
}
