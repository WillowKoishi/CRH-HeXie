package willow.train.hexie.mc.neoforge1211.custom;

import java.util.function.Supplier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import willow.train.hexie.HexieCore;

/** Persistent NeoForge chunk attachment ({@code hexie:chunk_stickers}) for arbitrary-block custom windows &amp; decals. */
public final class StickerAttachments {
    private StickerAttachments() {}

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, HexieCore.MOD_ID);

    public static final Supplier<AttachmentType<ChunkStickerData>> CHUNK_STICKERS =
            ATTACHMENTS.register("chunk_stickers", () -> AttachmentType.serializable(ChunkStickerData::new).build());

    public static void register(IEventBus bus) {
        ATTACHMENTS.register(bus);
    }
}
