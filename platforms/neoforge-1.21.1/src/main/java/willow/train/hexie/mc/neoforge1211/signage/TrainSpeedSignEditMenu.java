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
 * Container-validated menu ({@code D3-16}) for editing a {@link TrainSpeedSignEntity}
 * on both static world blocks and moving carriages via {@link SignageProtocol}.
 */
public class TrainSpeedSignEditMenu extends BlockEntityEditMenu<TrainSpeedSignEntity> {
    public final BlockPos pos;
    public final TrainSpeedSignEntity blockEntity;
    public final SignDataModels.TrainSpeedSign initial;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            TrainSpeedSignEntity entity,
            SignDataModels.TrainSpeedSign initial) {}

    public TrainSpeedSignEditMenu(int id, Inventory inv, RegistryFriendlyByteBuf extraData) {
        this(id, parse(inv, extraData));
    }

    private TrainSpeedSignEditMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), TrainSpeedSignEntity.class);
        this.blockEntity = this.target;
        this.pos = targetPos();
        this.initial = parsed.initial();
    }

    public TrainSpeedSignEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(NeoForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), id, entity, TrainSpeedSignEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
        this.initial = fromEntity(this.blockEntity);
    }

    public TrainSpeedSignEditMenu(int id, Inventory inv, SignageProtocol.MovingTarget movingTarget,
                                  SignDataModels.TrainSpeedSign initial) {
        super(NeoForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), id,
                movingTarget, null, TrainSpeedSignEntity.class);
        this.blockEntity = null;
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = initial == null ? SignDataModels.TrainSpeedSign.DEFAULT : initial;
    }

    public static boolean openStatic(ServerPlayer player, TrainSpeedSignEntity entity) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        TrainSpeedSignEditMenu probe = new TrainSpeedSignEditMenu(0, player.getInventory(), entity);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        SignDataModels.TrainSpeedSign model = fromEntity(entity);
        byte[] encoded = SignageProtocol.encodeTrainSpeedSign(
                new SignageProtocol.TrainSpeedSignSubmit(0, targetRef, model));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new TrainSpeedSignEditMenu(id, inv, entity),
                entity.getDisplayName()),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.TrainSpeedSign initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.TrainSpeedSign safeInitial =
                initial == null ? SignDataModels.TrainSpeedSign.DEFAULT : initial;
        TrainSpeedSignEditMenu probe =
                new TrainSpeedSignEditMenu(0, player.getInventory(), movingTarget, safeInitial);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeTrainSpeedSign(
                new SignageProtocol.TrainSpeedSignSubmit(0, movingTarget, safeInitial));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new TrainSpeedSignEditMenu(id, inv, movingTarget, safeInitial),
                Component.empty()),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public SignDataModels.TrainSpeedSign initialState() {
        return initial;
    }

    public TrainSpeedSignEntity getTsse() {
        return target;
    }

    public void setTsse(TrainSpeedSignEntity entity) {
        this.target = entity;
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return PanelConversionCatalog.TRAIN_SPEED_BLOCK.equals(state.blockId());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.TrainSpeedSignSubmit decoded =
                    SignageProtocol.decodeTrainSpeedSign(sync.protocolPayload());
            TrainSpeedSignEntity entity = resolveClientEntity(inv, decoded.target(), TrainSpeedSignEntity.class);
            return new Parsed(decoded.target(), entity, decoded.toModel());
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        TrainSpeedSignEntity entity = resolveClientEntity(inv, st, TrainSpeedSignEntity.class);
        return new Parsed(st, entity, fromEntity(entity));
    }

    private static SignDataModels.TrainSpeedSign fromEntity(TrainSpeedSignEntity entity) {
        if (entity == null) return SignDataModels.TrainSpeedSign.DEFAULT;
        return new SignDataModels.TrainSpeedSign(
                entity.getContent().getString(),
                entity.getColor(),
                entity.getXOffset(),
                entity.getYOffset(),
                entity.isXRevert(),
                entity.isYRevert());
    }
}
