package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.serialization.MapCodec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * MC 1.21.1 native Blueprint Table (蓝图台) block supporting both Harmony Floppy (including
 * CarriageFlow prefab floppies resolved via Z9A {@link CarriageFlowPrefabBridge}) &amp;
 * Harmony Hard Drive, with Shift+RMB quick export streaming verified {@code .crh} chunks back
 * to the exporting client via {@link BuilderNetworkHandlers#sendBlueprintDownloadChunks}.
 */
public final class BlueprintTableBlock extends HorizontalDirectionalBlock {
    public static final MapCodec<BlueprintTableBlock> CODEC = simpleCodec(BlueprintTableBlock::new);

    public BlueprintTableBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isSpectator()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isShiftKeyDown()
                && held.getItem() instanceof HarmonyMediaItem mediaItem
                && mediaItem.isLoadedOrPrefab(held)) {
            if (level.isClientSide) return ItemInteractionResult.SUCCESS;
            Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isEmpty()) {
                player.displayClientMessage(Component.literal("Asset store unavailable")
                        .withStyle(ChatFormatting.RED), true);
                return ItemInteractionResult.CONSUME;
            }
            ContentAssetStore assetStore = storeOpt.get();
            StorageMediaRef ref = mediaItem.readRef(held);
            try {
                if (ref.isEmpty() && mediaItem.mediaKind() == StorageMediaRef.MediaKind.FLOPPY) {
                    Optional<StorageMediaRef> prefabOpt = CarriageFlowPrefabBridge.resolveIfPrefab(
                            held, assetStore, HexieCore.bogeys(), HexieCore.couplers());
                    if (prefabOpt.isPresent() && prefabOpt.get().isLoaded()) {
                        ref = prefabOpt.get();
                    } else {
                        player.displayClientMessage(Component.literal("Invalid prefab carriage schematic")
                                .withStyle(ChatFormatting.RED), true);
                        return ItemInteractionResult.CONSUME;
                    }
                }
                if (ref.isLoaded()) {
                    String baseName = sanitizeDefaultFileName(ref.title(), ref.archiveHash().hex());
                    Path exported = NeoForgeHexieServerState.blueprintService().exportToFile(
                            ref, baseName, assetStore);
                    if (player instanceof ServerPlayer serverPlayer) {
                        byte[] rawBytes = Files.readAllBytes(exported);
                        BuilderNetworkHandlers.sendBlueprintDownloadChunks(
                                serverPlayer, exported.getFileName().toString(), rawBytes);
                    }
                    player.displayClientMessage(Component.literal("Exported .crh -> " + exported.getFileName())
                            .withStyle(ChatFormatting.GREEN), true);
                    return ItemInteractionResult.CONSUME;
                }
            } catch (IOException | RuntimeException e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                player.displayClientMessage(Component.literal("Export failed: " + msg)
                        .withStyle(ChatFormatting.RED), true);
                return ItemInteractionResult.CONSUME;
            }
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isSpectator()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inv, p) -> new BlueprintTableMenu(id, inv, pos),
                            Component.translatable("block.hexie.blueprint_table")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.CONSUME;
    }

    /** Produces a filesystem-safe default blueprint filename from a media title, falling back to archive hash prefix. */
    static String sanitizeDefaultFileName(String title, String archiveHashHex) {
        if (title != null && !title.isBlank()) {
            String cleaned = title.trim()
                    .replaceAll("[\\\\/:*?\"<>|\\x00]", "_")
                    .replace("..", "_")
                    .replaceAll("^\\.+|\\.+$", "")
                    .trim();
            if (!cleaned.isEmpty()) {
                return cleaned;
            }
        }
        String prefix = (archiveHashHex != null && archiveHashHex.length() >= 8)
                ? archiveHashHex.substring(0, 8)
                : "blueprint";
        return "crh_" + prefix;
    }
}
