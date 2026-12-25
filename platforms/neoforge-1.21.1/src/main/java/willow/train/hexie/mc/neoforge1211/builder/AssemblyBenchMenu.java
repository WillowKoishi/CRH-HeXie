package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerListener;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * MC 1.21.1 container menu for the Carriage Assembly Bench (造车台) with live Harmony Floppy slot
 * (Slot 0) + player inventory slots (Slots 1..36), plus bench-local capture bounds, floor height
 * ({@code 10..30}), carriage title, and atomic insert-expand / extract-pack-clear semantics.
 */
public final class AssemblyBenchMenu extends AbstractContainerMenu {
    public static final int GUI_WIDTH = 348;
    public static final int GUI_HEIGHT = 264;
    public static final int FLOPPY_SLOT_X = 245;
    public static final int FLOPPY_SLOT_Y = 227;
    public static final int INV_START_X = 107;
    public static final int INV_START_Y = 145;
    public static final int INV_SLOT_STEP = 15;
    public static final int HOTBAR_OFFSET_Y = 47;

    static final int MAX_TITLE_LENGTH = willow.train.hexie.builder.archive.CrhArchiveCodec.MAX_TITLE_BYTES;

    private record PendingInsert(int id, int confirmKind, BenchInsertion insertion) {}

    private final BlockPos benchPos;
    private ContainerLevelAccess access;
    @Nullable
    private CarriageAssemblyBenchBlockEntity serverBenchEntity;
    private final SimpleContainer floppyContainer = new SimpleContainer(1);
    @Nullable
    private PendingInsert pendingInsert;
    private int nextConfirmRequestId = 1;

    private final String initialTitle;
    private final String initialTrainName;
    private final int initialFloorHeight;
    private final int initialWidthX;
    private final int initialHeightY;
    private final int initialLengthZ;
    private final int initialOffsetX;
    private final int initialOffsetY;
    private final int initialOffsetZ;
    private final boolean initialXAxis;
    private final CarriageAssemblyBench.SlotState initialSlotState;
    private final int initialConflictCount;

    public AssemblyBenchMenu(int containerId, Inventory playerInv, FriendlyByteBuf buf) {
        super(NeoForgeBuilderRegistries.ASSEMBLY_BENCH_MENU.get(), containerId);
        this.benchPos = buf.readBlockPos().immutable();
        this.access = (playerInv != null && playerInv.player != null && playerInv.player.level() != null)
                ? ContainerLevelAccess.create(playerInv.player.level(), this.benchPos)
                : null;
        this.initialTitle = clampTitle(buf.readUtf(MAX_TITLE_LENGTH));
        this.initialFloorHeight = clamp(buf.readVarInt(),
                CarriageAssemblyBench.MIN_FLOOR_HEIGHT, CarriageAssemblyBench.MAX_FLOOR_HEIGHT);
        this.initialWidthX = clamp(buf.readVarInt(),
                CarriageAssemblyBench.MIN_WIDTH_X, CarriageAssemblyBench.MAX_WIDTH_X);
        this.initialHeightY = clamp(buf.readVarInt(),
                CarriageAssemblyBench.MIN_HEIGHT_Y, CarriageAssemblyBench.MAX_HEIGHT_Y);
        this.initialLengthZ = clamp(buf.readVarInt(),
                CarriageAssemblyBench.MIN_LENGTH_Z, CarriageAssemblyBench.MAX_LENGTH_Z);
        this.initialXAxis = buf.readBoolean();
        this.initialSlotState = buf.readEnum(CarriageAssemblyBench.SlotState.class);
        this.initialConflictCount = Math.max(0, buf.readVarInt());
        this.initialTrainName = buf.isReadable() ? buf.readUtf(TrainName.MAX_LENGTH) : "";
        this.initialOffsetX = buf.isReadable()
                ? clamp(buf.readVarInt(), CarriageAssemblyBench.MIN_OFFSET, CarriageAssemblyBench.MAX_OFFSET) : 0;
        this.initialOffsetY = buf.isReadable()
                ? clamp(buf.readVarInt(), CarriageAssemblyBench.MIN_OFFSET, CarriageAssemblyBench.MAX_OFFSET) : 0;
        this.initialOffsetZ = buf.isReadable()
                ? clamp(buf.readVarInt(), CarriageAssemblyBench.MIN_OFFSET, CarriageAssemblyBench.MAX_OFFSET) : 0;
        addSlots(playerInv);
    }

