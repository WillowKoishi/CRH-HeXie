package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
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
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;

/**
 * Container-validated menu ({@code D3-16}) for editing the CRH2A EMU nose/head number plate
 * across both static world blocks and moving carriages via {@link SignageProtocol}.
 *
 * <p>Strictly enforces held {@link ColoredBrushItem} (zero bare-hand or white-brush editing) and
 * measures reach against the full 9-block CRH2A nose shell via {@link PackHeadGeometryCatalog}.
 */
public final class HeadNumberMenu extends BlockEntityEditMenu<BlockEntity> {
    public static final DeferredHolder<MenuType<?>, MenuType<HeadNumberMenu>> MENU_TYPE =
            DeferredHolder.create(Registries.MENU,
                    ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "head_number"));
    public static final DeferredHolder<MenuType<?>, MenuType<HeadNumberMenu>> TYPE = MENU_TYPE;

    private static final Component TITLE = Component.translatable("gui.hexie.head_number.title");

    public final BlockPos pos;
    public final String initialNumber;

    private record Parsed(SignageProtocol.EditTarget editTarget, BlockEntity entity, String initialNumber) {}

    public HeadNumberMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, parse(inventory, buf));
    }

    private HeadNumberMenu(int id, Parsed parsed) {
        super(MENU_TYPE.get(), id, parsed.editTarget(), parsed.entity(), BlockEntity.class);
        this.pos = targetPos();
        this.initialNumber = SignTypography.clean(parsed.initialNumber(), SignTypography.MAX_HEAD_NUMBER);
    }

    public HeadNumberMenu(int id, Inventory inventory, BlockEntity target, String initialNumber) {
        super(MENU_TYPE.get(), id, target, BlockEntity.class);
        this.pos = target != null ? target.getBlockPos().immutable() : BlockPos.ZERO;
        this.initialNumber = SignTypography.clean(initialNumber, SignTypography.MAX_HEAD_NUMBER);
    }

    public HeadNumberMenu(int id, Inventory inventory, SignageProtocol.MovingTarget movingTarget,
                          String initialNumber) {
        super(MENU_TYPE.get(), id, movingTarget, null, BlockEntity.class);
        this.pos = toBlockPos(movingTarget.cell());
        this.initialNumber = SignTypography.clean(initialNumber, SignTypography.MAX_HEAD_NUMBER);
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity headEntity, String initialNumber) {
        if (player == null || headEntity == null || headEntity.isRemoved()) return false;
        String clean = SignTypography.clean(initialNumber, SignTypography.MAX_HEAD_NUMBER);
        HeadNumberMenu probe = new HeadNumberMenu(0, player.getInventory(), headEntity, clean);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(headEntity.getBlockPos());
        byte[] encoded = SignageProtocol.encodeHeadNumber(
                new SignageProtocol.HeadNumberSubmit(0, targetRef, clean));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new HeadNumberMenu(id, inv, headEntity, clean),
                TITLE),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     String initialNumber) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        String clean = SignTypography.clean(initialNumber, SignTypography.MAX_HEAD_NUMBER);
        HeadNumberMenu probe = new HeadNumberMenu(0, player.getInventory(), movingTarget, clean);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeHeadNumber(
                new SignageProtocol.HeadNumberSubmit(0, movingTarget, clean));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new HeadNumberMenu(id, inv, movingTarget, clean),
                TITLE),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public static boolean isCrh2aHeadBlockId(BlockId id) {
        return SignageToolService.BLOCK_CRH2A_HEAD.equals(id);
    }

    public static boolean isCrh2aHeadBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return rl != null && isCrh2aHeadBlockId(new BlockId(rl.getNamespace(), rl.getPath()));
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return !state.isAir() && isCrh2aHeadBlockId(state.blockId());
    }

    @Override
    protected boolean isMovingWithinReach(Player player, CarriageBlockSpace space, Cell cell, BlockStateData state) {
        Face facing = resolveHorizontalFace(state);
        AABB bounds = translateBounds(
                PackHeadGeometryCatalog.headRenderBounds(PackHeadGeometryCatalog.HeadShellKind.CRH2A_HEAD, facing),
                cell.x(), cell.y(), cell.z());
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
        Level level = player.level();
        if (!level.isLoaded(pos) || !level.mayInteract(player, pos)) {
            return false;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || be.isRemoved() || (target != null && (be != target || target.isRemoved()))) {
            return false;
        }
        BlockState state = be.getBlockState();
        if (!isCrh2aHeadBlock(state)) {
            return false;
        }
        // The root sits at the rear of the nine-block nose shell; measure reach to the full shell.
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
        AABB worldBounds = translateBounds(
                PackHeadGeometryCatalog.headRenderBounds(
                        PackHeadGeometryCatalog.HeadShellKind.CRH2A_HEAD, NeoForgeLevelBlockSpace.toFace(facing)),
                pos.getX(), pos.getY(), pos.getZ());
        Vec3 eye = SableCompatHooks.logicalEye(player, pos);
        return distanceSqToAabb(new Vec(eye.x, eye.y, eye.z), worldBounds) <= DEFAULT_REACH_SQR;
    }

    private static AABB translateBounds(AABB bounds, int dx, int dy, int dz) {
        return new AABB(
                bounds.minX() + dx, bounds.minY() + dy, bounds.minZ() + dz,
                bounds.maxX() + dx, bounds.maxY() + dy, bounds.maxZ() + dz);
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.HeadNumberSubmit decoded =
                    SignageProtocol.decodeHeadNumber(sync.protocolPayload());
            BlockEntity entity = resolveClientEntity(inv, decoded.target(), BlockEntity.class);
            return new Parsed(decoded.target(), entity, decoded.headNumber());
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        BlockEntity entity = resolveClientEntity(inv, st, BlockEntity.class);
        return new Parsed(st, entity, "");
    }
}
