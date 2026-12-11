package willow.train.hexie.compat.mtr.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Mixin gate ensuring MTR 4.1 mixins load ONLY when {@code mtr} is present on the mod list.
 * Zero MTR classes are referenced here so the module stays safe when MTR is absent.
 */
public final class MtrCompatMixinPlugin implements IMixinConfigPlugin {
    private boolean mtrLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        LoadingModList list = LoadingModList.get();
        this.mtrLoaded = list != null && list.getModFileById("mtr") != null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return mtrLoaded;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
