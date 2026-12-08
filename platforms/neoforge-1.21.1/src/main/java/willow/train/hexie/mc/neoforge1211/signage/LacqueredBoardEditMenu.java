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
 * Container-validated menu ({@code D3-16}) for editing a {@link LacqueredBoardEntity}
 * on both static world blocks and moving carriages via {@link SignageProtocol}.
 */
public class LacqueredBoardEditMenu extends BlockEntityEditMenu<LacqueredBoardEntity> {
    public final BlockPos pos;
    public final LacqueredBoardEntity blockEntity;
    public final SignDataModels.LacqueredBoard initial;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            LacqueredBoardEntity entity,
            SignDataModels.LacqueredBoard initial) {}

    public LacqueredBoardEditMenu(int id, Inventory inv, RegistryFriendlyByteBuf extraData) {
        this(id, parse(inv, extraData));
    }

    private LacqueredBoardEditMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.LAQUERED_BOARD_EDIT_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), LacqueredBoardEntity.class);
        this.blockEntity = this.target;
        this.pos = targetPos();
        this.initial = parsed.initial();
    }

    public LacqueredBoardEditMenu(int id, Inventory inv, BlockEntity entity) {
        super(NeoForgeSignageRegistries.LAQUERED_BOARD_EDIT_MENU.get(), id, entity, LacqueredBoardEntity.class);
        this.blockEntity = this.target;
        this.pos = this.blockEntity != null ? this.blockEntity.getBlockPos() : BlockPos.ZERO;
        this.initial = fromEntity(this.blockEntity);
    }

    public LacqueredBoardEditMenu(int id, Inventory inv, SignageProtocol.MovingTarget movingTarget,
                                  SignDataModels.LacqueredBoard initial) {
        super(NeoForgeSignageRegistries.LAQUERED_BOARD_EDIT_MENU.get(), id,
                movingTarget, null, LacqueredBoardEntity.class);
        this.blockEntity = null;
        this.pos = toBlockPos(movingTarget.cell());
        this.initial = initial == null ? SignDataModels.LacqueredBoard.DEFAULT : initial;
    }

    public static boolean openStatic(ServerPlayer player, LacqueredBoardEntity entity) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        LacqueredBoardEditMenu probe = new LacqueredBoardEditMenu(0, player.getInventory(), entity);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        SignDataModels.LacqueredBoard model = fromEntity(entity);
        byte[] encoded = SignageProtocol.encodeLacqueredBoard(
                new SignageProtocol.LacqueredBoardSubmit(0, targetRef, model));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new LacqueredBoardEditMenu(id, inv, entity),
                entity.getDisplayName()),
                buf -> writeProtocolSync(buf, targetRef, encoded));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.LacqueredBoard initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.LacqueredBoard safeInitial =
                initial == null ? SignDataModels.LacqueredBoard.DEFAULT : initial;
        LacqueredBoardEditMenu probe =
                new LacqueredBoardEditMenu(0, player.getInventory(), movingTarget, safeInitial);
        if (!probe.stillValid(player)) return false;
        byte[] encoded = SignageProtocol.encodeLacqueredBoard(
                new SignageProtocol.LacqueredBoardSubmit(0, movingTarget, safeInitial));
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new LacqueredBoardEditMenu(id, inv, movingTarget, safeInitial),
                Component.empty()),
                buf -> writeProtocolSync(buf, movingTarget, encoded));
        return true;
    }

    public SignDataModels.LacqueredBoard initialState() {
        return initial;
    }

    public LacqueredBoardEntity getLbe() {
        return target;
    }

    public void setLbe(LacqueredBoardEntity entity) {
        this.target = entity;
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return PanelConversionCatalog.LAQUERED_BOARD_BLOCK.equals(state.blockId());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        DecodedSync sync = readProtocolSync(buf);
        if (sync.hasProtocolPayload()) {
            SignageProtocol.LacqueredBoardSubmit decoded =
                    SignageProtocol.decodeLacqueredBoard(sync.protocolPayload());
            LacqueredBoardEntity entity = resolveClientEntity(inv, decoded.target(), LacqueredBoardEntity.class);
            return new Parsed(decoded.target(), entity, decoded.board());
        }
        SignageProtocol.StaticTarget st = staticTarget(sync.pos());
        LacqueredBoardEntity entity = resolveClientEntity(inv, st, LacqueredBoardEntity.class);
        return new Parsed(st, entity, fromEntity(entity));
    }

    private static SignDataModels.LacqueredBoard fromEntity(LacqueredBoardEntity entity) {
        if (entity == null) return SignDataModels.LacqueredBoard.DEFAULT;
        return SignDataModels.LacqueredBoard.ofMessages(
                entity.getBoardType(),
                entity.getMessageStrings(),
                entity.getBackGroundColor(),
                entity.getForGroundColor(),
                entity.getBeltForGroundColor(),
                entity.getXOffset());
    }
}
