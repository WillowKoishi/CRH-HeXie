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
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Unified MC 1.21.1 container menu for {@link McIntosh128KBlock}, combining Blueprint Table
 * ({@code hexie_blueprints/*.crh} preview, block picking, and I/O) with Media Customizer
 * (server-validated floppy &amp; MO disc appearance and credits editing).
 */
public final class McIntosh128KMenu extends MediaSlotMenu {
    public static final int GUI_WIDTH = 420;
    public static final int GUI_HEIGHT = 264;
    public static final int MEDIA_SLOT_X = 344;
    public static final int MEDIA_SLOT_Y = 190;
    public static final int INV_START_X = 129;
    public static final int INV_START_Y = 179;
    public static final int HOTBAR_OFFSET_Y = 56;

    private static final List<String> FLOPPY_ENDINGS = List.of("软盘", "軟碟", " Floppy");
    private static final List<String> DISC_ENDINGS = List.of("磁光盘", "磁光碟", " Magneto-Optical Disc");

    private final DataSlot revision = addDataSlot(DataSlot.standalone());
    private ItemStack lastSyncedMedia = ItemStack.EMPTY;
    private boolean suppressDriveAnim;

    public McIntosh128KMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public McIntosh128KMenu(int containerId, Inventory playerInv, BlockPos tablePos) {
        this(containerId, playerInv, tablePos, createAccess(playerInv, tablePos));
    }

    public McIntosh128KMenu(int containerId, Inventory playerInv, BlockPos tablePos, ContainerLevelAccess access) {
        super(NeoForgeBuilderRegistries.MCINTOSH128K_MENU.get(), NeoForgeBuilderRegistries.MCINTOSH128K.get(),
                containerId, playerInv, tablePos, access, MEDIA_SLOT_X, MEDIA_SLOT_Y, INV_START_X, INV_START_Y);
    }

    public int revision() {
        return revision.get();
    }

    /** Updates the seated media stack in-place (e.g. blueprint write or appearance edit) without replaying slide-in animation. */
    public void updateMediaInPlace(ServerPlayer player, ItemStack next) {
        suppressDriveAnim = true;
        try {
            setMediaStack(next);
        } finally {
            suppressDriveAnim = false;
        }
        McIntosh128KBlockEntity be = resolveBlockEntity(player);
        if (be != null && next != null && !next.isEmpty()) {
            be.updateSeatedMedia(next);
        }
    }

    private McIntosh128KBlockEntity resolveBlockEntity(Player player) {
        if (player == null || player.level() == null || player.level().isClientSide) return null;
        BlockPos pos = tablePos();
        if (!player.level().isLoaded(pos)) return null;
        return player.level().getBlockEntity(pos) instanceof McIntosh128KBlockEntity be ? be : null;
    }

    @Override
    protected void mediaChanged(Player player) {
        if (!(player instanceof ServerPlayer)) return;
        revision.set((revision.get() + 1) & 0x7fff);
        ItemStack current = mediaStack();
        if (suppressDriveAnim) {
            lastSyncedMedia = current.isEmpty() ? ItemStack.EMPTY : current.copyWithCount(1);
            return;
        }
        McIntosh128KBlockEntity be = resolveBlockEntity(player);
        if (lastSyncedMedia.isEmpty() && !current.isEmpty()) {
            lastSyncedMedia = current.copyWithCount(1);
            if (be != null) be.triggerInsert(current);
            McIntoshDriveSounds.playInsert(player.level(), tablePos(), McIntoshDriveSounds.resolveMediaKind(current));
        } else if (!lastSyncedMedia.isEmpty() && current.isEmpty()) {
            ItemStack previous = lastSyncedMedia;
            lastSyncedMedia = ItemStack.EMPTY;
            if (be != null) be.triggerEject(previous);
            McIntoshDriveSounds.playEject(player.level(), tablePos(), McIntoshDriveSounds.resolveMediaKind(previous));
        } else if (!lastSyncedMedia.isEmpty() && !current.isEmpty()
                && !ItemStack.isSameItemSameComponents(lastSyncedMedia, current)) {
            lastSyncedMedia = current.copyWithCount(1);
            if (be != null) be.triggerInsert(current);
            McIntoshDriveSounds.playInsert(player.level(), tablePos(), McIntoshDriveSounds.resolveMediaKind(current));
        }
    }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer) {
            ItemStack remaining = mediaStack();
            if (!remaining.isEmpty()) {
                lastSyncedMedia = ItemStack.EMPTY;
                McIntosh128KBlockEntity be = resolveBlockEntity(player);
                if (be != null) {
                    be.triggerEject(remaining);
                }
                McIntoshDriveSounds.playEject(player.level(), tablePos(), McIntoshDriveSounds.resolveMediaKind(remaining));
            }
        }
        super.removed(player);
    }

    public record MediaEdit(
            int revision,
            String name,
            boolean suffix,
            String title,
            String author,
            int shell,
            int surface,
            int accent,
            String trainName
    ) {}

    public static String suffixKey(StorageMediaRef.MediaKind kind) {
        return kind == StorageMediaRef.MediaKind.FLOPPY
                ? "item.hexie.media.named_floppy"
                : "item.hexie.media.named_disc";
    }

    public static Component displayName(StorageMediaRef.MediaKind kind, String name, boolean suffix) {
        if (!suffix) return Component.literal(name);
        List<String> endings = kind == StorageMediaRef.MediaKind.FLOPPY ? FLOPPY_ENDINGS : DISC_ENDINGS;
        for (String ending : endings) {
            int offset = name.length() - ending.length();
            if (offset >= 0 && name.regionMatches(true, offset, ending, 0, ending.length())) {
                String base = name.substring(0, offset).stripTrailing();
                return base.isEmpty() ? Component.literal(name) : Component.translatable(suffixKey(kind), base);
            }
        }
        return Component.translatable(suffixKey(kind), name);
    }

    public static boolean hasSuffix(ItemStack stack, StorageMediaRef.MediaKind kind) {
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        return name == null || (name.getContents() instanceof TranslatableContents t
                && suffixKey(kind).equals(t.getKey()) && t.getArgs().length == 1);
    }

    public static String baseName(ItemStack stack, StorageMediaRef.MediaKind kind) {
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        if (name == null) return "";
        if (hasSuffix(stack, kind) && name.getContents() instanceof TranslatableContents t) {
            Object arg = t.getArgs()[0];
            return arg instanceof Component value ? value.getString() : String.valueOf(arg);
        }
        return name.getString();
    }

    private static String clean(String raw, int bytes) {
        String value = raw == null ? "" : raw.strip();
        if (value.getBytes(StandardCharsets.UTF_8).length > bytes || value.codePoints().anyMatch(
                c -> Character.isISOControl(c) || c == 0xa7 || Character.getType(c) == Character.SURROGATE)) {
            throw new IllegalArgumentException("Invalid media text");
        }
        return value;
    }

    /** Validate the complete request before replacing the single, server-owned input. */
    public boolean applyMediaEdit(ServerPlayer player, MediaEdit edit) throws IOException {
        if (player == null || player.isSpectator() || player.containerMenu != this
                || !stillValid(player) || revision() != edit.revision()) {
            return false;
        }
        ItemStack stack = mediaStack();
        if (stack.getCount() != 1 || !(stack.getItem() instanceof HarmonyMediaItem item)
                || HarmonyMediaItem.hasPrefabSchematic(stack)) {
            return false;
        }
        StorageMediaRef ref = item.readRef(stack);
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (ref.isEmpty() && data != null && data.contains(NeoForgeMediaItemCodec.TAG_KEY)) {
            return false;
        }
        String name = clean(edit.name(), 256);
        String title = clean(edit.title(), CrhArchiveCodec.MAX_TITLE_BYTES);
        String author = clean(edit.author(), CrhArchiveCodec.MAX_AUTHOR_BYTES);
        String trainName = edit.trainName() == null ? ref.trainName() : TrainName.normalize(edit.trainName());
        if (edit.trainName() != null && !edit.trainName().strip().equals(trainName)) return false;
        if (author.isBlank()) author = player.getGameProfile().getName();
        byte style = MediaAppearanceResolver.edit(item.mediaKind(), NeoForgeMediaItemCodec.style(stack),
                edit.shell(), edit.surface(), edit.accent());
        ItemStack next = stack.copy();
        if (!name.equals(baseName(stack, item.mediaKind())) || edit.suffix() != hasSuffix(stack, item.mediaKind())) {
            if (name.isEmpty()) {
                next.remove(DataComponents.CUSTOM_NAME);
            } else {
                next.set(DataComponents.CUSTOM_NAME, displayName(item.mediaKind(), name, edit.suffix()));
            }
        }
        NeoForgeMediaItemCodec.setStyle(next, ref, style);
        if (!title.equals(ref.title()) || !author.equals(ref.author()) || !trainName.equals(ref.trainName())) {
            if (ref.isEmpty()) {
                NeoForgeMediaItemCodec.writeSummary(next, StorageMediaRef.draft(ref.mediaKind(), title, author, trainName));
            } else {
                var store = NeoForgeHexieServerState.assetStore().orElseThrow();
                StorageMediaRef updated = BlueprintTableService.editMetadata(ref, title, author, trainName, store);
                NeoForgeMediaItemCodec.writeSummary(next, updated);
                if (!updated.archiveHash().equals(ref.archiveHash())) {
                    store.retain(updated.archiveHash());
                    store.release(ref.archiveHash());
                }
            }
        }
        updateMediaInPlace(player, next);
        broadcastChanges();
        McIntoshDriveSounds.playStepperSeek(player.level(), tablePos(), item.mediaKind());
        return true;
    }
}
