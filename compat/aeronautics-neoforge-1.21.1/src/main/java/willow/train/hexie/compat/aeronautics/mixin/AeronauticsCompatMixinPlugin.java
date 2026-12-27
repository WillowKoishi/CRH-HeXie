package willow.train.hexie.compat.aeronautics.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gates optional Sable, Simulated, and SimuRail mixins at classloading time so worlds without
 * those mods never resolve or inject any optional target classes.
 */
public final class AeronauticsCompatMixinPlugin implements IMixinConfigPlugin {
    private boolean sableLoaded;
    private boolean driveByWireLoaded;
    private boolean simulatedLoaded;
    private boolean simurailLoaded;
    private boolean createLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        LoadingModList mods = LoadingModList.get();
        sableLoaded = mods != null && mods.getModFileById("sable") != null;
        driveByWireLoaded = sableLoaded && mods.getModFileById("drivebywire") != null;
        simulatedLoaded = mods != null && mods.getModFileById("simulated") != null;
        simurailLoaded = mods != null && mods.getModFileById("simurail") != null;
        createLoaded = mods != null && mods.getModFileById("create") != null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".drivebywire.")) {
            return driveByWireLoaded;
        }
        if (mixinClassName.contains(".simulated.")) {
            return simulatedLoaded && sableLoaded;
        }
        if (mixinClassName.contains(".sable.")) {
            return sableLoaded;
        }
        if (mixinClassName.endsWith("MixinSimulatedPhysicalHeadAssembly")) {
            return simulatedLoaded && simurailLoaded && createLoaded;
        }
        if (mixinClassName.contains(".simurail.")) {
            return simurailLoaded && createLoaded;
        }
        return false;
    }

    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
