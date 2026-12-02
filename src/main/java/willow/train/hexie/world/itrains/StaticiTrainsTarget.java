package willow.train.hexie.world.itrains;

import java.util.List;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.iTrainsItemView;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsSessionView;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.world.blocks.carriage.MultiType25ZMidBlock;
import willow.train.hexie.world.blocks.carriage.Window25ZLevel;
import willow.train.hexie.world.blocks.signs.TrainPanelBlock;

/**
 * Static-world server session for the Carriage Management Board, plus block-state property
 * helpers exposed to compat/ through WorldRegistryBridge.iTrainsStaticOperations.
 */
public final class StaticiTrainsTarget implements iTrainsSessionView {
    private static final double MAX_SESSION_DIST_SQR = 144.0;

    private final ServerPlayer owner;
    private final ServerLevel level;
    private final InteractionHand hand;
    private final BlockPos anchorPos;
    private final Set<BlockPos> blocks;
    private final List<BlockPos> bogeyPositions;
    private final iTrainsData initialData;
    private final iTrainsSummary summary;

    private StaticiTrainsTarget(ServerPlayer owner, ServerLevel level, InteractionHand hand,
            BlockPos anchorPos, Set<BlockPos> blocks, List<BlockPos> bogeyPositions,
            iTrainsData initialData, iTrainsSummary summary) {
        this.owner = owner;
        this.level = level;
        this.hand = hand;
        this.anchorPos = anchorPos.immutable();
        this.blocks = blocks;
        this.bogeyPositions = List.copyOf(bogeyPositions);
        this.initialData = initialData;
        this.summary = summary;
    }

    public static boolean open(ServerPlayer player, InteractionHand hand, BlockPos clickedPos) {
        if (player == null || player.isSpectator() || !player.mayBuild()) return false;
        if (!(player.level() instanceof ServerLevel level) || !level.isLoaded(clickedPos)) return false;
        if (!(player.getItemInHand(hand).getItem() instanceof iTrainsItemView)) return false;
        if (!player.canInteractWithBlock(clickedPos, 2.0)) return false;

        StaticCarriageDiscovery.Result discovered = StaticCarriageDiscovery.discover(level, clickedPos);
        if (discovered.blocks().isEmpty()) {
            player.displayClientMessage(
                    Component.translatable("gui.hexie.itrains.not_a_carriage")
                            .withStyle(ChatFormatting.YELLOW),
                    true);
            return false;
        }

        StaticiTrainsScanner.ScanResult scan = StaticiTrainsScanner.scan(level, clickedPos, discovered);
        StaticiTrainsTarget session = new StaticiTrainsTarget(
                player, level, hand, clickedPos, discovered.blocks(), scan.bogeyPositions(),
                scan.initialData(), scan.summary());
        return HexieBridges.menu().itrainsMenu().open(player, hand, session);
    }

    @Override
    public iTrainsData initialData() {
        return initialData;
    }

    @Override
    public iTrainsSummary summary() {
        return summary;
    }

    @Override
    public boolean stillValid(Player player) {
        return player == owner
                && !player.isSpectator()
                && player.mayBuild()
                && player.level() == level
                && level.isLoaded(anchorPos)
                && player.distanceToSqr(Vec3.atCenterOf(anchorPos)) <= MAX_SESSION_DIST_SQR
                && player.getItemInHand(hand).getItem() instanceof iTrainsItemView;
    }

    @Override
    public int apply(ServerPlayer player, int carriageIndex, iTrainsData data, int categoryMask) {
        if (carriageIndex != 0 || !stillValid(player) || data == null) return -1;
        return StaticiTrainsApplier.apply(level, player, hand, anchorPos, blocks, bogeyPositions, data.sanitized(), categoryMask);
    }

    // ---- BlockState property helpers exposed via WorldRegistryBridge.iTrainsStaticOperations ----

    public static int mid25zType(BlockState state) {
        return state != null && state.getBlock() instanceof MultiType25ZMidBlock
                ? state.getValue(MultiType25ZMidBlock.TYPE) : -1;
    }

    public static BlockState withMid25zType(BlockState state, int type) {
        if (state == null || !(state.getBlock() instanceof MultiType25ZMidBlock)) return state;
        return state.setValue(MultiType25ZMidBlock.TYPE, Math.max(0, Math.min(2, type)));
    }

    public static int window25zType(BlockState state) {
        return state != null && state.getBlock() instanceof Window25ZLevel
                ? state.getValue(Window25ZLevel.TYPE) : -1;
    }

    public static BlockState withWindow25zType(BlockState state, int type) {
        if (state == null || !(state.getBlock() instanceof Window25ZLevel)) return state;
        return state.setValue(Window25ZLevel.TYPE, Math.max(0, Math.min(1, type)));
    }

    public static boolean isTrainPanelBlock(BlockState state) {
        return state != null && state.getBlock() instanceof TrainPanelBlock;
    }

    public static boolean trainPanelMirror(BlockState state) {
        return isTrainPanelBlock(state) && state.getValue(TrainPanelBlock.MIRROR);
    }

    public static BlockState withTrainPanelMirror(BlockState state, boolean mirror) {
        if (!isTrainPanelBlock(state)) return state;
        return state.setValue(TrainPanelBlock.MIRROR, mirror);
    }
}
