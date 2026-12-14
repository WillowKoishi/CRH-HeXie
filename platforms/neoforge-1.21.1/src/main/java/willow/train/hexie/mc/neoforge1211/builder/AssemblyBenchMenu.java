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
    public static final int INV_START_X = 93;
    public static final int INV_START_Y = 134;
    public static final int HOTBAR_OFFSET_Y = 56;

    static final int MAX_TITLE_LENGTH = willow.train.hexie.builder.archive.CrhArchiveCodec.MAX_TITLE_BYTES;

    private enum PendingInsertSource { CARRIED, MENU_SLOT, HOTBAR, OFFHAND }

    private record PendingInsert(
            int requestId,
            PendingInsertSource source,
            int sourceIndex,
            ItemStack expectedSnapshot) {}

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
    private final boolean initialXAxis;
    private final CarriageAssemblyBench.SlotState initialSlotState;
    private final int initialConflictCount;

    public AssemblyBenchMenu(int containerId, Inventory playerInv, FriendlyByteBuf buf) {
        super(NeoForgeBuilderRegistries.ASSEMBLY_BENCH_MENU.get(), containerId);
        this.benchPos = buf.readBlockPos().immutable();
        this.access = (playerInv != null && playerInv.player != null && playerInv.player.level() != null)
                ? ContainerLevelAccess.create(playerInv.player.level(), this.benchPos)
                : null;
        this.initialTitle = buf.readUtf(MAX_TITLE_LENGTH);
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
                return isHarmonyFloppy(stack);
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });

        if (playerInv != null) {
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 9; col++) {
                    addSlot(new Slot(playerInv, col + row * 9 + 9, INV_START_X + col * 18, INV_START_Y + row * 18));
                }
            }
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col, INV_START_X + col * 18, INV_START_Y + HOTBAR_OFFSET_Y));
            }
        }
    }

    public static boolean isHarmonyFloppy(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getItem() instanceof HarmonyMediaItem media
                && media.mediaKind() == StorageMediaRef.MediaKind.FLOPPY;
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
    }

    private static String clampTitle(String raw) {
        if (raw == null) return "";
        return raw.length() > MAX_TITLE_LENGTH ? raw.substring(0, MAX_TITLE_LENGTH) : raw;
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
        if (player != null && !player.level().isClientSide) {
            this.pendingInsert = null;
        }
        if (slotId == 0) {
            if (player == null || player.level().isClientSide) {
                return;
            }
            handleFloppySlotClick(button, clickType, player);
            return;
        }

        if (clickType == ClickType.QUICK_MOVE && slotId >= 1 && slotId < slots.size()) {
            Slot src = slots.get(slotId);
            if (src.hasItem() && isHarmonyFloppy(src.getItem())) {
                if (player == null || player.level().isClientSide) {
                    return;
                }
                CarriageAssemblyBenchBlockEntity be = resolveBenchEntity(player);
                if (be != null && be.bench().slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING
                        && player instanceof ServerPlayer sp) {
                    tryInsertFromSource(sp, be, PendingInsertSource.MENU_SLOT, slotId, src.getItem(), false);
                    return;
                }
            }
        }

        super.clicked(slotId, button, clickType, player);
    }

    private void handleFloppySlotClick(int button, ClickType clickType, Player player) {
        if (!(player instanceof ServerPlayer sp)) return;
        CarriageAssemblyBenchBlockEntity be = resolveBenchEntity(sp);
        if (be == null) {
            broadcastFullState();
            return;
        }
        syncFloppySlotFromBench();
        CarriageAssemblyBench bench = be.bench();

        switch (clickType) {
            case PICKUP -> {
                if (button != 0 && button != 1) return;
                ItemStack carried = getCarried();
                if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                    if (isHarmonyFloppy(carried)) {
                        tryInsertFromSource(sp, be, PendingInsertSource.CARRIED, -1, carried, false);
                        return;
                    } else if (!carried.isEmpty() && carried.getItem() instanceof HarmonyMediaItem) {
                        BuilderNetworkHandlers.sendStatus(sp, false,
                                "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)");
                    }
                } else if (carried.isEmpty()) {
                    var res = be.extractFloppyStack(sp.level(), sp.getGameProfile().getName());
                    if (res.success() && !res.floppy().isEmpty()) {
                        setCarried(res.floppy());
                    }
                    syncFloppySlotFromBench();
                    BuilderNetworkHandlers.sendBenchState(sp, bench);
                    BuilderNetworkHandlers.sendStatus(sp, res.success(), res.message());
                }
                broadcastFullState();
            }
            case QUICK_MOVE -> {
                if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                    var res = be.extractFloppyStack(sp.level(), sp.getGameProfile().getName());
                    if (res.success() && !res.floppy().isEmpty()) {
                        ItemStack out = res.floppy();
                        if (!sp.getInventory().add(out)) {
                            sp.drop(out, false);
                        }
                    }
                    syncFloppySlotFromBench();
                    BuilderNetworkHandlers.sendBenchState(sp, bench);
                    BuilderNetworkHandlers.sendStatus(sp, res.success(), res.message());
                }
                broadcastFullState();
            }
            case THROW -> {
                if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                    var res = be.extractFloppyStack(sp.level(), sp.getGameProfile().getName());
                    if (res.success() && !res.floppy().isEmpty()) {
                        sp.drop(res.floppy(), true);
                    }
                    syncFloppySlotFromBench();
                    BuilderNetworkHandlers.sendBenchState(sp, bench);
                    BuilderNetworkHandlers.sendStatus(sp, res.success(), res.message());
                }
                broadcastFullState();
            }
            case SWAP -> {
                boolean offhand = button == 40;
                boolean hotbar = button >= 0 && button < 9;
                if (offhand || hotbar) {
                    ItemStack invStack = offhand
                            ? sp.getInventory().offhand.get(0)
                            : sp.getInventory().getItem(button);
                    if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING && isHarmonyFloppy(invStack)) {
                        tryInsertFromSource(
                                sp,
                                be,
                                offhand ? PendingInsertSource.OFFHAND : PendingInsertSource.HOTBAR,
                                offhand ? 0 : button,
                                invStack,
                                false);
                        return;
                    } else if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING && invStack.isEmpty()) {
                        var res = be.extractFloppyStack(sp.level(), sp.getGameProfile().getName());
                        if (res.success() && !res.floppy().isEmpty()) {
                            if (offhand) sp.getInventory().offhand.set(0, res.floppy());
                            else sp.getInventory().setItem(button, res.floppy());
                        }
                        syncFloppySlotFromBench();
                        BuilderNetworkHandlers.sendBenchState(sp, bench);
                        BuilderNetworkHandlers.sendStatus(sp, res.success(), res.message());
                    }
                }
                broadcastFullState();
            }
            case CLONE -> {
                if (sp.getAbilities().instabuild && getCarried().isEmpty() && !floppyContainer.getItem(0).isEmpty()) {
                    setCarried(floppyContainer.getItem(0).copyWithCount(1));
                }
                broadcastFullState();
            }
            default -> broadcastFullState();
        }
    }

    private void tryInsertFromSource(
            ServerPlayer sp,
            CarriageAssemblyBenchBlockEntity be,
            PendingInsertSource source,
            int sourceIndex,
            ItemStack srcStack,
            boolean allowOverwrite) {
        var res = be.insertFloppyStack(sp.level(), srcStack, allowOverwrite);
        if (res.requiresOverwriteConfirm() && !allowOverwrite) {
            int reqId = nextConfirmRequestId++;
            this.pendingInsert = new PendingInsert(reqId, source, sourceIndex, srcStack.copyWithCount(1));
            syncFloppySlotFromBench();
            BuilderNetworkHandlers.sendBenchOverwriteConfirm(sp, containerId, benchPos, reqId, res.conflictCount());
            broadcastFullState();
            return;
        }
        if (res.success()) {
            srcStack.shrink(1);
            switch (source) {
                case CARRIED -> {
                    if (srcStack.isEmpty()) {
                        setCarried(ItemStack.EMPTY);
                    }
                }
                case MENU_SLOT -> {
                    Slot srcSlot = slots.get(sourceIndex);
                    if (srcStack.isEmpty()) {
                        srcSlot.setByPlayer(ItemStack.EMPTY);
                    } else {
                        srcSlot.setChanged();
                    }
                }
                case HOTBAR -> {
                    if (srcStack.isEmpty()) {
                        sp.getInventory().setItem(sourceIndex, ItemStack.EMPTY);
                    }
                }
                case OFFHAND -> {
                    if (srcStack.isEmpty()) {
                        sp.getInventory().offhand.set(0, ItemStack.EMPTY);
                    }
                }
            }
        }
        syncFloppySlotFromBench();
        BuilderNetworkHandlers.sendBenchState(sp, be.bench());
        sendInsertStatus(sp, res);
        broadcastFullState();
    }

    void handleOverwriteResponse(ServerPlayer sp, int requestId, boolean confirmed) {
        PendingInsert pending = this.pendingInsert;
        this.pendingInsert = null;
        if (pending == null || pending.requestId() != requestId || !confirmed) {
            return;
        }
        CarriageAssemblyBenchBlockEntity be = resolveBenchEntity(sp);
        if (be == null || be.bench().slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            broadcastFullState();
            return;
        }
        ItemStack liveStack = switch (pending.source()) {
            case CARRIED -> getCarried();
            case MENU_SLOT -> (pending.sourceIndex() >= 1 && pending.sourceIndex() < slots.size())
                    ? slots.get(pending.sourceIndex()).getItem()
                    : ItemStack.EMPTY;
            case HOTBAR -> (pending.sourceIndex() >= 0 && pending.sourceIndex() < 9)
                    ? sp.getInventory().getItem(pending.sourceIndex())
                    : ItemStack.EMPTY;
            case OFFHAND -> sp.getInventory().offhand.get(0);
        };
        if (liveStack.isEmpty() || !isHarmonyFloppy(liveStack)
                || !ItemStack.isSameItemSameComponents(liveStack, pending.expectedSnapshot())) {
            broadcastFullState();
            return;
        }
        tryInsertFromSource(sp, be, pending.source(), pending.sourceIndex(), liveStack, true);
    }

    @Override
    public void removed(Player player) {
        this.pendingInsert = null;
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
