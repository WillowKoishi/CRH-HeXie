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
    record Range(int texture, boolean sticker, boolean styled, boolean mirrored, int first, int count) {}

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

    // Stickers arrive sorted by placement. Only merge adjacent compatible draws. Keep their
    // command order independent of the plain/styled instance buffer layout.
    private static final class StickerRun {
        final int texture;
        final boolean styled, mirrored;
        final ArrayList<Draw> draws = new ArrayList<>(2);
        Range range;

        StickerRun(int texture, boolean styled, boolean mirrored) {
            this.texture = texture;
            this.styled = styled;
            this.mirrored = mirrored;
        }
    }

    private final Int2ObjectLinkedOpenHashMap<Texture> textures = new Int2ObjectLinkedOpenHashMap<>();
    private ArrayList<StickerRun> stickers;
    private int count;
    private int styledCount;

    void add(int textureId, boolean sticker, Draw draw) {
        boolean styled = !draw.style.isDefault();
        boolean mirrored = draw.pose.flipsWinding();
        if (sticker) {
            if (stickers == null) stickers = new ArrayList<>();
            StickerRun last = stickers.isEmpty() ? null : stickers.getLast();
            if (last == null || last.texture != textureId || last.styled != styled || last.mirrored != mirrored) {
                last = new StickerRun(textureId, styled, mirrored);
                stickers.add(last);
            }
            last.draws.add(draw);
        } else {
            textures.computeIfAbsent(textureId, Texture::new).group(styled, mirrored).add(draw);
        }
        if (styled) styledCount++;
        count++;
    }

    int size() { return count; }
    int plainCount() { return count - styledCount; }
    int styledCount() { return styledCount; }

    List<Range> pack(ByteBuffer instances, ByteBuffer commands, ByteBuffer styles, Vec eye, float[] rotation) {
        List<Range> ranges = new ArrayList<>(textures.size() * 2 + (stickers == null ? 0 : stickers.size()));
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
                    ranges.add(new Range(texture.id, false, styled, mirrored, first, size));
                    baseInstance = write(group, instances, commands, styled ? styles : null, eye, rotation, baseInstance);
                    first += size;
                }
            }
            if (stickers != null) for (var run : stickers) {
                if (run.styled != styled) continue;
                run.range = new Range(run.texture, true, styled, run.mirrored, first, run.draws.size());
                baseInstance = write(run.draws, instances, commands, styled ? styles : null, eye, rotation, baseInstance);
                first += run.draws.size();
            }
        }
        if (stickers != null) for (var run : stickers) ranges.add(run.range);
        return ranges;
    }

    private static int write(List<Draw> group, ByteBuffer instances, ByteBuffer commands, ByteBuffer styles,
                             Vec eye, float[] rotation, int baseInstance) {
        for (int i = 0; i < group.size(); i++) {
            Draw draw = group.get(i);
            InstanceCulling.writeTransform(instances, draw.pose, draw.localOrigin, eye, rotation);
            if (styles != null) draw.style.writeStd430(styles);
            InstanceCulling.writeCommand(commands, draw.indexCount, 1, draw.firstIndex, draw.baseVertex, baseInstance++);
        }
        return baseInstance;
    }
}
