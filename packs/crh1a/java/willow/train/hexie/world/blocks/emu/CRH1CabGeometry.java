package willow.train.hexie.world.blocks.emu;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.api.interaction.ControlSurface;
import willow.train.hexie.world.blockinteract.CRH1CabDoorButton;
import willow.train.hexie.world.blockinteract.EmuBlockInteract;

/** Authored desk and handle geometry; all coordinates are relative to a north-facing block. */
public final class CRH1CabGeometry {
    private record Mesh(float[] pivot, float[][][] faces) {}
    private record Geometry(float[][][] body, CRH1CabGeometry.Mesh handle, float[] button) {}
    private static final ControlSurface SURFACE = load();
    private CRH1CabGeometry() {}
    public static ControlSurface surface() { return SURFACE; }

    private static ControlSurface load() {
        try (var in = CRH1CabGeometry.class.getResourceAsStream("/data/hexie/crh1a_driving_console_geometry.json");
             var reader = new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8)) {
            var geometry = new Gson().fromJson(reader, CRH1CabGeometry.Geometry.class);
            var handle = geometry.handle;
            var handlePart = new ControlSurface.Part(HexieBridges.cabControl().crh1CabHandle().instance(), model("handle"), ControlSurface.mesh(handle.faces),
                    (controls, animation) -> {
                        double position = animation.travel(HexieBridges.cabControl().crh1CabHandle().instance(), HexieBridges.cabControl().crh1CabHandle().instance().notch(controls));
                        double degrees = position < 0 ? -position * 60 / 9 : -position * 50 / 7;
                        return new Matrix4f().translation(handle.pivot[0], handle.pivot[1], handle.pivot[2])
                                .rotateX((float) Math.toRadians(degrees));
                    }, new AABB(handle.pivot[0] - .24, handle.pivot[1] - .24, handle.pivot[2] - .24,
                            handle.pivot[0] + .24, handle.pivot[1] + .24, handle.pivot[2] + .24));
            var at = geometry.button;
            var pick = ControlSurface.button(HexieBridges.cabControl().crh1CabControlsDirectionButton().instance(),
                    at[0] - .023, at[0] + .023, at[1] - .023, at[1] + .023, at[2] + .013);
            var button = new ControlSurface.Part(pick.control(), model("button"), pick.shape(), null);
            // Fit the complete shared DMI shell over the fourth screen, below the direction button.
            // Keep its native proportions and use the same rigid mount for the LCD and panel keys.
            var screen = new Matrix4f().translation(.695f, 1.04375f, .275f)
                    .rotateX((float) -Math.atan(.95 / 2.8));
            var leftDoor = doorButton(CRH1CabDoorButton.LEFT, -.18f);
            var rightDoor = doorButton(CRH1CabDoorButton.RIGHT, 1.18f);
            return new ControlSurface(List.of(handlePart, button, leftDoor, rightDoor), ControlSurface.mesh(geometry.body),
                    List.of(new ControlSurface.Mount(HexieBridges.cabControl().ctcs2Panel().instance(), screen)));
        } catch (IOException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private static ControlSurface.Part doorButton(CRH1CabDoorButton control, float x) {
        // Flat on each wing deck, just below the junction between the two side screens.
        var pick = ControlSurface.voxelShape(Shapes.box(x - .023, .877, .637, x + .023, .883, .683));
        return new ControlSurface.Part(control, model(control == CRH1CabDoorButton.LEFT
                ? "left_door_button" : "right_door_button"), pick, null);
    }

    private static ResourceLocation model(String name) {
        return ResourceLocation.fromNamespaceAndPath("hexie", "block/crh1a/driving_console/" + name);
    }

    public static AABB controlBounds(Direction facing) {
        return EmuBlockInteract.ForCRH1CabGeometry.controlBounds(facing);
    }
}
