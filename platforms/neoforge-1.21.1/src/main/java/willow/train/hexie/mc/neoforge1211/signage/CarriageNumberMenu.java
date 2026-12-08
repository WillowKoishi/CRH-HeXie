package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignagePanelEnums;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;

/**
 * Container-validated menu ({@code D3-16}) for editing the 2-digit local electronic carriage
 * number on a display host across both static world panels and moving carriages via {@link SignageProtocol}.
 */
public final class CarriageNumberMenu extends BlockEntityEditMenu<BlockEntity> {
    private static final Component TITLE = Component.translatable("gui.hexie.carriage_number.title");

    public final BlockPos pos;
    public final String initialNumber;
    private final BlockState initialState;
    private final Predicate<Player> customValid;
    private final Consumer<String> customApply;

    private record Parsed(SignageProtocol.EditTarget editTarget, BlockEntity entity, String initialNumber) {}

    public CarriageNumberMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, parse(inv, buf));
    }

    private CarriageNumberMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), BlockEntity.class);
        this.pos = targetPos();
        this.initialNumber = parsed.initialNumber();
        this.initialState = parsed.entity() != null ? parsed.entity().getBlockState() : null;
        this.customValid = null;
        this.customApply = null;
    }

    public CarriageNumberMenu(int id, String initialNumber, Predicate<Player> valid, Consumer<String> apply) {
        super(NeoForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id,
                new SignageProtocol.StaticTarget(0, 0, 0), null, BlockEntity.class);
        this.pos = BlockPos.ZERO;
        this.initialNumber = PassengerCarriageNumber.clean(initialNumber);
        this.initialState = null;
        this.customValid = Objects.requireNonNull(valid, "valid");
        this.customApply = Objects.requireNonNull(apply, "apply");
    }

    public CarriageNumberMenu(int id, BlockEntity blockEntity, String initialNumber) {
        super(NeoForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id, blockEntity, BlockEntity.class);
        this.pos = blockEntity != null ? blockEntity.getBlockPos().immutable() : BlockPos.ZERO;
        this.initialNumber = PassengerCarriageNumber.clean(initialNumber);
        this.initialState = blockEntity != null ? blockEntity.getBlockState() : null;
        this.customValid = null;
        this.customApply = null;
    }

    public CarriageNumberMenu(int id, SignageProtocol.MovingTarget movingTarget, String initialNumber) {
        super(NeoForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id,
                movingTarget, null, BlockEntity.class);
        this.pos = toBlockPos(movingTarget.cell());
        this.initialNumber = PassengerCarriageNumber.clean(initialNumber);
        this.initialState = null;
        this.customValid = null;
        this.customApply = null;
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity blockEntity) {
        if (player == null || !(blockEntity instanceof PassengerDisplayPanel.PassengerDisplayHost host) || blockEntity.isRemoved()) {
            return false;
        }
        String initial = PassengerCarriageNumber.clean(host.carriageNumber());
        CarriageNumberMenu probe = new CarriageNumberMenu(0, blockEntity, initial);
        if (!probe.stillValid(player)) {
            return false;
        }
        SignageProtocol.StaticTarget targetRef = staticTarget(blockEntity.getBlockPos());
        byte[] encoded = SignageProtocol.encodeCarriageNumber(
                new SignageProtocol.CarriageNumberSubmit(0, targetRef, initial));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageNumberMenu(id, blockEntity, initial),
                TITLE),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     String initialNumber) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        String clean = PassengerCarriageNumber.clean(initialNumber);
        CarriageNumberMenu probe = new CarriageNumberMenu(0, movingTarget, clean);
        if (!probe.stillValid(player)) {
            return false;
        }
        byte[] encoded = SignageProtocol.encodeCarriageNumber(
                new SignageProtocol.CarriageNumberSubmit(0, movingTarget, clean));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageNumberMenu(id, movingTarget, clean),
                TITLE),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public boolean submit(Player player, String number) {
        if (!PassengerCarriageNumber.valid(number) || !stillValid(player)) {
            return false;
        }
        if (customApply != null) {
            customApply.accept(number);
            return true;
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            Optional<CarriageBlockSpace> spaceOpt = resolveMovingSpace(player, moving);
            if (spaceOpt.isEmpty()) return false;
            CarriageBlockSpace space = spaceOpt.get();
            long baseRev = space.revision();
            SignageToolService service = new SignageToolService();
            boolean changed = service.applyCarriageNumber(
                    space, moving.cell(), new SignageProtocol.CarriageNumberSubmit(containerId, moving, number));
            if (changed) {
                List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
                if (!changes.isEmpty()) {
                    NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                            moving.carriageId(), baseRev, space.revision(), changes);
                }
            }
            return changed;
        }
        if (editTarget() instanceof PassengerDisplayPanel.PassengerDisplayHost host) {
            host.setCarriageNumber(number);
            return true;
        }
        return false;
    }

    public void commit(Player player, String number) {
        submit(player, number);
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        if (state.isAir()) return false;
        String mountProp = state.properties().containsKey(PanelDisplayMount.PROPERTY.getName())
                ? state.propertyOrDefault(PanelDisplayMount.PROPERTY.getName(), "none")
                : state.propertyOrDefault(PanelConversionCatalog.PROP_DISPLAY_MOUNT, "none");
        if (!SignagePanelEnums.PanelDisplayMountKind.fromName(mountProp).hasNumber()) {
            return false;
        }
        String current = state.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                .map(SignageCellData.VehicleMarkingPanel::carriageNumber)
                .orElseGet(() -> state.payloadAs(SignageCellData.PassengerPanel.class)
                        .map(SignageCellData.PassengerPanel::carriageNumber)
                        .orElse(""));
        return PassengerCarriageNumber.clean(current).equals(initialNumber);
    }

    @Override
    public boolean stillValid(Player player) {
        if (customValid != null) {
            return customValid.test(player);
        }
        if (player == null || !player.mayBuild() || player.isSpectator()) {
            return false;
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            return stillValidMoving(player, moving);
        }
        if (contentOnly()) {
            return super.stillValid(player);
        }
        Level level = player.level();
        BlockEntity be = editTarget();
        if (!(be instanceof PassengerDisplayPanel.PassengerDisplayHost host) || be.isRemoved()
                || be.getLevel() != level || !level.hasChunkAt(pos)
                || level.getBlockEntity(pos) != be || !level.mayInteract(player, pos)) {
            return false;
        }
        BlockState state = initialState != null ? initialState : be.getBlockState();
        if (!level.getBlockState(pos).equals(state)
                || !PassengerDisplayPanel.supports(state.getBlock())
                || !state.hasProperty(PanelDisplayMount.PROPERTY)
                || !PanelDisplayMount.get(state).hasNumber()
                || !PassengerCarriageNumber.clean(host.carriageNumber()).equals(initialNumber)) {
            return false;
        }
        if (state.getBlock() instanceof PartStructure) {
            PartStructures.Root root = PartStructures.resolve(level, pos);
            if (root == null || !root.pos().equals(pos)) {
                return false;
            }
            boolean reachable = false;
            for (BlockPos cell : root.structure().partCells(level, pos, state).keySet()) {
                if (!level.hasChunkAt(cell) || !level.mayInteract(player, cell)) {
                    return false;
                }
                reachable |= player.canInteractWithBlock(cell, 1.0);
            }
            return reachable;
        }
        return player.canInteractWithBlock(pos, 1.0);
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.CarriageNumberSubmit decoded =
                    SignageProtocol.decodeCarriageNumber(sync.protocolPayload());
            BlockEntity entity = resolveClientEntity(inv, decoded.target(), BlockEntity.class);
            return new Parsed(decoded.target(), entity, PassengerCarriageNumber.clean(decoded.carriageNumber()));
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        BlockEntity entity = resolveClientEntity(inv, st, BlockEntity.class);
        String initial = entity instanceof PassengerDisplayPanel.PassengerDisplayHost host
                ? PassengerCarriageNumber.clean(host.carriageNumber()) : "";
        return new Parsed(st, entity, initial);
    }
}
