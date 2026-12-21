package willow.train.hexie.mc.neoforge1211.itrains;

import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.itrains.ITrainsSnapshot;

/**
 * FriendlyByteBuf limits UTF-16 units. Editable fields count code points, so a
 * supplementary character can occupy two units. Keep the original UTF-8 encoding
 * and verify the field limit before a decoded value reaches a sanitizing constructor.
 */
enum ITrainsText {
    SIGN(ITrainsPresets.MAX_SIGN_TEXT),
    MARKING(ITrainsPresets.MAX_MARKING_TEXT),
    HEAD(ITrainsPresets.MAX_HEAD_NUMBER),
    UNIT(ITrainsPresets.MAX_SS7D_UNIT),
    PANEL(ITrainsPresets.MAX_PANEL_TEXT),
    TRAIN(ITrainsSnapshot.MAX_TRAIN_NAME_LEN),
    FACET_KEY(PanelFacet.MAX_KEY_LEN);

    private final int limit;

    ITrainsText(int limit) {
        this.limit = limit;
    }

    void write(FriendlyByteBuf buf, String value) {
        if (tooLong(value)) throw new EncoderException(name() + " exceeds " + limit + " code points");
        buf.writeUtf(value, limit * 2);
    }

    String read(FriendlyByteBuf buf) {
        String value = buf.readUtf(limit * 2);
        if (tooLong(value)) throw new DecoderException(name() + " exceeds " + limit + " code points");
        return value;
    }

    void writeClean(FriendlyByteBuf buf, String raw) {
        write(buf, ITrainsPresets.clean(raw, limit));
    }

    String readClean(FriendlyByteBuf buf) {
        return ITrainsPresets.clean(read(buf), limit);
    }

    private boolean tooLong(String value) {
        return value.length() > limit && value.codePointCount(0, value.length()) > limit;
    }
}
