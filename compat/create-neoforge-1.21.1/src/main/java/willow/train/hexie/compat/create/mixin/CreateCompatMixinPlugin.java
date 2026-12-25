package willow.train.hexie.compat.create.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Guards all Create-targeting mixins so the Jar-in-Jar bundled {@code hexie_create} module
 * stays completely inert when Create is not installed.
 */
public final class CreateCompatMixinPlugin implements IMixinConfigPlugin {
    private static boolean hasCreate() {
        LoadingModList mods = LoadingModList.get();
        return mods != null && mods.getModFileById("create") != null;
    }

    private static boolean hasRailx() {
        LoadingModList mods = LoadingModList.get();
        return mods != null && mods.getModFileById("railx") != null;
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!hasCreate()) {
            return false;
        }
        if (mixinClassName != null && mixinClassName.contains("MixinRailx")) {
            return hasRailx();
        }
        if (mixinClassName != null) {
            String mod = mixinClassName.contains("MixinGecko") ? "geckolib"
                    : mixinClassName.contains("MixinCreateThreadedTrains") ? "createthreadedtrains"
                    : mixinClassName.contains("MixinLattice") ? "lattice"
                    : mixinClassName.contains("MixinCrn") ? "createrailwaysnavigator"
                    : mixinClassName.contains("MixinSnr") ? "railways"
                    : mixinClassName.contains("MixinCee") ? "electroenergetics"
                    : mixinClassName.contains("MixinPaw") ? "pantographsandwires" : null;
            if (mod != null) {
                return LoadingModList.get().getModFileById(mod) != null;
            }
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