    public AssemblyBenchMenu(int containerId, Inventory playerInv, BlockPos benchPos,
                             CarriageAssemblyBenchBlockEntity be, ContainerLevelAccess access) {
        super(NeoForgeBuilderRegistries.ASSEMBLY_BENCH_MENU.get(), containerId);
        this.benchPos = Objects.requireNonNull(benchPos, "benchPos").immutable();
        this.serverBenchEntity = Objects.requireNonNull(be, "be");
        this.access = access;
        CarriageAssemblyBench bench = be.bench();
        this.initialTitle = clampTitle(bench.carriageTitle());
        this.initialTrainName = bench.trainName();
        this.initialFloorHeight = bench.floorHeight();
        this.initialWidthX = bench.widthX();
        this.initialHeightY = bench.heightY();
        this.initialLengthZ = bench.lengthZ();
        this.initialOffsetX = bench.offsetX();
        this.initialOffsetY = bench.offsetY();
        this.initialOffsetZ = bench.offsetZ();
        this.initialXAxis = isXAxis(bench.benchFacing());
        this.initialSlotState = bench.slotState();
        this.initialConflictCount = bench.lastConflicts().size();
        this.floppyContainer.setItem(0, be.mirrorFloppyStack());
        addSlots(playerInv);
    }

    private void addSlots(@Nullable Inventory playerInv) {
        addSlot(new Slot(floppyContainer, 0, FLOPPY_SLOT_X, FLOPPY_SLOT_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return isAcceptedDriveItem(stack);
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });

        if (playerInv != null) {
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 9; col++) {
                    addSlot(new Slot(playerInv, col + row * 9 + 9,
                            INV_START_X + col * INV_SLOT_STEP, INV_START_Y + row * INV_SLOT_STEP));
                }
            }
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col,
                        INV_START_X + col * INV_SLOT_STEP, INV_START_Y + HOTBAR_OFFSET_Y));
            }
        }
    }

    public static boolean isHarmonyFloppy(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getItem() instanceof HarmonyMediaItem media
                && media.mediaKind() == StorageMediaRef.MediaKind.FLOPPY;
    }

    public static boolean isAcceptedDriveItem(ItemStack stack) {
        return isHarmonyFloppy(stack) || CreateSchematicBridge.isCreateSchematic(stack);
    }

    public static boolean isXAxis(Face facing) {
        return facing == Face.EAST || facing == Face.WEST;
    }

    public static void writeOpenData(FriendlyByteBuf buf, BlockPos pos, CarriageAssemblyBench bench) {
        buf.writeBlockPos(pos);
        buf.writeUtf(clampTitle(bench.carriageTitle()), MAX_TITLE_LENGTH);
        buf.writeVarInt(bench.floorHeight());
        buf.writeVarInt(bench.widthX());
        buf.writeVarInt(bench.heightY());
        buf.writeVarInt(bench.lengthZ());
        buf.writeBoolean(isXAxis(bench.benchFacing()));
        buf.writeEnum(bench.slotState());
        buf.writeVarInt(bench.lastConflicts().size());
        buf.writeUtf(bench.trainName(), TrainName.MAX_LENGTH);
        buf.writeVarInt(bench.offsetX());
        buf.writeVarInt(bench.offsetY());
        buf.writeVarInt(bench.offsetZ());
    }

    static String clampTitle(String raw) {
        return MediaText.limit(raw, MAX_TITLE_LENGTH);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public BlockPos benchPos() { return benchPos; }
    public String initialTitle() { return initialTitle; }
    public String initialTrainName() { return initialTrainName; }
    public int initialFloorHeight() { return initialFloorHeight; }
    public int initialWidthX() { return initialWidthX; }
    public int initialHeightY() { return initialHeightY; }
    public int initialLengthZ() { return initialLengthZ; }
    public int initialOffsetX() { return initialOffsetX; }
    public int initialOffsetY() { return initialOffsetY; }
    public int initialOffsetZ() { return initialOffsetZ; }
    public boolean initialXAxis() { return initialXAxis; }
    public CarriageAssemblyBench.SlotState initialSlotState() { return initialSlotState; }
    public int initialConflictCount() { return initialConflictCount; }
    public ItemStack floppyStack() { return floppyContainer.getItem(0); }

    void syncFloppySlotFromBench() {
        if (serverBenchEntity == null) return;
        if (!serverBenchEntity.matchesFloppy(floppyContainer.getItem(0))) {
            floppyContainer.setItem(0, serverBenchEntity.mirrorFloppyStack());
        }
    }

    @Nullable
    private CarriageAssemblyBenchBlockEntity resolveBenchEntity(Player player) {
        if (serverBenchEntity != null && !serverBenchEntity.isRemoved()) {
            return serverBenchEntity;
        }
        if (player != null && player.level() != null && player.level().isLoaded(benchPos)
                && player.level().getBlockEntity(benchPos) instanceof CarriageAssemblyBenchBlockEntity be) {
            serverBenchEntity = be;
            return be;
        }
        return null;
    }

    @Override
    public void broadcastChanges() {
        syncFloppySlotFromBench();
        super.broadcastChanges();
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return slot != null && slot.index != 0;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot != null && slot.index != 0;
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (player instanceof ServerPlayer server) cancelPendingInsert(server);
        if (slotId == 0) {
            if (player instanceof ServerPlayer server) handleDriveClick(server, button, clickType);
            return;
        }
        if (clickType == ClickType.QUICK_MOVE && slotId > 0 && slotId < slots.size()) {
            Slot source = slots.get(slotId);
            if (isAcceptedDriveItem(source.getItem())) {
                if (!(player instanceof ServerPlayer server)) return;
                var bench = resolveBenchEntity(server);
                if (bench != null && !loaded(bench)) {
                    startInsertion(server, bench, source);
                    return;
                }
            }
        }
        super.clicked(slotId, button, clickType, player);
    }

    private static boolean loaded(CarriageAssemblyBenchBlockEntity bench) {
        return bench.bench().slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING;
    }

    private void handleDriveClick(ServerPlayer player, int button, ClickType type) {
        var bench = resolveBenchEntity(player);
        if (bench == null) {
            broadcastFullState();
            return;
        }
        syncFloppySlotFromBench();
        switch (type) {
            case PICKUP -> {
                if (button == 0 || button == 1) exchange(player, bench, null);
            }
            case SWAP -> {
                if (button == Inventory.SLOT_OFFHAND || Inventory.isHotbarSlot(button)) {
                    exchange(player, bench, new Slot(player.getInventory(), button, 0, 0));
                } else broadcastFullState();
            }
            case QUICK_MOVE, THROW -> {
                if (loaded(bench)) eject(player, bench, type, null);
                else broadcastFullState();
            }
            case CLONE -> {
                if (player.getAbilities().instabuild && getCarried().isEmpty() && !floppyStack().isEmpty()) {
                    setCarried(floppyStack().copyWithCount(1));
                }
                broadcastFullState();
            }
            default -> broadcastFullState();
        }
    }

    private ItemStack item(@Nullable Slot source) {
        return source == null ? getCarried() : source.getItem();
    }

    private void replace(@Nullable Slot target, ItemStack stack) {
        if (target == null) setCarried(stack);
        else target.setByPlayer(stack);
    }

    private void exchange(ServerPlayer player, CarriageAssemblyBenchBlockEntity bench, @Nullable Slot source) {
        ItemStack stack = item(source);
        if (loaded(bench)) {
            if (stack.isEmpty()) eject(player, bench, ClickType.PICKUP, source);
            else broadcastFullState();
            return;
        }
        if (isAcceptedDriveItem(stack)) {
            startInsertion(player, bench, source);
            return;
        }
        if (CreateSchematicBridge.isEmptyCreateSchematic(stack)) {
            BuilderNetworkHandlers.sendStatusKey(player, false, "message.hexie.builder.create_schematic_empty");
        } else if (!stack.isEmpty() && stack.getItem() instanceof HarmonyMediaItem) {
            BuilderNetworkHandlers.sendStatus(player, false,
                    "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)");
        }
        broadcastFullState();
    }

    void ejectToInventory(ServerPlayer player, CarriageAssemblyBenchBlockEntity bench) {
        eject(player, bench, ClickType.QUICK_MOVE, null);
    }

    private void eject(ServerPlayer player, CarriageAssemblyBenchBlockEntity bench, ClickType type, @Nullable Slot target) {
        var result = bench.extractFloppyStack(player.level(), player.getGameProfile().getName());
        ItemStack out = result.floppy();
        if (result.success() && !out.isEmpty()) {
            switch (type) {
                case QUICK_MOVE -> giveBack(player, out);
                case THROW -> player.drop(out, true);
                default -> replace(target, out);
            }
        }
        syncFloppySlotFromBench();
        BuilderNetworkHandlers.sendBenchState(player, bench.bench());
        BuilderNetworkHandlers.sendStatus(player, result.success(), result.message());
        broadcastFullState();
    }

    private static void giveBack(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) player.drop(stack, false);
    }

    private void startInsertion(ServerPlayer player, CarriageAssemblyBenchBlockEntity bench, @Nullable Slot source) {
        var store = NeoForgeHexieServerState.assetStore().orElse(null);
        if (store == null) {
            BuilderNetworkHandlers.sendStatus(player, false, "Asset store unavailable");
            broadcastFullState();
            return;
        }
        var stack = item(source);
        if (isHarmonyFloppy(stack)) {
            insert(player, bench, new BenchInsertion(bench, source, stack, store, null));
            return;
        }
        var conversion = CreateSchematicBridge.inspectAndConvert(player.serverLevel(), stack, store);
        if (conversion == null || !conversion.success() || conversion.floppyRef() == null) {
            if (conversion != null) store.releaseAll(conversion.retainedAssets());
            String key = conversion != null && conversion.errorKey() != null && !conversion.errorKey().isBlank()
                    ? conversion.errorKey() : "message.hexie.builder.create_schematic_file_not_found";
            if (conversion != null && conversion.errorArg() != null && !conversion.errorArg().isEmpty()) {
                BuilderNetworkHandlers.sendStatusKey(player, false, key, conversion.errorArg());
            } else {
                BuilderNetworkHandlers.sendStatusKey(player, false, key);
            }
            broadcastFullState();
            return;
        }
        prompt(player, new BenchInsertion(bench, source, stack, store, conversion),
                0, BuilderNetworkHandlers.CONFIRM_KIND_CREATE_CONVERT);
    }

    private void prompt(ServerPlayer player, BenchInsertion insertion, int conflicts, int kind) {
        pendingInsert = new PendingInsert(nextConfirmRequestId++, kind, insertion);
        syncFloppySlotFromBench();
        BuilderNetworkHandlers.sendBenchOverwriteConfirm(player, containerId, benchPos, pendingInsert.id(), conflicts, kind);
        broadcastFullState();
    }

    void handleOverwriteResponse(ServerPlayer player, int requestId, boolean confirmed) {
        // A delayed or duplicate reply must not consume a newer prompt.
        if (pendingInsert == null || pendingInsert.id() != requestId) return;
        var pending = pendingInsert;
        var insertion = pending.insertion();
        var bench = resolveBenchEntity(player);
        if (!confirmed || !insertion.matches(bench, item(insertion.source))) {
            cancelPendingInsert(player);
            syncFloppySlotFromBench();
            broadcastFullState();
            return;
        }
        pendingInsert = null;
        if (pending.confirmKind() == BuilderNetworkHandlers.CONFIRM_KIND_MISSING_BLOCKS) {
            insertion.approveMissingBlocks();
        }
        insert(player, bench, insertion);
    }

    private void insert(ServerPlayer player, CarriageAssemblyBenchBlockEntity bench, BenchInsertion insertion) {
        var source = insertion.source;
        var stack = item(source);
        boolean committed = false;
        try {
            var result = insertion.apply(player, stack);
            if (result.requiresMissingBlockConfirm()) {
                prompt(player, insertion, result.missingBlockCount(), BuilderNetworkHandlers.CONFIRM_KIND_MISSING_BLOCKS);
                return;
            }
            if (result.requiresOverwriteConfirm()) {
                prompt(player, insertion, result.conflictCount(), BuilderNetworkHandlers.CONFIRM_KIND_OVERWRITE_TWO_CLICK);
                return;
            }
            committed = result.success();
            if (committed) {
                // Converted schematics stay in their original slot. Return a cursor schematic to inventory.
                if (insertion.conversion == null || source == null) {
                    ItemStack used = stack.split(1);
                    if (stack.isEmpty()) replace(source, ItemStack.EMPTY);
                    else if (source != null) source.setChanged();
                    if (insertion.conversion != null) giveBack(player, used);
                }
            } else {
                bench.syncToClients();
            }
            syncFloppySlotFromBench();
            BuilderNetworkHandlers.sendBenchState(player, bench.bench());
            sendInsertStatus(player, result);
            broadcastFullState();
            if (committed && insertion.conversion != null) {
                BuilderNetworkHandlers.sendBenchCreateMorph(player, containerId, benchPos);
            }
        } finally {
            if (!committed && pendingInsert == null) insertion.cancel();
        }
    }

    private void cancelPendingInsert(@Nullable Player player) {
        if (pendingInsert == null) return;
        var insertion = pendingInsert.insertion();
        pendingInsert = null;
        insertion.cancel();
        if (player instanceof ServerPlayer server && resolveBenchEntity(server) != null) {
            BuilderNetworkHandlers.sendBenchState(server, serverBenchEntity.bench());
        }
    }

    @Override
    public void removed(Player player) {
        cancelPendingInsert(player);
        super.removed(player);
    }

    private static void sendInsertStatus(ServerPlayer sp, CarriageAssemblyBenchBlockEntity.FloppyOpResult res) {
        if (!res.success() && res.conflictCount() > 0) {
            BuilderNetworkHandlers.sendStatusKey(
                    sp, false, "message.hexie.builder.bench_area_occupied", Integer.toString(res.conflictCount()));
            return;
        }
        BuilderNetworkHandlers.sendStatus(sp, res.success(), res.message());
    }

    /** Initialize once and follow slot updates, including menu sync and quick moves. */
    void observeMedia(ContainerListener listener) {
        floppyContainer.addListener(listener);
        listener.containerChanged(floppyContainer);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index <= 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < 28) {
            if (!moveItemStackTo(stack, 28, slots.size(), false)) return ItemStack.EMPTY;
        } else {
            if (!moveItemStackTo(stack, 1, 28, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        if (stack.getCount() == copy.getCount()) return ItemStack.EMPTY;
        slot.onTake(player, stack);
        return copy;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || player.level() == null || player.isSpectator()) return false;
        ContainerLevelAccess levelAccess = this.access;
        if (levelAccess == null) {
            if (!player.level().isLoaded(benchPos)
                    || !player.level().getBlockState(benchPos).is(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH.get())) {
                return false;
            }
            levelAccess = ContainerLevelAccess.create(player.level(), benchPos);
            this.access = levelAccess;
        }
        if (!levelAccess.evaluate((level, pos) -> level == player.level() && level.isLoaded(pos), false)) {
            return false;
        }
        return stillValid(levelAccess, player, NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH.get());
    }
}
