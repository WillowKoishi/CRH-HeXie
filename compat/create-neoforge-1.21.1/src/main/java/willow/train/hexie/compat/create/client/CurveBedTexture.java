package willow.train.hexie.compat.create.client;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.fml.ModList;
import willow.train.hexie.compat.create.HexieCreateCompatMod;

/** Standalone sampler texture copied from one block-atlas face, shared across curved track beds. */
public final class CurveBedTexture extends AbstractTexture {
    private record Corner(float u, float v) {
        static Corner from(TextureAtlasSprite sprite, float[] atlas, int offset) {
            return new Corner(
                    (atlas[offset] - sprite.getU0()) / (sprite.getU1() - sprite.getU0()),
                    (atlas[offset + 1] - sprite.getV0()) / (sprite.getV1() - sprite.getV0()));
        }

        int distance(Corner other, TextureAtlasSprite sprite) {
            return Math.max(1, (int) Math.round(Math.hypot(
                    (u - other.u) * sprite.contents().width(),
                    (v - other.v) * sprite.contents().height())));
        }
    }

    private record Face(Corner a, Corner b, Corner c, Corner d, boolean repeating) {}

    private record Key(TextureAtlasSprite sprite, Face face) {}

    private static final Map<Key, ResourceLocation> TILES = new HashMap<>();
    private static final Set<CurveBedTexture> ANIMATED = new HashSet<>();
    private static long nextId;

    private final AbstractTexture atlas;
    private final TextureAtlasSprite sprite;
    private final Face face;
    private int users;
    final int width;
    final int height;
    final int maxMip;
    final float[] sourceUv;
    final boolean repeating;

    private CurveBedTexture(AbstractTexture atlas, TextureAtlasSprite sprite, Face face) {
        this.atlas = atlas;
        this.sprite = sprite;
        this.face = face;
        this.repeating = face.repeating;
        this.width = Math.max(face.a.distance(face.b, sprite), face.d.distance(face.c, sprite));
        this.height = Math.max(face.a.distance(face.d, sprite), face.b.distance(face.c, sprite));
        this.maxMip = Math.min(sprite.contents().byMipLevel.length - 1,
                31 - Integer.numberOfLeadingZeros(Math.max(width, height)));
        this.sourceUv = new float[8];
        int i = 0;
        for (Corner point : new Corner[] {face.a, face.b, face.d, face.c}) {
            sourceUv[i++] = sprite.getU(point.u);
            sourceUv[i++] = sprite.getV(point.v);
        }
    }

    static ResourceLocation forFace(TextureAtlasSprite sprite, float[] uv, boolean repeating) {
        var face = new Face(
                Corner.from(sprite, uv, 0),
                Corner.from(sprite, uv, 6),
                Corner.from(sprite, uv, 4),
                Corner.from(sprite, uv, 2),
                repeating);
        var key = new Key(sprite, face);
        var existing = TILES.get(key);
        var textures = Minecraft.getInstance().getTextureManager();
        if (existing != null) {
            ((CurveBedTexture) textures.getTexture(existing)).users++;
            return existing;
        }
        var id = HexieCreateCompatMod.hexieId("dynamic/curve_bed/" + nextId++);
        var tile = new CurveBedTexture(textures.getTexture(sprite.atlasLocation()), sprite, face);
        textures.register(id, tile);
        tile.users = 1;
        TILES.put(key, id);
        return id;
    }

    @Override
    public void load(ResourceManager resources) {
        if (id == NOT_ASSIGNED) {
            initialize();
        }
    }

    private void initialize() {
        CurveBedTextureCopy.copy(atlas.getId(), this, true);
        if (sprite.contents().getUniqueFrames().distinct().limit(2).count() > 1) {
            ANIMATED.add(this);
        }
    }

    static void refreshAnimations() {
        for (var tile : ANIMATED) {
            SodiumSpriteHook.markActive(tile.sprite);
            CurveBedTextureCopy.copy(tile.atlas.getId(), tile, false);
        }
    }

    @Override
    public void close() {
        ANIMATED.remove(this);
        releaseId();
    }

    static void release(ResourceLocation id) {
        var textures = Minecraft.getInstance().getTextureManager();
        if (textures.getTexture(id, null) instanceof CurveBedTexture tile && --tile.users == 0) {
            TILES.remove(new Key(tile.sprite, tile.face));
            textures.release(id);
        }
    }

    static void clear() {
        var textures = Minecraft.getInstance().getTextureManager();
        TILES.values().forEach(textures::release);
        TILES.clear();
        CurveBedTextureCopy.clear();
    }

    /** Optional reflection bridge to Sodium's {@code SpriteUtil.markSpriteActive} without a compile dependency. */
    private static final class SodiumSpriteHook {
        private static final Object INSTANCE;
        private static final Method MARK_ACTIVE;

        static {
            Object instance = null;
            Method markActive = null;
            if (ModList.get().isLoaded("sodium")) {
                try {
                    Class<?> cls = Class.forName("net.caffeinemc.mods.sodium.api.texture.SpriteUtil");
                    instance = cls.getField("INSTANCE").get(null);
                    markActive = cls.getMethod("markSpriteActive", TextureAtlasSprite.class);
                } catch (ReflectiveOperationException ignored) {
                    instance = null;
                    markActive = null;
                }
            }
            INSTANCE = instance;
            MARK_ACTIVE = markActive;
        }

        private static void markActive(TextureAtlasSprite sprite) {
            if (INSTANCE != null && MARK_ACTIVE != null) {
                try {
                    MARK_ACTIVE.invoke(INSTANCE, sprite);
                } catch (ReflectiveOperationException ignored) {
                    // Ignore optional Sodium hook failures.
                }
            }
        }
    }
}
