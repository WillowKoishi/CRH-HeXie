package willow.train.hexie.mc.neoforge1211.builder;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;

/**
 * MC 1.21.1 container menu for the Carriage Assembly Bench (造车台) parameter &amp; packing UI.
 * Strictly owns bench-local bounds, floor height ({@code 10..30}, default {@code 24}), carriage title,
 * and pack/eject actions with ZERO Harmony Wrench coupling (Negative Ban #4).
 */
public final class AssemblyBenchMenu extends AbstractContainerMenu {
    private static final int MAX_TITLE_LENGTH = 64;

    private final BlockPos benchPos;
    private ContainerLevelAccess access;
    private final String initialTitle;
    private final int initialFloorHeight;
    private final int initialWidthX;
    private final int initialHeightY;
    private final int initialLengthZ;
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
        this.initialSlotState = buf.readEnum(CarriageAssemblyBench.SlotState.class);
        this.initialConflictCount = Math.max(0, buf.readVarInt());
    }

    public AssemblyBenchMenu(int containerId, BlockPos benchPos, CarriageAssemblyBench bench) {
        this(containerId, benchPos, bench, null);
    }

    public AssemblyBenchMenu(int containerId, BlockPos benchPos, CarriageAssemblyBench bench,
                             ContainerLevelAccess access) {
        super(NeoForgeBuilderRegistries.ASSEMBLY_BENCH_MENU.get(), containerId);
        this.benchPos = Objects.requireNonNull(benchPos, "benchPos").immutable();
        this.access = access;
        Objects.requireNonNull(bench, "bench");
        this.initialTitle = clampTitle(bench.carriageTitle());
        this.initialFloorHeight = bench.floorHeight();
        this.initialWidthX = bench.widthX();
        this.initialHeightY = bench.heightY();
        this.initialLengthZ = bench.lengthZ();
        this.initialSlotState = bench.slotState();
        this.initialConflictCount = bench.lastConflicts().size();
    }

    public static void writeOpenData(FriendlyByteBuf buf, BlockPos pos, CarriageAssemblyBench bench) {
        buf.writeBlockPos(pos);
        buf.writeUtf(clampTitle(bench.carriageTitle()), MAX_TITLE_LENGTH);
        buf.writeVarInt(bench.floorHeight());
        buf.writeVarInt(bench.widthX());
        buf.writeVarInt(bench.heightY());
        buf.writeVarInt(bench.lengthZ());
        buf.writeEnum(bench.slotState());
        buf.writeVarInt(bench.lastConflicts().size());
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
    public int initialFloorHeight() { return initialFloorHeight; }
    public int initialWidthX() { return initialWidthX; }
    public int initialHeightY() { return initialHeightY; }
    public int initialLengthZ() { return initialLengthZ; }
    public CarriageAssemblyBench.SlotState initialSlotState() { return initialSlotState; }
    public int initialConflictCount() { return initialConflictCount; }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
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
