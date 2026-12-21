package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Indexed FULL draws that can't be handled by the shared-mesh compute pass. */
final class FullDrawCommands {
    record Draw(int baseVertex, int firstIndex, int indexCount, Vec localOrigin, Pose pose, InstanceStyle style) {}
    record Range(int texture, boolean styled, boolean mirrored, int first, int count) {}

    private static final class Texture {
        final int id;
        final List<Draw> plain = new ArrayList<>();
        final List<Draw> plainMirrored = new ArrayList<>();
        final List<Draw> styled = new ArrayList<>();
        final List<Draw> styledMirrored = new ArrayList<>();

        Texture(int id) {
            this.id = id;
        }

        List<Draw> group(boolean withStyle, boolean mirrored) {
            if (withStyle) return mirrored ? styledMirrored : styled;
            return mirrored ? plainMirrored : plain;
        }
    }

    // Both programs must see textures in the same first-seen order, including translucent parts.
    private final Int2ObjectLinkedOpenHashMap<Texture> textures = new Int2ObjectLinkedOpenHashMap<>();
    private int count;
    private int styledCount;

    void add(int textureId, Draw draw) {
        boolean styled = !draw.style.isDefault();
        Texture texture = textures.computeIfAbsent(textureId, Texture::new);
        texture.group(styled, draw.pose.flipsWinding()).add(draw);
        if (styled) styledCount++;
        count++;
    }

    int size() { return count; }
    int plainCount() { return count - styledCount; }
    int styledCount() { return styledCount; }

    List<Range> pack(ByteBuffer instances, ByteBuffer commands, ByteBuffer styles, Vec eye, float[] rotation) {
        List<Range> ranges = new ArrayList<>(textures.size() * 2);
        int first = 0;
        for (int pass = 0; pass < 2; pass++) {
            boolean styled = pass == 1;
            if ((styled ? styledCount : plainCount()) == 0) continue;
            // Each program binds its own slice of the instance buffer. Only the styled slice has styles.
            int baseInstance = 0;
            for (Texture texture : textures.values()) {
                for (int winding = 0; winding < 2; winding++) {
                    boolean mirrored = winding == 1;
                    List<Draw> group = texture.group(styled, mirrored);
                    int size = group.size();
                    if (size == 0) continue;
                    ranges.add(new Range(texture.id, styled, mirrored, first, size));
                    for (int i = 0; i < size; i++) {
                        Draw draw = group.get(i);
                        InstanceCulling.writeTransform(instances, draw.pose, draw.localOrigin, eye, rotation);
                        if (styled) draw.style.writeStd430(styles);
                        InstanceCulling.writeCommand(commands, draw.indexCount, 1,
                                draw.firstIndex, draw.baseVertex, baseInstance++);
                    }
                    first += size;
                }
            }
        }
        return ranges;
    }
}
