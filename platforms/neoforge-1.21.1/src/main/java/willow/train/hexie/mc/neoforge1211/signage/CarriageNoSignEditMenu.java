package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageProtocol;

/**
 * Container-validated menu ({@code D3-16}) for editing a {@link CarriageNoSignEntity}
 * on both static world blocks and moving carriages via {@link SignageProtocol}.
 */
public class CarriageNoSignEditMenu extends BlockEntityEditMenu<CarriageNoSignEntity> {
    public final BlockPos pos;
    public final CarriageNoSignEntity blockEntity;
    public final SignDataModels.CarriageNoSign initial;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            CarriageNoSignEntity entity,
            SignDataModels.CarriageNoSign initial) {}

    public CarriageNoSignEditMenu(int id, Inventory inv, RegistryFriendlyByteBuf extraData) {
        this(id, parse(inv, extraData));
    }

    private CarriageNoSignEditMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), CarriageNoSignEntity.class);
        this.blockEntity = this.target;
        this.pos = targetPos();
        this.initial = parsed.initial();
    }

    public CarriageNoSignEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(NeoForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), id, entity, CarriageNoSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
        this.initial = fromEntity(this.blockEntity);
    }

    public CarriageNoSignEditMenu(int id, Inventory inv, SignageProtocol.MovingTarget movingTarget,
                                  SignDataModels.CarriageNoSign initial) {
        super(NeoForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), id,
                movingTarget, null, CarriageNoSignEntity.class);
        this.blockEntity = null;
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = initial == null ? SignDataModels.CarriageNoSign.DEFAULT : initial;
    }

    public static boolean openStatic(ServerPlayer player, CarriageNoSignEntity entity) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        CarriageNoSignEditMenu probe = new CarriageNoSignEditMenu(0, player.getInventory(), entity);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        SignDataModels.CarriageNoSign model = fromEntity(entity);
        byte[] encoded = SignageProtocol.encodeCarriageNoSign(
                new SignageProtocol.CarriageNoSignSubmit(0, targetRef, model.carriageNumber(), model.colorRgb(), model.leftSide()));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageNoSignEditMenu(id, inv, entity),
                entity.getDisplayName()),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.CarriageNoSign initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.CarriageNoSign safeInitial = initial == null ? SignDataModels.CarriageNoSign.DEFAULT : initial;
        CarriageNoSignEditMenu probe = new CarriageNoSignEditMenu(0, player.getInventory(), movingTarget, safeInitial);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeCarriageNoSign(new SignageProtocol.CarriageNoSignSubmit(
                0, movingTarget, safeInitial.carriageNumber(), safeInitial.colorRgb(), safeInitial.leftSide()));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageNoSignEditMenu(id, inv, movingTarget, safeInitial),
                Component.empty()),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public SignDataModels.CarriageNoSign initialState() {
        return initial;
    }

    public CarriageNoSignEntity getCtse() {
        return target;
    }

    public void setCtse(CarriageNoSignEntity entity) {
        this.target = entity;
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return PanelConversionCatalog.TRAIN_NO_BLOCK.equals(state.blockId());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.CarriageNoSignSubmit decoded =
                    SignageProtocol.decodeCarriageNoSign(sync.protocolPayload());
            CarriageNoSignEntity entity = resolveClientEntity(inv, decoded.target(), CarriageNoSignEntity.class);
            SignDataModels.CarriageNoSign model = new SignDataModels.CarriageNoSign(
                    decoded.message(), decoded.colorRgb(), decoded.left());
            return new Parsed(decoded.target(), entity, model);
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        CarriageNoSignEntity entity = resolveClientEntity(inv, st, CarriageNoSignEntity.class);
        return new Parsed(st, entity, fromEntity(entity));
    }

    private static SignDataModels.CarriageNoSign fromEntity(CarriageNoSignEntity entity) {
        if (entity == null) return SignDataModels.CarriageNoSign.DEFAULT;
        return new SignDataModels.CarriageNoSign(
                entity.getMessage().getString(), entity.getColor(), entity.isLeftSide());
    }
}
