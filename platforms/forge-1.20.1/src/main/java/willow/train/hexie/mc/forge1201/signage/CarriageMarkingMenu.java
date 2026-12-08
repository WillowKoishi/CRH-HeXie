package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.mc.forge1201.base.BlockEntityEditMenu;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignTypography;

/** Unified menu for editing 3-field EMU and 5-field Series-25 markings on a {@link VehicleMarkingPartEntity}. */
public final class CarriageMarkingMenu extends BlockEntityEditMenu<VehicleMarkingPartEntity> {
    public final BlockPos pos;
    public final String[] initialFields;
    public final String[] initialSeries25Fields;
    public final PanelMarkingStyle initialStyle;
    public final int initialColor;
    public final boolean initialLeft;

    public CarriageMarkingMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        super(ForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), id, inv, buf, VehicleMarkingPartEntity.class);
        this.pos = this.target != null ? this.target.getBlockPos() : BlockPos.ZERO;
        this.initialFields = this.target != null ? this.target.fields() : new String[]{"", "", ""};
        this.initialSeries25Fields = this.target != null ? this.target.series25Fields() : new String[]{"", "", "", "", ""};
        this.initialStyle = this.target != null ? this.target.markingStyle() : PanelMarkingStyle.EMU_3;
        this.initialColor = this.target != null ? this.target.markingColor() : SignTypography.EMU_DARK;
        this.initialLeft = this.target != null && this.target.descriptionLeft();
    }

    public CarriageMarkingMenu(int id, Inventory inv, BlockEntity entity) {
        super(ForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), id, entity, VehicleMarkingPartEntity.class);
        this.pos = this.target != null ? this.target.getBlockPos() : BlockPos.ZERO;
        this.initialFields = this.target != null ? this.target.fields() : new String[]{"", "", ""};
        this.initialSeries25Fields = this.target != null ? this.target.series25Fields() : new String[]{"", "", "", "", ""};
        this.initialStyle = this.target != null ? this.target.markingStyle() : PanelMarkingStyle.EMU_3;
        this.initialColor = this.target != null ? this.target.markingColor() : SignTypography.EMU_DARK;
        this.initialLeft = this.target != null && this.target.descriptionLeft();
    }
}
