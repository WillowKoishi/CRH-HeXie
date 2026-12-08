package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;
import willow.train.hexie.traincontrol.cab.CabControlHost;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabDeskControls;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.cab.SimpleCabControls;

/**
 * Thin MC 1.21.1 driving console BlockEntity (verbatim to {@code DrivingConsoleEntity} with
 * {@code TestDrivingConsoleBlock} deleted and ZERO static bench physics).
 *
 * <p>Persists {@code "CabControls"} (v0..v5 + legacy {@code "TestControls"} fallback) and opaque
 * {@code "PendingTimetable"} exclusively through {@link BlockEntityPayloadCodec} and normalizes all
 * bench cab state via {@code :core} {@link CabServerSessionManager}. Static world benches always report
 * {@code speed = 0} via {@link DrivingConsoleVisualEmitter#staticBenchDisplayState()}.
 */
public final class PackDrivingConsoleBlockEntity extends HexieBlockEntity {
    private final DrivingConsoleVisualEmitter.VisualTravelTracker visualTravel =
            new DrivingConsoleVisualEmitter.VisualTravelTracker();

    private CabState cabState;
    private ConsoleCellData cellData;
    private Supplier<CabState> controlsSource;
    private boolean vehicleSource;
    private Supplier<CabDisplayState> displaySource = DrivingConsoleVisualEmitter::staticBenchDisplayState;

    public PackDrivingConsoleBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgePacksRegistries.DRIVING_CONSOLE_BE.get(), pos, state);
        CabState initial = CabServerSessionManager.defaultCabState(resolveKind(state));
        this.cabState = initial;
        this.cellData = CabServerSessionManager.toConsoleCellData(initial, new byte[0]);
    }

    public ConsoleKind consoleKind() {
        return resolveKind(getBlockState());
    }

    private static ConsoleKind resolveKind(BlockState state) {
        if (state != null && state.getBlock() instanceof PackDrivingConsoleBlock console) {
            return console.consoleKind();
        }
        ConsoleKind resolved = NeoForgeRayPickBridge.resolveConsoleKind(state);
        return resolved != null ? resolved : ConsoleKind.CRH2A_STANDARD;
    }

    public ConsoleCellData cellData() {
        return cellData;
    }

    public void applyCellData(ConsoleCellData next) {
        ConsoleCellData effective = next != null ? next : ConsoleCellData.NEUTRAL;
        CabState normalized = CabServerSessionManager.fromConsoleCellData(effective, consoleKind());
        this.cabState = normalized;
        this.cellData = CabServerSessionManager.toConsoleCellData(normalized, effective);
        notifyUpdate();
    }

    public boolean hasVehicleSource() {
        return vehicleSource;
    }

    public void controlsSource(Supplier<CabState> source) {
        this.controlsSource = Objects.requireNonNull(source, "source");
        this.vehicleSource = true;
    }

    public CabState controls() {
        return controlsSource != null ? controlsSource.get() : cabState;
    }

    public ControlState surfaceState() {
        return controls().surface(CabControlLayouts.trainControlFor(consoleKind()));
    }

    public HandleState handleState() {
        return HandleState.fromCabState(controls(), consoleKind());
    }

    public double visualTravel(BlockControl control, double target, double gameTime) {
        return visualTravel.visualTravel(control, target, gameTime);
    }

    public ControlSurface.Animation animationAt(double gameTime) {
        return visualTravel.at(gameTime);
    }

    /** Opaque timetable data matching {@code DrivingConsoleEntity.timetable()}. */
    public CompoundTag timetable() {
        CompoundTag decoded = BlockEntityPayloadCodec.decodeTagGzip(cellData.pendingTimetableOpaque());
        return decoded != null ? decoded : new CompoundTag();
    }

    public void readTimetable(CompoundTag data) {
        byte[] encoded = (data == null || data.isEmpty())
                ? new byte[0]
                : BlockEntityPayloadCodec.encodeTagGzip(data);
        this.cellData = this.cellData.withPendingTimetableOpaque(encoded);
        notifyUpdate();
    }

    /** Operates a stationary bench control at strictly {@code speed = 0.0} (ZERO bench physics). */
    public void operateControl(String controlId, int value) {
        ConsoleKind kind = consoleKind();
        CabControlHost host = CabServerSessionManager.hostFor(kind);
        CabState next = CabDeskControls.operateControls(host, currentBlockStateData(), controlId, value, cabState, 0.0);
        if (next == null) {
            return;
        }
        this.cabState = next;
        this.cellData = CabServerSessionManager.toConsoleCellData(next, cellData);
        notifyUpdate();
    }

    /** Applies stationary bench keyboard bindings at strictly {@code speed = 0.0} (ZERO bench physics). */
    public void benchKeyboard(boolean toggleSimple, int mask) {
        ConsoleKind kind = consoleKind();
        CabControlHost host = CabServerSessionManager.hostFor(kind);
        CabState next = SimpleCabControls.applyBindings(host, currentBlockStateData(), cabState, toggleSimple, mask, 0.0);
        if (next == null) {
            return;
        }
        this.cabState = next;
        this.cellData = CabServerSessionManager.toConsoleCellData(next, cellData);
        notifyUpdate();
    }

    public void displaySource(Supplier<CabDisplayState> source) {
        this.displaySource = Objects.requireNonNull(source, "source");
    }

    public void speedSource(DoubleSupplier source) {
        Objects.requireNonNull(source, "source");
        displaySource(() -> CabDisplayState.speedOnly(source.getAsDouble()));
    }

    public CabDisplayState displayState() {
        return displaySource.get();
    }

    public double speedKmh() {
        return displayState().speedKmh();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        BlockEntityPayloadCodec.writeConsole(tag, cellData);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        BlockEntityPayloadCodec.writeConsole(tag, cellData);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        ConsoleCellData raw = BlockEntityPayloadCodec.readConsole(tag);
        CabState normalized = CabServerSessionManager.fromConsoleCellData(raw, consoleKind());
        this.cabState = normalized;
        this.cellData = CabServerSessionManager.toConsoleCellData(normalized, raw);
    }

    private BlockStateData currentBlockStateData() {
        BlockState state = getBlockState();
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId id = rl != null
                ? new BlockId(rl.getNamespace(), rl.getPath())
                : BlockId.hexie("crh2a_driving_console");
        Direction facing = state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING)
                : Direction.NORTH;
        return new BlockStateData(id, Map.of("facing", facing.getSerializedName()), Optional.of(cellData));
    }
}
