package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.signage.PanelTextData;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;

/**
 * Container-validated menu ({@code D3-16}) for placing or editing a custom {@link PanelText} /
 * {@link PanelTextData} exterior label on a {@link VehicleMarkingPartEntity} across both
 * static world panels and moving carriages via {@link SignageProtocol}.
 */
public final class PanelTextMenu extends BlockEntityEditMenu<VehicleMarkingPartEntity> {
    private static final Component TITLE = Component.translatable("item.hexie.panel_text");

    public final BlockPos pos;
    public final int slot;
    public final PanelText initial;
    public final PanelTextData initialData;
    public final BlockState panelState;
    private final InteractionHand consumeHand;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            VehicleMarkingPartEntity entity,
            int slot,
            PanelTextData initialData,
            BlockState panelState) {}

    public PanelTextMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, parse(inv, buf));
    }

    private PanelTextMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.PANEL_TEXT_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), VehicleMarkingPartEntity.class);
        this.pos = targetPos();
        this.slot = Math.clamp(parsed.slot(), 0, 1);
        this.initialData = parsed.initialData() == null ? PanelTextData.EMPTY : parsed.initialData();
        this.initial = toCompat(this.initialData);
        this.panelState = parsed.panelState() == null ? Blocks.AIR.defaultBlockState() : parsed.panelState();
        this.consumeHand = null;
    }

    public PanelTextMenu(int id, VehicleMarkingPartEntity entity, int slot, InteractionHand consumeHand) {
        super(NeoForgeSignageRegistries.PANEL_TEXT_MENU.get(), id, entity, VehicleMarkingPartEntity.class);
        this.pos = entity != null ? entity.getBlockPos().immutable() : BlockPos.ZERO;
        this.slot = Math.clamp(slot, 0, 1);
        this.initial = entity != null ? entity.panelText(this.slot) : PanelText.EMPTY;
        this.initialData = toCore(this.initial);
        this.panelState = entity != null ? entity.getBlockState() : Blocks.AIR.defaultBlockState();
        this.consumeHand = consumeHand;
    }

    public PanelTextMenu(int id, BlockPos pos, int slot, PanelText initial,
                         BlockState panelState, InteractionHand consumeHand, boolean contentOnly) {
        super(NeoForgeSignageRegistries.PANEL_TEXT_MENU.get(), id,
                staticTarget(pos == null ? BlockPos.ZERO : pos), null, VehicleMarkingPartEntity.class);
        this.pos = pos == null ? BlockPos.ZERO : pos.immutable();
        this.slot = Math.clamp(slot, 0, 1);
        this.initial = initial == null ? PanelText.EMPTY : initial;
        this.initialData = toCore(this.initial);
        this.panelState = panelState == null ? Blocks.AIR.defaultBlockState() : panelState;
        this.consumeHand = consumeHand;
        this.contentOnly = contentOnly;
    }

    public PanelTextMenu(int id, SignageProtocol.MovingTarget movingTarget, int slot,
                         PanelTextData initialData, BlockState panelState) {
        super(NeoForgeSignageRegistries.PANEL_TEXT_MENU.get(), id,
                movingTarget, null, VehicleMarkingPartEntity.class);
        this.pos = toBlockPos(movingTarget.cell());
        this.slot = Math.clamp(slot, 0, 1);
        this.initialData = initialData == null ? PanelTextData.EMPTY : initialData;
        this.initial = toCompat(this.initialData);
        this.panelState = panelState == null ? Blocks.AIR.defaultBlockState() : panelState;
        this.consumeHand = null;
    }

    public static PanelTextData toCore(PanelText compat) {
        if (compat == null) return PanelTextData.EMPTY;
        return PanelTextData.ofLegacyOrder(
                compat.text(), compat.size(), compat.x(), compat.y(), compat.font(), compat.spacing());
    }

    public static PanelText toCompat(PanelTextData data) {
        if (data == null) return PanelText.EMPTY;
        return new PanelText(data.text(), data.size(), data.x(), data.y(), data.fontId(), data.spacing());
    }

    public static void open(ServerPlayer player, VehicleMarkingPartEntity entity, int slot, InteractionHand hand) {
        openStatic(player, entity, slot, hand);
    }

    public static boolean openStatic(ServerPlayer player, VehicleMarkingPartEntity entity,
                                     int slot, InteractionHand hand) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        int clampedSlot = Math.clamp(slot, 0, 1);
        PanelTextMenu probe = new PanelTextMenu(0, entity, clampedSlot, hand);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        PanelTextData current = toCore(entity.panelText(clampedSlot));
        BlockState state = entity.getBlockState();
        byte[] encoded = SignageProtocol.encodePanelText(
                new SignageProtocol.PanelTextSubmit(0, targetRef, clampedSlot, current));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new PanelTextMenu(id, entity, clampedSlot, hand),
                TITLE),
                buf -> {
                    writeProtocolSync(buf, targetRef, encoded);
                    buf.writeVarInt(Block.getId(state));
                });
        return true;
    }

    /**
     * Opens a moving-carriage {@code contentOnly} PanelText editor.
     * Strictly requires an existing non-blank label in {@code slot} (matches {@code PanelTextMenu.java:31-32}).
     */
    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget, int slot,
                                     PanelTextData initialData, BlockState panelState) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null || slot < 0 || slot > 1 || initialData == null || initialData.isEmpty()) {
            return false;
        }
        BlockState safeState = panelState == null ? Blocks.AIR.defaultBlockState() : panelState;
        PanelTextMenu probe = new PanelTextMenu(0, movingTarget, slot, initialData, safeState);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodePanelText(
                new SignageProtocol.PanelTextSubmit(0, movingTarget, slot, initialData));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new PanelTextMenu(id, movingTarget, slot, initialData, safeState),
                TITLE),
                buf -> {
                    writeProtocolSync(buf, movingTarget, encoded);
                    buf.writeVarInt(Block.getId(safeState));
                });
        return true;
    }

    /**
     * Consumes one {@code panel_text} item when a static empty slot receives non-blank text
     * in non-creative mode. Returns {@code false} if the item is no longer present.
     */
    public boolean consumeStaticPlacementItem(ServerPlayer player, PanelTextData applied) {
        if (player == null || applied == null || contentOnly()) return true;
        if (!initial.text().isEmpty() || applied.isEmpty() || consumeHand == null
                || player.getAbilities().instabuild) {
            return true;
        }
        ItemStack held = player.getItemInHand(consumeHand);
        if (!held.is(NeoForgeSignageRegistries.PANEL_TEXT.get())) {
            return false;
        }
        held.shrink(1);
        return true;
    }

    public boolean commit(ServerPlayer player, PanelTextData updated) {
        if (!stillValid(player) || updated == null) return false;
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            if (updated.isEmpty()) return false;
            PanelTextData locked = updated.withOffset(initialData.x(), initialData.y());
            Optional<CarriageBlockSpace> spaceOpt = resolveMovingSpace(player, moving);
            if (spaceOpt.isEmpty()) return false;
            CarriageBlockSpace space = spaceOpt.get();
            long baseRev = space.revision();
            SignageToolService service = new SignageToolService();
            boolean changed = service.applyPanelText(
                    space, moving.cell(), new SignageProtocol.PanelTextSubmit(containerId, moving, slot, locked));
            if (changed) {
                List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
                if (!changes.isEmpty()) {
                    NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                            moving.carriageId(), baseRev, space.revision(), changes);
                }
            }
            return changed;
        }
        if (!(player.level().getBlockEntity(pos) instanceof VehicleMarkingPartEntity entity)) return false;
        if (!entity.panelText(slot).equals(initial)) return false;
        PanelTextData normalized = updated.isEmpty() ? PanelTextData.EMPTY : updated;
        PanelTextData applied = contentOnly()
                ? normalized.withOffset(initialData.x(), initialData.y())
                : normalized;
        if (contentOnly() && applied.isEmpty()) return false;
        if (!consumeStaticPlacementItem(player, applied)) return false;
        entity.setPanelText(slot, toCompat(applied));
        if (contentOnly()) commitEdit(player);
        return true;
    }

    public void commit(ServerPlayer player, PanelText updated) {
        if (updated == null) return;
        commit(player, toCore(updated));
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        if (state.isAir() || initialData.isEmpty()) return false;
        Optional<SignageCellData.VehicleMarkingPanel> panelOpt =
                state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (panelOpt.isEmpty()) return false;
        PanelTextData current = SignageToolService.fromPanelTextRecord(panelOpt.get().label(slot));
        return !current.isEmpty() && current.equals(initialData);
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || player.isSpectator() || !player.mayBuild()) return false;
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            return stillValidMoving(player, moving);
        }
        if (contentOnly()) {
            return super.stillValid(player);
        }
        if (!player.level().hasChunkAt(pos) || !player.level().mayInteract(player, pos)) return false;
        if (!(player.level().getBlockEntity(pos) instanceof VehicleMarkingPartEntity entity) || entity.isRemoved()) {
            return false;
        }
        if (target != null && (entity != target || target.isRemoved())) return false;
        if (!entity.panelText(slot).equals(initial)) return false;
        if (consumeHand != null && initial.text().isEmpty()
                && !player.getItemInHand(consumeHand).is(NeoForgeSignageRegistries.PANEL_TEXT.get())) {
            return false;
        }
        return player.distanceToSqr(Vec3.atCenterOf(pos)) <= DEFAULT_REACH_SQR;
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.PanelTextSubmit decoded = SignageProtocol.decodePanelText(sync.protocolPayload());
            BlockState state = buf.isReadable()
                    ? Block.stateById(buf.readVarInt())
                    : Blocks.AIR.defaultBlockState();
            VehicleMarkingPartEntity entity =
                    resolveClientEntity(inv, decoded.target(), VehicleMarkingPartEntity.class);
            return new Parsed(decoded.target(), entity, decoded.slot(), decoded.text(), state);
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        VehicleMarkingPartEntity entity = resolveClientEntity(inv, st, VehicleMarkingPartEntity.class);
        BlockState state = entity != null ? entity.getBlockState() : Blocks.AIR.defaultBlockState();
        PanelTextData initial = entity != null ? toCore(entity.panelText(0)) : PanelTextData.EMPTY;
        return new Parsed(st, entity, 0, initial, state);
    }
}
