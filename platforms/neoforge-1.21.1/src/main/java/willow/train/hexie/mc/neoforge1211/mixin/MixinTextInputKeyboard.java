package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/**
 * Prevents global hotkeys (fullscreen/screenshot, F3+C debug crash countdown, Ctrl+B narrator)
 * from stealing keystrokes while any {@link TextInputScreen} is open.
 */
@Mixin(KeyboardHandler.class)
public abstract class MixinTextInputKeyboard {
    @ModifyExpressionValue(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;matches(II)Z"))
    private boolean hexie$textBeforeGlobalBindings(boolean matches) {
        return matches && !(Minecraft.getInstance().screen instanceof TextInputScreen<?>);
    }

    @ModifyExpressionValue(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/InputConstants;isKeyDown(JI)Z"))
    private boolean hexie$textBeforeDebugKeys(boolean down) {
        return down && !(Minecraft.getInstance().screen instanceof TextInputScreen<?>);
    }

    @ModifyExpressionValue(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;hasControlDown()Z"))
    private boolean hexie$textBeforeNarratorShortcut(boolean controlDown) {
        return controlDown && !(Minecraft.getInstance().screen instanceof TextInputScreen<?>);
    }
}
