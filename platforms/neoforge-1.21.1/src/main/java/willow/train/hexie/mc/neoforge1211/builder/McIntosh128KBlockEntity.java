package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Lightweight visual-only {@link BlockEntity} for {@link McIntosh128KBlock}.
 *
 * <p>Syncs the floppy / magneto-optical disc display copy and insert/eject animation trigger to
 * nearby clients for in-world 3D floppy-drive animation and screen-only emissive rendering.
 * Never owns player inventory items — {@link McIntosh128KMenu} remains the sole owner.
 */
public final class McIntosh128KBlockEntity extends BlockEntity {
    public enum MediaAnimState {
        IDLE,
        INSERTING,
        EJECTING
    }

    private ItemStack animMedia = ItemStack.EMPTY;
    private MediaAnimState animState = MediaAnimState.IDLE;
    private int animSeq = 0;
    private boolean mediaSeated = false;

    // Client-local monotonic animation clock so network latency never truncates slide animations.
    private int clientObservedSeq = 0;
    private long clientAnimStartMs = 0L;

    public McIntosh128KBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeBuilderRegistries.MCINTOSH128K_BE.get(), pos, state);
    }

    /** Visual-only single-item copy of the media currently inserting, seated, or ejecting (with appearance components intact). */
    public ItemStack animMedia() {
        return animMedia;
    }

    /** Current animation direction triggered by Slot 0 insertion or removal. */
    public MediaAnimState animDirection() {
        return animState;
    }

    /** Monotonically increasing sequence counter incremented on every insert/eject trigger. */
    public int animSeq() {
        return animSeq;
    }

    /** Whether a media item is currently seated inside the McIntosh128K drive slot. */
    public boolean isMediaSeated() {
        return mediaSeated;
    }

    /** Horizontal facing of this McIntosh128K block. */
    public Direction facing() {
        BlockState state = getBlockState();
        return state.hasProperty(McIntosh128KBlock.FACING)
                ? state.getValue(McIntosh128KBlock.FACING)
                : Direction.NORTH;
    }

    /** Client-side wall-clock timestamp (ms) when the latest {@link #animSeq()} arrived on this client, or 0 if idle. */
    public long clientAnimStartMs() {
        return clientAnimStartMs;
    }

    /** Convenience normalized progress in {@code [0, 1]} for a given animation duration in milliseconds. */
    public float animationProgress(long nowMs, long durationMs) {
        if (animState == MediaAnimState.IDLE || clientAnimStartMs <= 0L || durationMs <= 0L) {
            return 1.0f;
        }
        long elapsed = Math.max(0L, nowMs - clientAnimStartMs);
        return Math.min(1.0f, (float) elapsed / (float) durationMs);
    }

    /** Server-side: triggers an in-world INSERTING animation for {@code mediaStack}. */
    public void triggerInsert(ItemStack mediaStack) {
        if (mediaStack == null || mediaStack.isEmpty()) return;
        this.animMedia = mediaStack.copyWithCount(1);
        this.animState = MediaAnimState.INSERTING;
        this.mediaSeated = true;
        this.animSeq = (this.animSeq + 1) & 0x7fffffff;
        if (this.animSeq == 0) this.animSeq = 1;
        syncToClients();
    }

    /** Server-side: updates the seated media display copy (e.g. after appearance edit) without replaying slide animation. */
    public void updateSeatedMedia(ItemStack mediaStack) {
        if (mediaStack == null || mediaStack.isEmpty()) return;
        this.animMedia = mediaStack.copyWithCount(1);
        this.mediaSeated = true;
        syncToClients();
    }

    /** Server-side: triggers an in-world EJECTING animation for {@code ejectedMedia}. */
    public void triggerEject(ItemStack ejectedMedia) {
        ItemStack display = (ejectedMedia != null && !ejectedMedia.isEmpty())
                ? ejectedMedia.copyWithCount(1)
                : this.animMedia;
        if (display.isEmpty()) {
            this.animState = MediaAnimState.IDLE;
            this.mediaSeated = false;
            syncToClients();
            return;
        }
        this.animMedia = display;
        this.animState = MediaAnimState.EJECTING;
        this.mediaSeated = false;
        this.animSeq = (this.animSeq + 1) & 0x7fffffff;
        if (this.animSeq == 0) this.animSeq = 1;
        syncToClients();
    }

    private void syncToClients() {
        if (level == null || level.isClientSide) return;
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    private CompoundTag writeSyncTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString("AnimState", animState.name());
        tag.putInt("AnimSeq", animSeq);
        tag.putBoolean("MediaSeated", mediaSeated);
        if (!animMedia.isEmpty()) {
            tag.put("AnimMedia", animMedia.save(registries));
        }
        return tag;
    }

    private void readSyncTag(CompoundTag tag, HolderLookup.Provider registries, boolean livePacket) {
        MediaAnimState nextState = MediaAnimState.IDLE;
        if (tag.contains("AnimState", Tag.TAG_STRING)) {
            try {
                nextState = MediaAnimState.valueOf(tag.getString("AnimState"));
            } catch (IllegalArgumentException ignored) {
                nextState = MediaAnimState.IDLE;
            }
        }
        int nextSeq = tag.getInt("AnimSeq");
        boolean nextSeated = tag.getBoolean("MediaSeated");
        ItemStack nextMedia = tag.contains("AnimMedia", Tag.TAG_COMPOUND)
                ? ItemStack.parseOptional(registries, tag.getCompound("AnimMedia"))
                : ItemStack.EMPTY;

        this.animState = nextState;
        this.animSeq = nextSeq;
        this.mediaSeated = nextSeated;
        this.animMedia = nextMedia;

        if (livePacket) {
            if (nextSeq != this.clientObservedSeq) {
                this.clientObservedSeq = nextSeq;
                this.clientAnimStartMs = (nextState != MediaAnimState.IDLE && !nextMedia.isEmpty())
                        ? System.currentTimeMillis()
                        : 0L;
            }
        } else {
            // Initial chunk load: sync steady state without replaying a stale animation.
            this.clientObservedSeq = nextSeq;
            this.clientAnimStartMs = 0L;
            if (!nextSeated && nextState == MediaAnimState.EJECTING) {
                this.animState = MediaAnimState.IDLE;
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return writeSyncTag(registries);
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider lookupProvider) {
        readSyncTag(tag, lookupProvider, false);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider lookupProvider) {
        CompoundTag tag = pkt.getTag();
        if (tag != null) {
            readSyncTag(tag, lookupProvider, true);
        }
    }
}
