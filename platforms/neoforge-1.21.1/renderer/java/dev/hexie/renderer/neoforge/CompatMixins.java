package dev.hexie.renderer.neoforge;

import java.util.*;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.*;

public final class CompatMixins implements IMixinConfigPlugin {
    private static final boolean MAC_OS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT).contains("mac");

    public boolean shouldApplyMixin(String target, String mixin) {
        var mods = LoadingModList.get();
        boolean hasSodium = mods.getModFileById("sodium") != null;
        if (mixin.endsWith(".VanillaSectionMixin") || mixin.endsWith(".SectionBufferAccessor")
                || mixin.endsWith(".VanillaSkyColorMixin") || mixin.endsWith(".VanillaFogColorMixin")) {
            return !MAC_OS && !hasSodium && mods.getModFileById("iris") == null;
        }
        if (mixin.contains(".sodium.mixin.")) {
            if (!hasSodium) return !MAC_OS && mixin.endsWith(".EntityLightMixin");
            // macOS (GL 4.1 BASIC tier) never runs ForwardLight shaders; keep only pure-CPU Sodium window-cut mixins!
            if (MAC_OS) {
                return mixin.endsWith(".SodiumBlockRendererCutMixin")
                        || mixin.endsWith(".SodiumMeshingTaskCutMixin")
                        || mixin.endsWith(".SodiumBlockOcclusionCutMixin");
            }
            return true;
        }
        if (mixin.contains(".flywheel.mixin.")) {
            return !MAC_OS && hasSodium && mods.getModFileById("flywheel") != null;
        }
        if (mixin.contains(".sable.mixin.")) {
            return !MAC_OS && hasSodium && mods.getModFileById("sable") != null;
        }
        if (mixin.endsWith(".IrisInstancedMixin") || mixin.endsWith(".IrisFallbackInstancedMixin")) {
            return !MAC_OS && mods.getModFileById("iris") != null;
        }
        return mods.getModFileById("iris") != null
                && (!mixin.endsWith(".VeilWrapperMixin") || mods.getModFileById("veil") != null);
    }
    public void onLoad(String pkg) {}
    public String getRefMapperConfig() { return null; }
    public List<String> getMixins() { return null; }
    public void acceptTargets(Set<String> mine,Set<String> others) {}
    public void preApply(String name,ClassNode node,String mixin,IMixinInfo info) {}
    public void postApply(String name,ClassNode node,String mixin,IMixinInfo info) {}
}
