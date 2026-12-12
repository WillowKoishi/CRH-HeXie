package willow.train.hexie.mc.neoforge1211.builder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

public final class MediaCustomizerMenu extends MediaSlotMenu {
    private final DataSlot revision = addDataSlot(DataSlot.standalone());

    public MediaCustomizerMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public MediaCustomizerMenu(int id, Inventory inv, BlockPos pos) {
        super(NeoForgeBuilderRegistries.CUSTOMIZER_MENU.get(), NeoForgeBuilderRegistries.CUSTOMIZER.get(),
                id, inv, pos, null, 20, 170, 85, 170);
    }

    int revision() { return revision.get(); }

    @Override
    protected void mediaChanged(Player player) {
        if (!(player instanceof ServerPlayer)) return;
        revision.set((revision.get() + 1) & 0x7fff);
    }

    record Edit(int revision, String name, boolean suffix, String title, String author,
                int shell, int surface, int accent) {}

    static String suffixKey(StorageMediaRef.MediaKind kind) {
        return kind == StorageMediaRef.MediaKind.FLOPPY ? "item.hexie.media.named_floppy" : "item.hexie.media.named_disc";
    }

    private static final List<String> FLOPPY_ENDINGS = List.of("软盘", "軟碟", " Floppy");
    private static final List<String> DISC_ENDINGS = List.of("磁光盘", "磁光碟", " Magneto-Optical Disc");

    static Component displayName(StorageMediaRef.MediaKind kind, String name, boolean suffix) {
        if (!suffix) return Component.literal(name);
        var endings = kind == StorageMediaRef.MediaKind.FLOPPY ? FLOPPY_ENDINGS : DISC_ENDINGS;
        for (String ending : endings) {
            int offset = name.length() - ending.length();
            if (offset >= 0 && name.regionMatches(true, offset, ending, 0, ending.length())) {
                String base = name.substring(0, offset).stripTrailing();
                return base.isEmpty() ? Component.literal(name) : Component.translatable(suffixKey(kind), base);
            }
        }
        return Component.translatable(suffixKey(kind), name);
    }

    static boolean hasSuffix(ItemStack stack, StorageMediaRef.MediaKind kind) {
        var name = stack.get(DataComponents.CUSTOM_NAME);
        return name == null || (name.getContents() instanceof TranslatableContents t
                && suffixKey(kind).equals(t.getKey()) && t.getArgs().length == 1);
    }

    static String baseName(ItemStack stack, StorageMediaRef.MediaKind kind) {
        var name = stack.get(DataComponents.CUSTOM_NAME);
        if (name == null) return "";
        if (hasSuffix(stack, kind) && name.getContents() instanceof TranslatableContents t) {
            Object arg = t.getArgs()[0];
            return arg instanceof Component value ? value.getString() : String.valueOf(arg);
        }
        return name.getString();
    }

    private static String clean(String raw, int bytes) {
        String value = raw.strip();
        if (value.getBytes(StandardCharsets.UTF_8).length > bytes || value.codePoints().anyMatch(
                c -> Character.isISOControl(c) || c == 0xa7 || Character.getType(c) == Character.SURROGATE)) {
            throw new IllegalArgumentException("Invalid media text");
        }
        return value;
    }

    /** Validate the complete request before replacing the single, server-owned input. */
    boolean apply(ServerPlayer player, Edit edit) throws IOException {
        if (player.containerMenu != this || !stillValid(player) || revision() != edit.revision()) return false;
        ItemStack stack = mediaStack();
        if (stack.getCount() != 1 || !(stack.getItem() instanceof HarmonyMediaItem item)
                || HarmonyMediaItem.hasPrefabSchematic(stack)) return false;
        StorageMediaRef ref = item.readRef(stack);
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (ref.isEmpty() && data != null && data.contains(NeoForgeMediaItemCodec.TAG_KEY)) return false;
        String name = clean(edit.name(), 256);
        String title = clean(edit.title(), CrhArchiveCodec.MAX_TITLE_BYTES);
        String author = clean(edit.author(), CrhArchiveCodec.MAX_AUTHOR_BYTES);
        if (author.isBlank()) author = player.getGameProfile().getName();
        byte style = MediaAppearanceResolver.edit(item.mediaKind(), NeoForgeMediaItemCodec.style(stack),
                edit.shell(), edit.surface(), edit.accent());
        ItemStack next = stack.copy();
        if (!name.equals(baseName(stack, item.mediaKind())) || edit.suffix() != hasSuffix(stack, item.mediaKind())) {
            if (name.isEmpty()) next.remove(DataComponents.CUSTOM_NAME);
            else next.set(DataComponents.CUSTOM_NAME, displayName(item.mediaKind(), name, edit.suffix()));
        }
        NeoForgeMediaItemCodec.setStyle(next, ref, style);
        if (!title.equals(ref.title()) || !author.equals(ref.author())) {
            if (ref.isEmpty()) {
                NeoForgeMediaItemCodec.writeSummary(next, StorageMediaRef.draft(ref.mediaKind(), title, author));
            } else {
                var store = NeoForgeHexieServerState.assetStore().orElseThrow();
                StorageMediaRef updated = BlueprintTableService.editCredits(ref, title, author, store);
                NeoForgeMediaItemCodec.writeSummary(next, updated);
                if (!updated.archiveHash().equals(ref.archiveHash())) {
                    store.retain(updated.archiveHash());
                    store.release(ref.archiveHash());
                }
            }
        }
        setMediaStack(next);
        broadcastChanges();
        return true;
    }
}
