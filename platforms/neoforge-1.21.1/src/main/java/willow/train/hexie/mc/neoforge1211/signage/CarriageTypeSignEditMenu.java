package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageProtocol;

/**
 * Container-validated menu ({@code D3-16}) for editing a {@link CarriageTypeSignEntity}
 * on both static world blocks and moving carriages via {@link SignageProtocol}.
 */
public class CarriageTypeSignEditMenu extends BlockEntityEditMenu<CarriageTypeSignEntity> {
    public final BlockPos pos;
    public final CarriageTypeSignEntity blockEntity;
    public final SignDataModels.CarriageTypeSign initial;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            CarriageTypeSignEntity entity,
            SignDataModels.CarriageTypeSign initial) {}

    public CarriageTypeSignEditMenu(int id, Inventory inv, RegistryFriendlyByteBuf extraData) {
        this(id, parse(inv, extraData));
    }

    private CarriageTypeSignEditMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.CARRIAGE_TYPE_SIGN_EDIT_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), CarriageTypeSignEntity.class);
        this.blockEntity = this.target;
        this.pos = targetPos();
        this.initial = parsed.initial();
    }

    public CarriageTypeSignEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(NeoForgeSignageRegistries.CARRIAGE_TYPE_SIGN_EDIT_MENU.get(), id, entity, CarriageTypeSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
        this.initial = fromEntity(this.blockEntity);
    }

    public CarriageTypeSignEditMenu(int id, Inventory inv, SignageProtocol.MovingTarget movingTarget,
                                    SignDataModels.CarriageTypeSign initial) {
        super(NeoForgeSignageRegistries.CARRIAGE_TYPE_SIGN_EDIT_MENU.get(), id,
                movingTarget, null, CarriageTypeSignEntity.class);
        this.blockEntity = null;
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = initial == null ? SignDataModels.CarriageTypeSign.DEFAULT : initial;
    }

    public static boolean openStatic(ServerPlayer player, CarriageTypeSignEntity entity) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        CarriageTypeSignEditMenu probe = new CarriageTypeSignEditMenu(0, player.getInventory(), entity);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        SignDataModels.CarriageTypeSign model = fromEntity(entity);
        byte[] encoded = SignageProtocol.encodeCarriageTypeSign(
                new SignageProtocol.CarriageTypeSignSubmit(0, targetRef, model.toFields(), model.colorRgb()));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageTypeSignEditMenu(id, inv, entity),
                entity.getDisplayName()),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.CarriageTypeSign initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.CarriageTypeSign safeInitial =
                initial == null ? SignDataModels.CarriageTypeSign.DEFAULT : initial;
        CarriageTypeSignEditMenu probe =
                new CarriageTypeSignEditMenu(0, player.getInventory(), movingTarget, safeInitial);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeCarriageTypeSign(new SignageProtocol.CarriageTypeSignSubmit(
                0, movingTarget, safeInitial.toFields(), safeInitial.colorRgb()));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageTypeSignEditMenu(id, inv, movingTarget, safeInitial),
                Component.empty()),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public SignDataModels.CarriageTypeSign initialState() {
        return initial;
    }

    public CarriageTypeSignEntity getCtse() {
        return target;
    }

    public CarriageTypeSignEditMenu setCtse(CarriageTypeSignEntity entity) {
        this.target = entity;
        return this;
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return PanelConversionCatalog.TRAIN_BOTTOM_PANEL_BLOCK.equals(state.blockId());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.CarriageTypeSignSubmit decoded =
                    SignageProtocol.decodeCarriageTypeSign(sync.protocolPayload());
            CarriageTypeSignEntity entity = resolveClientEntity(inv, decoded.target(), CarriageTypeSignEntity.class);
            boolean mirrored = entity != null && isMirrored(entity.getBlockState());
            SignDataModels.CarriageTypeSign model =
                    SignDataModels.CarriageTypeSign.fromFields(decoded.fields(), decoded.colorRgb(), mirrored);
            return new Parsed(decoded.target(), entity, model);
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        CarriageTypeSignEntity entity = resolveClientEntity(inv, st, CarriageTypeSignEntity.class);
        return new Parsed(st, entity, fromEntity(entity));
    }

    private static boolean isMirrored(BlockState state) {
        return state != null && state.hasProperty(TrainPanelBlock.MIRROR) && state.getValue(TrainPanelBlock.MIRROR);
    }

    private static SignDataModels.CarriageTypeSign fromEntity(CarriageTypeSignEntity entity) {
        if (entity == null) return SignDataModels.CarriageTypeSign.DEFAULT;
        return SignDataModels.CarriageTypeSign.fromFields(
                entity.getMessageStrings(), entity.getColor(), isMirrored(entity.getBlockState()));
    }
}
