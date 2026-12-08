package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import willow.train.hexie.signage.PanelDisplayLayout;

/**
 * Minecraft blockstate wrapper for `:core` {@link PanelDisplayLayout}.
 * Both removable electronic display components share the panel root and one left/right layout.
 */
public enum PanelDisplayMount implements StringRepresentable {
    NONE(PanelDisplayLayout.NONE),
    NUMBER_LEFT(PanelDisplayLayout.NUMBER_LEFT),
    NUMBER_RIGHT(PanelDisplayLayout.NUMBER_RIGHT),
    SIGN_LEFT(PanelDisplayLayout.SIGN_LEFT),
    SIGN_RIGHT(PanelDisplayLayout.SIGN_RIGHT),
    NUMBER_LEFT_SIGN_RIGHT(PanelDisplayLayout.NUMBER_LEFT_SIGN_RIGHT),
    SIGN_LEFT_NUMBER_RIGHT(PanelDisplayLayout.SIGN_LEFT_NUMBER_RIGHT);

    public static final EnumProperty<PanelDisplayMount> PROPERTY =
            EnumProperty.create("displays", PanelDisplayMount.class);

    private final PanelDisplayLayout core;

    PanelDisplayMount(PanelDisplayLayout core) {
        this.core = core;
    }

    public PanelDisplayLayout core() {
        return core;
    }

    @Override
    public String getSerializedName() {
        return core.serializedName();
    }

    public boolean hasNumber() {
        return core.hasNumber();
    }

    public boolean hasSign() {
        return core.hasSign();
    }

    public boolean numberLeft() {
        return core.numberLeft();
    }

    public PanelDisplayMount add(boolean number) {
        return of(core.add(number));
    }

    public PanelDisplayMount remove(boolean number) {
        return of(core.remove(number));
    }

    public PanelDisplayMount swap() {
        return of(core.swap());
    }

    public static PanelDisplayMount of(PanelDisplayLayout layout) {
        if (layout == null) return NONE;
        return valueOf(layout.name());
    }

    public static PanelDisplayMount get(BlockState state) {
        return state.hasProperty(PROPERTY) ? state.getValue(PROPERTY) : NONE;
    }
}
