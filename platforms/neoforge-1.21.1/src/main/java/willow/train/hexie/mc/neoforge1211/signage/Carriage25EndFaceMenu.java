package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.registries.DeferredHolder;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;

/**
 * Container-validated menu ({@code D3-16}) for editing 25G DC600V end-face basic parameters,
 * A1–A5 overhaul record, and railway emblem RGB tint across both static world blocks and
 * moving carriages via {@link SignageProtocol}.
 *
 * <p>Strictly enforces held {@link ColoredBrushItem} (zero bare-hand or white-brush editing).
 */
public final class Carriage25EndFaceMenu extends BlockEntityEditMenu<BlockEntity> {
    public static final DeferredHolder<MenuType<?>, MenuType<Carriage25EndFaceMenu>> MENU_TYPE =
            DeferredHolder.create(Registries.MENU,
                    ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "carriage25g_endface_markings"));
    public static final DeferredHolder<MenuType<?>, MenuType<Carriage25EndFaceMenu>> TYPE = MENU_TYPE;

    private static final Component TITLE = Component.translatable("gui.hexie.carriage25g_endface.title");

    public final BlockPos pos;
    public final SignDataModels.EndFace25gMarkings initial;
    private final Predicate<Player> validCheck;
    private final BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            BlockEntity entity,
            SignDataModels.EndFace25gMarkings markings) {}

    public Carriage25EndFaceMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, parse(inventory, buf));
    }

    private Carriage25EndFaceMenu(int id, Parsed parsed) {
        super(MENU_TYPE.get(), id, parsed.editTarget(), parsed.entity(), BlockEntity.class);
        this.pos = targetPos();
        this.initial = parsed.markings() == null ? SignDataModels.EndFace25gMarkings.DEFAULT : parsed.markings();
        this.validCheck = null;
        this.applyCallback = null;
    }

    public Carriage25EndFaceMenu(int id, Inventory inventory, BlockEntity endFaceEntity,
                                 SignDataModels.EndFace25gMarkings initial,
                                 BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback) {
        super(MENU_TYPE.get(), id, endFaceEntity, BlockEntity.class);
        this.pos = endFaceEntity != null ? endFaceEntity.getBlockPos().immutable() : BlockPos.ZERO;
        this.initial = initial == null ? SignDataModels.EndFace25gMarkings.DEFAULT : initial;
        this.validCheck = null;
        this.applyCallback = applyCallback;
    }

    public Carriage25EndFaceMenu(int id, Inventory inventory, SignageProtocol.MovingTarget movingTarget,
                                 SignDataModels.EndFace25gMarkings initial,
                                 BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback) {
        super(MENU_TYPE.get(), id, movingTarget, null, BlockEntity.class);
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = initial == null ? SignDataModels.EndFace25gMarkings.DEFAULT : initial;
        this.validCheck = null;
        this.applyCallback = applyCallback;
    }

    public Carriage25EndFaceMenu(int id, SignageProtocol.EditTarget targetRef, BlockEntity entity,
                                 SignDataModels.EndFace25gMarkings initial,
                                 Predicate<Player> validCheck,
                                 BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback) {
        super(MENU_TYPE.get(), id, targetRef, entity, BlockEntity.class);
        this.pos = targetPos();
        this.initial = initial == null ? SignDataModels.EndFace25gMarkings.DEFAULT : initial;
        this.validCheck = validCheck;
        this.applyCallback = applyCallback;
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity endFaceEntity,
                                     SignDataModels.EndFace25gMarkings initial) {
        return openStatic(player, endFaceEntity, initial, null);
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity endFaceEntity,
                                     SignDataModels.EndFace25gMarkings initial,
                                     BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback) {
        if (player == null || endFaceEntity == null || endFaceEntity.isRemoved()) return false;
        SignDataModels.EndFace25gMarkings safe =
                initial == null ? SignDataModels.EndFace25gMarkings.DEFAULT : initial;
        Carriage25EndFaceMenu probe =
                new Carriage25EndFaceMenu(0, player.getInventory(), endFaceEntity, safe, applyCallback);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(endFaceEntity.getBlockPos());
        byte[] encoded = SignageProtocol.encodeEndFace25g(
                new SignageProtocol.EndFace25gSubmit(0, targetRef, safe));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new Carriage25EndFaceMenu(id, inv, endFaceEntity, safe, applyCallback),
                TITLE),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.EndFace25gMarkings initial) {
        return openMoving(player, movingTarget, initial, null);
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.EndFace25gMarkings initial,
                                     BiConsumer<ServerPlayer, SignDataModels.EndFace25gMarkings> applyCallback) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.EndFace25gMarkings safe =
                initial == null ? SignDataModels.EndFace25gMarkings.DEFAULT : initial;
        Carriage25EndFaceMenu probe =
                new Carriage25EndFaceMenu(0, player.getInventory(), movingTarget, safe, applyCallback);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeEndFace25g(
                new SignageProtocol.EndFace25gSubmit(0, movingTarget, safe));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new Carriage25EndFaceMenu(id, inv, movingTarget, safe, applyCallback),
                TITLE),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public static boolean isCarriage25gEndFaceBlockId(BlockId id) {
        return SignageToolService.BLOCK_CARRIAGE25G_ENDFACE.equals(id);
    }

    public static boolean isCarriage25gEndFaceBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return rl != null && isCarriage25gEndFaceBlockId(new BlockId(rl.getNamespace(), rl.getPath()));
    }

    public SignDataModels.EndFace25gMarkings initialState() {
        return initial;
    }

    public boolean applyMarkings(ServerPlayer player, SignDataModels.EndFace25gMarkings markings) {
        if (!stillValid(player) || markings == null) {
            return false;
        }
        if (applyCallback != null) {
            applyCallback.accept(player, markings);
            return true;
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            Optional<CarriageBlockSpace> spaceOpt = resolveMovingSpace(player, moving);
            if (spaceOpt.isEmpty()) return false;
            CarriageBlockSpace space = spaceOpt.get();
            long baseRev = space.revision();
            SignageToolService service = new SignageToolService();
            boolean changed = service.applyEndFace25g(
                    space, moving.cell(), new SignageProtocol.EndFace25gSubmit(containerId, moving, markings));
            if (changed) {
                List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
                if (!changes.isEmpty()) {
                    NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                            moving.carriageId(), baseRev, space.revision(), changes);
                }
            }
            return changed;
        }
        return false;
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return !state.isAir() && isCarriage25gEndFaceBlockId(state.blockId());
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || !player.mayBuild() || player.isSpectator()
                || !CarriageMarkingMenu.hasColoredBrush(player)) {
            return false;
        }
        if (validCheck != null) {
            return validCheck.test(player);
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            return stillValidMoving(player, moving);
        }
        if (contentOnly()) {
            return super.stillValid(player);
        }
        if (!stillValidStatic(player)) {
            return false;
        }
        BlockEntity be = editTarget();
        return be != null && isCarriage25gEndFaceBlock(be.getBlockState());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.EndFace25gSubmit decoded =
                    SignageProtocol.decodeEndFace25g(sync.protocolPayload());
            BlockEntity entity = resolveClientEntity(inv, decoded.target(), BlockEntity.class);
            return new Parsed(decoded.target(), entity, decoded.markings());
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        BlockEntity entity = resolveClientEntity(inv, st, BlockEntity.class);
        return new Parsed(st, entity, SignDataModels.EndFace25gMarkings.DEFAULT);
    }
}
