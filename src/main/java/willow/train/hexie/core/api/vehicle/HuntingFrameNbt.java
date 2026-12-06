package willow.train.hexie.core.api.vehicle;

import java.util.ArrayList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Optional motion-frame extension; older/missing frames have the neutral presentation pose. */
public final class HuntingFrameNbt {
    private HuntingFrameNbt() {}

    public static CompoundTag write(HuntingFrame frame) {
        var tag = new CompoundTag();
        var pose = frame.body();
        tag.putDouble("X", pose.offset().x()); tag.putDouble("Y", pose.offset().y()); tag.putDouble("Z", pose.offset().z());
        tag.putDouble("Yaw", pose.yaw()); tag.putDouble("Pitch", pose.pitch()); tag.putDouble("Roll", pose.roll());
        tag.putDouble("Reference", frame.referenceSpeedMps()); tag.putDouble("Strength", frame.strength());
        var parts = new ListTag();
        for (var bogey : frame.bogeys()) {
            var part = new CompoundTag();
            part.putDouble("Lateral", bogey.lateral()); part.putDouble("Yaw", bogey.yaw());
            part.putDouble("LateralAmplitude", bogey.lateralAmplitude()); part.putDouble("YawAmplitude", bogey.yawAmplitude());
            part.putDouble("Phase", bogey.phase()); part.putDouble("Rate", bogey.radiansPerSecond());
            part.putDouble("BaseLateralAmplitude", bogey.baseLateralAmplitude()); part.putDouble("BaseYawAmplitude", bogey.baseYawAmplitude());
            part.putDouble("BasePhase", bogey.basePhase()); part.putDouble("BaseRate", bogey.baseRadiansPerSecond());
            parts.add(part);
        }
        tag.put("Bogeys", parts);
        return tag;
    }

    public static HuntingFrame read(CompoundTag tag) {
        if (!tag.contains("Reference")) return HuntingFrame.NONE;
        try {
            var pose = new HuntingFrame.Pose(new Point3(tag.getDouble("X"), tag.getDouble("Y"), tag.getDouble("Z")),
                    tag.getDouble("Yaw"), tag.getDouble("Pitch"), tag.getDouble("Roll"));
            var parts = new ArrayList<HuntingFrame.Bogey>();
            var list = tag.getList("Bogeys", Tag.TAG_COMPOUND);
            if (list.size() > 64) return HuntingFrame.NONE;
            for (int i = 0; i < list.size(); i++) {
                var b = list.getCompound(i);
                parts.add(new HuntingFrame.Bogey(b.getDouble("Lateral"), b.getDouble("Yaw"),
                        b.getDouble("LateralAmplitude"), b.getDouble("YawAmplitude"), b.getDouble("Phase"), b.getDouble("Rate"),
                        b.getDouble("BaseLateralAmplitude"), b.getDouble("BaseYawAmplitude"), b.getDouble("BasePhase"), b.getDouble("BaseRate")));
            }
            return new HuntingFrame(pose, parts, tag.getDouble("Reference"), tag.getDouble("Strength"));
        } catch (IllegalArgumentException invalid) { return HuntingFrame.NONE; }
    }
}
