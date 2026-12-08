package willow.train.hexie.mc.neoforge1211.running;

import java.util.function.Supplier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import willow.train.hexie.HexieCore;

/** Persistent NeoForge chunk attachment ({@code hexie:chunk_bogeys}) for arbitrary-block bogeys. */
public final class BogeyAttachments {
    private BogeyAttachments() {}

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, HexieCore.MOD_ID);

    public static final Supplier<AttachmentType<ChunkBogeyData>> CHUNK_BOGEYS =
            ATTACHMENTS.register("chunk_bogeys", () -> AttachmentType.serializable(ChunkBogeyData::new).build());

    public static void register(IEventBus bus) {
        ATTACHMENTS.register(bus);
    }
}
