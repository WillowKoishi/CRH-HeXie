package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlockEntity;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.createmod.catnip.animation.LerpedFloat;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** A decorated door exposes its animation and material without a dependency on the addon.
 * Doors with unobservable inputs retain the full renderer callback. */
final class CarriageDoorGeometry {
    record Key(BlockState state, BlockState material, boolean connected, boolean visible, float amount) {}

    private record Access(MethodHandle animation, MethodHandle material,
                          MethodHandle connected, MethodHandle visible) {}
    private static final ClassValue<Access> CHANNELS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            var lookup = MethodHandles.publicLookup();
            try {
                return new Access(lookup.findVirtual(type, "animation", MethodType.methodType(LerpedFloat.class)),
                        lookup.findVirtual(type, "getMaterial", MethodType.methodType(BlockState.class)),
                        lookup.findVirtual(type, "isCTEnabled", MethodType.methodType(boolean.class)),
                        lookup.findVirtual(type, "shouldRenderSpecial", MethodType.methodType(boolean.class, BlockState.class)));
            } catch (ReflectiveOperationException | SecurityException ignored) {
                return null;
            }
        }
    };

    private final BlockEntity be;
    private Access access;
    Key key;

    static CarriageDoorGeometry of(BlockEntity be) {
        if (!(be instanceof SlidingDoorBlockEntity)) return null;
        var access = CHANNELS.get(be.getClass());
        return access == null ? null : new CarriageDoorGeometry(be, access);
    }

    private CarriageDoorGeometry(BlockEntity be, Access access) {
        this.be = be;
        this.access = access;
    }

    boolean unchanged(float pt) {
        if (access == null) return false;
        try {
            BlockState state = be.getBlockState();
            float value = ((LerpedFloat) access.animation.invoke(be)).getValue(pt);
            BlockState material = (BlockState) access.material.invoke(be);
            boolean connected = (boolean) access.connected.invoke(be);
            boolean visible = (boolean) access.visible.invoke(be, state);
            if (key != null && key.state == state && key.material == material && key.amount == value
                    && key.connected == connected && key.visible == visible) return true;
            key = new Key(state, material, connected, visible, value);
        } catch (Throwable ex) {
            if (ex instanceof Error error) throw error;
            key = null;
            access = null;
        }
        return false;
    }
}
