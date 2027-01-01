package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.TemplateStickers;

/**
 * Persists custom stickers (windows &amp; decals) inside vanilla Minecraft {@link StructureTemplate}s
 * so structure blocks and template-based tools preserve them across save, rotate, mirror, and paste.
 */
@Mixin(StructureTemplate.class)
public abstract class MixinStructureTemplateStickers {
    @Shadow @Final private List<StructureTemplate.Palette> palettes;
    @Unique private List<StickerEntry> hexie$stickers = List.of();
    @Unique private Map<String, byte[]> hexie$stickerImages = Map.of();

    @Inject(method = "fillFromWorld", at = @At("TAIL"))
    private void hexie$captureStickers(Level level, BlockPos pos, Vec3i size, boolean withEntities,
                                       @Nullable Block toIgnore, CallbackInfo ci) {
        if (size.getX() < 1 || size.getY() < 1 || size.getZ() < 1) {
            hexie$stickers = List.of();
            hexie$stickerImages = Map.of();
            return;
        }
        BlockPos end = pos.offset(size).offset(-1, -1, -1);
        hexie$stripRackCargo();
        BlockPos minPos = new BlockPos(
                Math.min(pos.getX(), end.getX()),
                Math.min(pos.getY(), end.getY()),
                Math.min(pos.getZ(), end.getZ()));
        BlockPos maxPos = new BlockPos(
                Math.max(pos.getX(), end.getX()),
                Math.max(pos.getY(), end.getY()),
                Math.max(pos.getZ(), end.getZ()));
        TemplateStickers.Captured captured = TemplateStickers.capture(level, minPos, maxPos);
        hexie$stickers = captured.entries();
        hexie$stickerImages = captured.images();
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void hexie$saveStickers(CompoundTag tag, CallbackInfoReturnable<CompoundTag> cir) {
        CompoundTag out = cir.getReturnValue();
        if (out != null && !hexie$stickers.isEmpty()) {
            TemplateStickers.writeToTag(out, hexie$stickers, hexie$stickerImages);
        }
    }

    @Inject(method = "load", at = @At("TAIL"))
    private void hexie$loadStickers(HolderGetter<Block> blockGetter, CompoundTag tag, CallbackInfo ci) {
        hexie$stripRackCargo();
        TemplateStickers.Captured loaded = TemplateStickers.readFromTag(tag);
        hexie$stickers = loaded.entries();
        hexie$stickerImages = loaded.images();
    }

    /** A repeatable template may copy the rack and its pose, never the inventory or floor suitcases. */
    @Unique
    private void hexie$stripRackCargo() {
        for (var palette : palettes) {
            for (var block : palette.blocks()) {
                if (block.nbt() != null && block.state().getBlock() instanceof FreePlaceBlock) {
                    FreePlaceNbtCodec.stripCargo(block.nbt());
                } else if (block.nbt() != null
                        && block.state().getBlock() instanceof willow.train.hexie.mc.neoforge1211.luggage.SuitcaseBlock) {
                    block.nbt().remove(willow.train.hexie.mc.neoforge1211.luggage.SuitcaseBlockEntity.KEY_ITEM);
                }
            }
        }
    }

    // A per-invocation map keeps the copied furniture and the stickers added at RETURN in one group.
    @WrapOperation(method = "placeInWorld", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;loadWithComponents(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/core/HolderLookup$Provider;)V"))
    private void hexie$copyLinkedFurniture(BlockEntity entity, CompoundTag tag, HolderLookup.Provider registries,
                                           Operation<Void> load, ServerLevelAccessor level, BlockPos offset,
                                           BlockPos pos, StructurePlaceSettings settings,
                                           @Share("hexie$layouts") LocalRef<Map<UUID, UUID>> layouts) {
        if (entity instanceof FreePlaceBlockEntity) {
            if (layouts.get() == null) layouts.set(new HashMap<>());
            tag = TemplateStickers.copyLayoutPart(tag, settings, layouts.get());
        }
        load.call(entity, tag, registries);
    }

    // The final return in 1.21.1 is the failure branch; observe every return and check success below.
    @Inject(method = "placeInWorld", at = @At("RETURN"), require = 1)
    private void hexie$placeStickers(ServerLevelAccessor serverLevel, BlockPos offset, BlockPos pos,
                                     StructurePlaceSettings settings, RandomSource random, int flags,
                                     CallbackInfoReturnable<Boolean> cir,
                                     @Share("hexie$layouts") LocalRef<Map<UUID, UUID>> layouts) {
        if (Boolean.TRUE.equals(cir.getReturnValue()) && !hexie$stickers.isEmpty()) {
            TemplateStickers.onPlaceInWorld(serverLevel, hexie$stickers, hexie$stickerImages, offset, settings,
                    layouts.get() == null ? new HashMap<>() : layouts.get());
        }
    }
}
