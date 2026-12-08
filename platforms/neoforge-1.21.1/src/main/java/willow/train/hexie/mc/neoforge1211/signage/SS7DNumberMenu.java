package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Objects;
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
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;

/**
 * Container-validated menu ({@code D3-16}) for editing SS7D locomotive number plates,
 * bureau/depot stencil, and I/II cab-end mark across both static world blocks and moving carriages
 * via {@link SignageProtocol}.
 *
 * <p>Strictly enforces held {@link ColoredBrushItem} (zero bare-hand or white-brush editing).
 */
public final class SS7DNumberMenu extends BlockEntityEditMenu<BlockEntity> {
    public static final DeferredHolder<MenuType<?>, MenuType<SS7DNumberMenu>> MENU_TYPE =
            DeferredHolder.create(Registries.MENU,
                    ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "ss7d_number"));
    public static final DeferredHolder<MenuType<?>, MenuType<SS7DNumberMenu>> TYPE = MENU_TYPE;

    private static final Component TITLE = Component.translatable("gui.hexie.ss7d_head_number");

    public final BlockPos pos;
    public final SignDataModels.Ss7dNumberPlate initial;
    public final String initialDigits;
    public final String initialBureau;
    public final String initialDepot;
    public final boolean initialDepotVisible;
    public final boolean initialSecondEnd;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            BlockEntity entity,
            SignDataModels.Ss7dNumberPlate plate) {}

    public SS7DNumberMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, parse(inventory, buf));
    }

    private SS7DNumberMenu(int id, Parsed parsed) {
        super(MENU_TYPE.get(), id, parsed.editTarget(), parsed.entity(), BlockEntity.class);
        SignDataModels.Ss7dNumberPlate plate =
                parsed.plate() == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : parsed.plate();
        this.pos = targetPos();
        this.initial = plate;
        this.initialDigits = plate.digits();
        this.initialBureau = plate.bureau();
        this.initialDepot = plate.depot();
        this.initialDepotVisible = plate.depotVisible();
        this.initialSecondEnd = plate.secondEnd();
    }

    public SS7DNumberMenu(int id, Inventory inventory, BlockEntity head,
                          SignDataModels.Ss7dNumberPlate initial) {
        super(MENU_TYPE.get(), id, head, BlockEntity.class);
        SignDataModels.Ss7dNumberPlate plate =
                initial == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : initial;
        this.pos = head != null ? head.getBlockPos().immutable() : BlockPos.ZERO;
        this.initial = plate;
        this.initialDigits = plate.digits();
        this.initialBureau = plate.bureau();
        this.initialDepot = plate.depot();
        this.initialDepotVisible = plate.depotVisible();
        this.initialSecondEnd = plate.secondEnd();
    }

    public SS7DNumberMenu(int id, Inventory inventory, SignageProtocol.MovingTarget movingTarget,
                          SignDataModels.Ss7dNumberPlate initial) {
        super(MENU_TYPE.get(), id, movingTarget, null, BlockEntity.class);
        SignDataModels.Ss7dNumberPlate plate =
                initial == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : initial;
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = plate;
        this.initialDigits = plate.digits();
        this.initialBureau = plate.bureau();
        this.initialDepot = plate.depot();
        this.initialDepotVisible = plate.depotVisible();
        this.initialSecondEnd = plate.secondEnd();
    }

    public static boolean openWorld(ServerPlayer player, BlockEntity head,
                                    SignDataModels.Ss7dNumberPlate initial) {
        return openStatic(player, head, initial);
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity head,
                                     SignDataModels.Ss7dNumberPlate initial) {
        if (player == null || head == null || head.isRemoved()) return false;
        SignDataModels.Ss7dNumberPlate safe =
                initial == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : initial;
        SS7DNumberMenu probe = new SS7DNumberMenu(0, player.getInventory(), head, safe);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(head.getBlockPos());
        byte[] encoded = SignageProtocol.encodeSs7dNumber(
                new SignageProtocol.Ss7dNumberSubmit(0, targetRef, safe));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new SS7DNumberMenu(id, inv, head, safe),
                TITLE),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.Ss7dNumberPlate initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.Ss7dNumberPlate safe =
                initial == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : initial;
        SS7DNumberMenu probe = new SS7DNumberMenu(0, player.getInventory(), movingTarget, safe);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeSs7dNumber(
                new SignageProtocol.Ss7dNumberSubmit(0, movingTarget, safe));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new SS7DNumberMenu(id, inv, movingTarget, safe),
                TITLE),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public static boolean isSs7dHeadBlockId(BlockId id) {
        return SignageToolService.BLOCK_SS7D_HEAD.equals(id);
    }

    public static boolean isSs7dHeadBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return rl != null && isSs7dHeadBlockId(new BlockId(rl.getNamespace(), rl.getPath()));
    }

    public SignDataModels.Ss7dNumberPlate initialState() { return initial; }

    public String initialDigits() { return initialDigits; }

    public String initialBureau() { return initialBureau; }

    public String initialDepot() { return initialDepot; }

    public boolean initialDepotVisible() { return initialDepotVisible; }

    public boolean initialSecondEnd() { return initialSecondEnd; }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return !state.isAir() && isSs7dHeadBlockId(state.blockId());
    }

    @Override
    protected boolean isMovingWithinReach(Player player, CarriageBlockSpace space, Cell cell, BlockStateData state) {
        Face facing = resolveHorizontalFace(state);
        AABB local = PackHeadGeometryCatalog.headRenderBounds(
                PackHeadGeometryCatalog.HeadShellKind.SS7D_HEAD, facing);
        AABB bounds = new AABB(
                local.minX() + cell.x(), local.minY() + cell.y(), local.minZ() + cell.z(),
                local.maxX() + cell.x(), local.maxY() + cell.y(), local.maxZ() + cell.z());
        Vec localEye = worldToCarriageLocal(space.worldPose(), player.getEyePosition());
        return distanceSqToAabb(localEye, bounds) <= DEFAULT_REACH_SQR;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || !player.mayBuild() || player.isSpectator()
                || !CarriageMarkingMenu.hasColoredBrush(player)) {
            return false;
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
        return be != null && isSs7dHeadBlock(be.getBlockState());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.Ss7dNumberSubmit decoded =
                    SignageProtocol.decodeSs7dNumber(sync.protocolPayload());
            BlockEntity entity = resolveClientEntity(inv, decoded.target(), BlockEntity.class);
            return new Parsed(decoded.target(), entity, decoded.plate());
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        BlockEntity entity = resolveClientEntity(inv, st, BlockEntity.class);
        return new Parsed(st, entity, SignDataModels.Ss7dNumberPlate.DEFAULT);
    }
}
