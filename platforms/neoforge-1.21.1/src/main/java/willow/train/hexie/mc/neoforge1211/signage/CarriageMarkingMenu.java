package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;

/**
 * Unified container-validated menu ({@code D3-16}) for editing 3-field EMU and 5-field Series-25
 * markings on a {@link VehicleMarkingPartEntity} across both static world blocks and moving carriages.
 * Strictly requires a held {@link ColoredBrushItem}.
 */
public final class CarriageMarkingMenu extends BlockEntityEditMenu<VehicleMarkingPartEntity> {
    private static final Component TITLE = Component.translatable("gui.hexie.carriage_marking.title");

    public final BlockPos pos;
    public final String[] initialFields;
    public final String[] initialSeries25Fields;
    public final PanelMarkingStyle initialStyle;
    public final int initialColor;
    public final boolean initialLeft;

    private record Parsed(
            SignageProtocol.EditTarget editTarget,
            VehicleMarkingPartEntity entity,
            String[] emuFields,
            String[] series25Fields,
            PanelMarkingStyle style,
            int color,
            boolean left) {}

    public CarriageMarkingMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, parse(inv, buf));
    }

    private CarriageMarkingMenu(int id, Parsed parsed) {
        super(NeoForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), id,
                parsed.editTarget(), parsed.entity(), VehicleMarkingPartEntity.class);
        this.pos = targetPos();
        this.initialFields = parsed.emuFields().clone();
        this.initialSeries25Fields = parsed.series25Fields().clone();
        this.initialStyle = parsed.style();
        this.initialColor = parsed.color() & 0xFFFFFF;
        this.initialLeft = parsed.left();
    }

    public CarriageMarkingMenu(int id, Inventory inv, BlockEntity entity) {
        super(NeoForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), id, entity, VehicleMarkingPartEntity.class);
        this.pos = this.target != null ? this.target.getBlockPos() : BlockPos.ZERO;
        this.initialFields = this.target != null ? this.target.fields() : new String[]{"", "", ""};
        this.initialSeries25Fields = this.target != null ? this.target.series25Fields() : new String[]{"", "", "", "", ""};
        this.initialStyle = this.target != null ? this.target.markingStyle() : PanelMarkingStyle.EMU_3;
        this.initialColor = this.target != null ? this.target.markingColor() : SignTypography.EMU_DARK;
        this.initialLeft = this.target != null && this.target.descriptionLeft();
    }

    public CarriageMarkingMenu(int id, Inventory inv, SignageProtocol.MovingTarget movingTarget,
                               SignDataModels.VehicleMarkingData initial) {
        super(NeoForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), id,
                movingTarget, null, VehicleMarkingPartEntity.class);
        SignDataModels.VehicleMarkingData safe = initial == null ? SignDataModels.VehicleMarkingData.EMPTY : initial;
        this.pos = toBlockPos(movingTarget.cell());
        this.initialFields = safe.emuFieldsArray();
        this.initialSeries25Fields = safe.series25FieldsArray();
        this.initialStyle = safe.markingStyle();
        this.initialColor = safe.markingColorRgb();
        this.initialLeft = safe.descriptionLeft();
    }

    public static boolean openStatic(ServerPlayer player, VehicleMarkingPartEntity entity) {
        if (player == null || entity == null || entity.isRemoved()) return false;
        CarriageMarkingMenu probe = new CarriageMarkingMenu(0, player.getInventory(), entity);
        if (!probe.stillValid(player)) return false;
        SignageProtocol.StaticTarget targetRef = staticTarget(entity.getBlockPos());
        String[] emu = entity.fields();
        String[] s25 = entity.series25Fields();
        PanelMarkingStyle style = entity.markingStyle();
        int color = entity.markingColor();
        boolean left = entity.descriptionLeft();
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageMarkingMenu(id, inv, entity),
                TITLE),
                buf -> writeMarkingSync(buf, targetRef, emu, s25, style, color, left));
        return true;
    }

    public static boolean openMoving(ServerPlayer player, SignageProtocol.MovingTarget movingTarget,
                                     SignDataModels.VehicleMarkingData initial) {
        Objects.requireNonNull(movingTarget, "movingTarget");
        if (player == null) return false;
        SignDataModels.VehicleMarkingData safe = initial == null ? SignDataModels.VehicleMarkingData.EMPTY : initial;
        CarriageMarkingMenu probe = new CarriageMarkingMenu(0, player.getInventory(), movingTarget, safe);
        if (!probe.stillValid(player)) return false;
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CarriageMarkingMenu(id, inv, movingTarget, safe),
                TITLE),
                buf -> writeMarkingSync(buf, movingTarget, safe.emuFieldsArray(), safe.series25FieldsArray(),
                        safe.markingStyle(), safe.markingColorRgb(), safe.descriptionLeft()));
        return true;
    }

    private static void writeMarkingSync(RegistryFriendlyByteBuf buf, SignageProtocol.EditTarget targetRef,
                                         String[] emuFields, String[] s25Fields, PanelMarkingStyle style,
                                         int colorRgb, boolean left) {
        PanelMarkingStyle safeStyle = style == null ? PanelMarkingStyle.EMU_3 : style;
        byte[] emuBytes = SignageProtocol.encodeCarriageMarking(new SignageProtocol.CarriageMarkingSubmit(
                0, targetRef, PanelMarkingStyle.EMU_3, emuFields, colorRgb, left));
        byte[] s25Bytes = SignageProtocol.encodeCarriageMarking(new SignageProtocol.CarriageMarkingSubmit(
                0, targetRef, PanelMarkingStyle.SERIES_25, s25Fields, colorRgb, left));
        buf.writeBlockPos(toBlockPos(targetRef.cell()));
        buf.writeByteArray(emuBytes);
        buf.writeByteArray(s25Bytes);
        buf.writeByte(safeStyle.ordinal());
    }

    private static Parsed parse(Inventory inv, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        if (!buf.isReadable()) {
            SignageProtocol.StaticTarget st = staticTarget(pos);
            VehicleMarkingPartEntity entity = resolveClientEntity(inv, st, VehicleMarkingPartEntity.class);
            if (entity != null) {
                return new Parsed(st, entity, entity.fields(), entity.series25Fields(),
                        entity.markingStyle(), entity.markingColor(), entity.descriptionLeft());
            }
            return new Parsed(st, null, new String[]{"", "", ""}, new String[]{"", "", "", "", ""},
                    PanelMarkingStyle.EMU_3, SignTypography.EMU_DARK, false);
        }
        byte[] emuBytes = buf.readByteArray(SignageProtocol.MAX_PAYLOAD_BYTES);
        byte[] s25Bytes = buf.readByteArray(SignageProtocol.MAX_PAYLOAD_BYTES);
        int styleOrd = buf.readUnsignedByte();
        SignageProtocol.CarriageMarkingSubmit emu = SignageProtocol.decodeCarriageMarking(emuBytes);
        SignageProtocol.CarriageMarkingSubmit s25 = SignageProtocol.decodeCarriageMarking(s25Bytes);
        PanelMarkingStyle[] styles = PanelMarkingStyle.values();
        PanelMarkingStyle style = styleOrd < styles.length ? styles[styleOrd] : PanelMarkingStyle.EMU_3;
        VehicleMarkingPartEntity entity = resolveClientEntity(inv, emu.target(), VehicleMarkingPartEntity.class);
        return new Parsed(emu.target(), entity, emu.fields(), s25.fields(), style, emu.colorRgb(), emu.descLeft());
    }

    static boolean hasColoredBrush(Player player) {
        return player != null && (player.getMainHandItem().getItem() instanceof ColoredBrushItem
                || player.getOffhandItem().getItem() instanceof ColoredBrushItem);
    }

    @Override
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        if (state.isAir()) return false;
        BlockState mcState = resolveBlockState(state);
        return mcState.getBlock() instanceof VehicleMarkingSurface
                || state.payloadAs(SignageCellData.VehicleMarkingPanel.class).isPresent();
    }

    @Override
    protected boolean isMovingWithinReach(Player player, CarriageBlockSpace space, Cell cell, BlockStateData state) {
        BlockState mcState = resolveBlockState(state);
        if (mcState.getBlock() instanceof VehicleMarkingSurface surface) {
            Vec localEye = worldToCarriageLocal(space.worldPose(), player.getEyePosition());
            return surface.markingRenderBounds(mcState)
                    .move(toBlockPos(cell))
                    .inflate(6.0)
                    .contains(localEye.x(), localEye.y(), localEye.z());
        }
        return super.isMovingWithinReach(player, space, cell, state);
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || !player.mayBuild() || player.isSpectator() || !hasColoredBrush(player)) {
            return false;
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            return stillValidMoving(player, moving);
        }
        if (contentOnly()) {
            return super.stillValid(player);
        }
        if (!player.level().isLoaded(pos) || !player.level().mayInteract(player, pos)) {
            return false;
        }
        BlockEntity be = player.level().getBlockEntity(pos);
        BlockState state = player.level().getBlockState(pos);
        if (!(be instanceof VehicleMarkingSurface.VehicleMarkings) || !(state.getBlock() instanceof VehicleMarkingSurface surface)) {
            return false;
        }
        if (!surface.markingRoot(player.level(), pos, state).equals(pos)) return false;
        if (target != null && (be != target || target.isRemoved())) return false;
        return surface.markingRenderBounds(state).move(pos).inflate(6.0).contains(SableCompatHooks.logicalEye(player, pos));
    }
}
