package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.serialization.MapCodec;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * MC 1.21.1 unified McIntosh128K workstation merging the Blueprint Table (CarriageFlow preview,
 * block picker, bidirectional {@code .crh} I/O) and Media Customizer (floppy / MO disc appearance
 * &amp; credits editor).
 *
 * <p>Preserves Shift+RMB quick export of loaded Harmony Floppy (including CarriageFlow prefab
 * floppies resolved via {@link CarriageFlowPrefabBridge}) and Harmony Magneto-Optical Disc.
 */
public final class McIntosh128KBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<McIntosh128KBlock> CODEC = simpleCodec(McIntosh128KBlock::new);

    private static final VoxelShape SHAPE_NORTH = compoundShape(Direction.NORTH);
    private static final VoxelShape SHAPE_SOUTH = compoundShape(Direction.SOUTH);
    private static final VoxelShape SHAPE_WEST = compoundShape(Direction.WEST);
    private static final VoxelShape SHAPE_EAST = compoundShape(Direction.EAST);

    public McIntosh128KBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    private static VoxelShape compoundShape(Direction facing) {
        VoxelShape crt = boxForFacing(1.0, 0.0, 3.1, 12.0, 15.94, 16.0, facing);
        VoxelShape keyboard = boxForFacing(3.0, 0.0, 0.0, 16.0, 2.5, 5.05, facing);
        VoxelShape mouse = boxForFacing(0.0, 0.0, 0.0, 2.5, 1.75, 4.0, facing);
        return Shapes.or(crt, keyboard, mouse);
    }

    private static VoxelShape boxForFacing(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            Direction facing) {
        return switch (facing) {
            case SOUTH -> Block.box(16.0 - maxX, minY, 16.0 - maxZ, 16.0 - minX, maxY, 16.0 - minZ);
            case WEST -> Block.box(minZ, minY, 16.0 - maxX, maxZ, maxY, 16.0 - minX);
            case EAST -> Block.box(16.0 - maxZ, minY, minX, 16.0 - minZ, maxY, maxX);
            default -> Block.box(minX, minY, minZ, maxX, maxY, maxZ);
        };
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

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new McIntosh128KBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> SHAPE_SOUTH;
            case WEST -> SHAPE_WEST;
            case EAST -> SHAPE_EAST;
            default -> SHAPE_NORTH;
        };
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
                    McIntoshDriveSounds.playStepperSeek(level, pos, mediaItem.mediaKind());
                    if (player instanceof ServerPlayer serverPlayer) {
                        BuilderNetworkHandlers.sendBlueprintDownloadFile(
                                serverPlayer, exported.getFileName().toString(), exported);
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
                            (id, inv, p) -> new McIntosh128KMenu(id, inv, pos),
                            Component.translatable("block.hexie.mcintosh128k")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.hexie.mcintosh128k.summary").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("tooltip.hexie.mcintosh128k.blueprint").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.mcintosh128k.media").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.mcintosh128k.quick_export").withStyle(ChatFormatting.DARK_GRAY));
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
