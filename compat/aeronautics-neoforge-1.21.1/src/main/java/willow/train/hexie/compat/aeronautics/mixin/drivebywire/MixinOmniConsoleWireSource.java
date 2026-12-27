package willow.train.hexie.compat.aeronautics.mixin.drivebywire;

import edn.stratodonut.drivebywire.wire.MultiChannelWireSource;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import willow.train.hexie.compat.aeronautics.sable.SableWireConsoleBridge;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlock;

/** The cable queries the block itself when selecting its source and scrolling through channels. */
@Mixin(value = OmniConsoleBlock.class, remap = false)
abstract class MixinOmniConsoleWireSource implements MultiChannelWireSource {
    @Override
    public List<String> wire$getChannels() {
        return SableWireConsoleBridge.CHANNELS;
    }

    @Override
    public String wire$nextChannel(String current, boolean forward) {
        return SableWireConsoleBridge.nextChannel(current, forward);
    }
}
