package willow.train.hexie.mc.neoforge1211.luggage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.luggage.SuitcaseCatalog;
import willow.train.hexie.mc.neoforge1211.custom.LuggageRackStorage;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;

/**
 * Standing floor suitcase block entity holding pose + 18-slot inventory backed by {@link SuitcaseCellData}.
 */
public final class SuitcaseBlockEntity extends BlockEntity implements Container, MenuProvider {
    public static final String KEY_STYLE = "SuitcaseStyle";
    public static final String KEY_YAW = "SuitcaseYaw";
    public static final String KEY_OX = "SuitcaseOffX";
    public static final String KEY_OZ = "SuitcaseOffZ";
    public static final String KEY_ITEM = "SuitcaseItem";

    private String styleId = SuitcaseCatalog.STANDARD_NAVY_ID;
    private float yawDeg = 0f;
    private float offsetX = 0f;
    private float offsetZ = 0f;
    private final NonNullList<ItemStack> items = NonNullList.withSize(SuitcaseMenu.SLOTS, ItemStack.EMPTY);
    private ItemStack templateStack = ItemStack.EMPTY;
    private String cachedItemBase64 = "";

    public SuitcaseBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.SUITCASE_BE.get(), pos, state);
    }

    public void loadFromPlacedStack(ItemStack placed, float yawDeg, float offsetX, float offsetZ, HolderLookup.Provider registries) {
        ItemStack clean = placed.copyWithCount(1);
        SuitcaseDataComponents.clearRackPose(clean);
        this.styleId = SuitcaseDataComponents.styleId(clean);
        this.yawDeg = yawDeg;
        this.offsetX = offsetX;
        this.offsetZ = offsetZ;
        SuitcaseDataComponents.readInventory(clean, items);
        this.templateStack = clean;
        rebuildItemBase64(registries);
        syncToClients();
    }

    public SuitcaseCellData cellData() {
        return new SuitcaseCellData(styleId, yawDeg, offsetX, offsetZ, cachedItemBase64);
    }

    public void applyCellData(SuitcaseCellData data, @Nullable HolderLookup.Provider registries) {
        SuitcaseCellData d = data != null ? data : SuitcaseCellData.DEFAULT;
        this.styleId = d.styleId();
        this.yawDeg = d.yawDeg();
        this.offsetX = d.offsetX();
        this.offsetZ = d.offsetZ();
        this.cachedItemBase64 = d.itemBase64();
        if (registries != null && !d.itemBase64().isEmpty()) {
            try {
                ItemStack decoded = LuggageRackStorage.decode(d.itemBase64(), registries);
                SuitcaseDataComponents.clearRackPose(decoded);
                this.templateStack = decoded;
                SuitcaseDataComponents.readInventory(decoded, items);
            } catch (IllegalArgumentException ignored) {
                resetItems();
            }
        } else {
            resetItems();
        }
        syncToClients();
    }

    /** Builds the exact {@link ItemStack} representing this suitcase with all 18 slots preserved. */
    public ItemStack toItemStack() {
        ItemStack out = templateStack.isEmpty()
                ? new ItemStack(NeoForgeCustomRegistries.SUITCASE_ITEM.get())
                : templateStack.copyWithCount(1);
        SuitcaseDataComponents.clearRackPose(out);
        SuitcaseDataComponents.setStyle(out, styleId);
        SuitcaseDataComponents.writeInventory(out, this);
        return out;
    }

    private void resetItems() {
        for (int i = 0; i < items.size(); i++) items.set(i, ItemStack.EMPTY);
        templateStack = ItemStack.EMPTY;
    }

    private void rebuildItemBase64(@Nullable HolderLookup.Provider registries) {
        if (registries == null) return;
        try {
            this.cachedItemBase64 = LuggageRackStorage.encode(toItemStack(), registries);
        } catch (IllegalArgumentException ignored) {
            this.cachedItemBase64 = "";
        }
    }

    private void syncToClients() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    // ==================== Container ====================

    @Override
    public int getContainerSize() {
        return items.size();
    }

    @Override
    public boolean isEmpty() {
        for (ItemStack s : items) if (!s.isEmpty()) return false;
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        return items.get(slot);
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        ItemStack res = ContainerHelper.removeItem(items, slot, amount);
        if (!res.isEmpty()) onInventoryMutated();
        return res;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        ItemStack res = ContainerHelper.takeItem(items, slot);
        if (!res.isEmpty()) onInventoryMutated();
        return res;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (!stack.isEmpty() && SuitcaseDataComponents.isForbiddenNestedContainer(stack)) return;
        items.set(slot, stack);
        if (!stack.isEmpty() && stack.getCount() > getMaxStackSize()) {
            stack.setCount(getMaxStackSize());
        }
        onInventoryMutated();
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return !SuitcaseDataComponents.isForbiddenNestedContainer(stack);
    }

    @Override
    public boolean stillValid(Player player) {
        return Container.stillValidBlockEntity(this, player);
    }

    @Override
    public void clearContent() {
        for (int i = 0; i < items.size(); i++) items.set(i, ItemStack.EMPTY);
        onInventoryMutated();
    }

    private void onInventoryMutated() {
        if (level != null && !level.isClientSide) {
            rebuildItemBase64(level.registryAccess());
            setChanged();
        }
    }

    // ==================== MenuProvider ====================

    @Override
    public Component getDisplayName() {
        if (!templateStack.isEmpty()) return templateStack.getHoverName();
        return Component.translatable("item.hexie.suitcase");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory playerInv, Player player) {
        return new SuitcaseMenu(syncId, playerInv, this);
    }

    // ==================== NBT & Sync ====================

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (registries != null) rebuildItemBase64(registries);
        tag.putString(KEY_STYLE, styleId);
        tag.putFloat(KEY_YAW, yawDeg);
        tag.putFloat(KEY_OX, offsetX);
        tag.putFloat(KEY_OZ, offsetZ);
        if (!cachedItemBase64.isEmpty()) {
            tag.putString(KEY_ITEM, cachedItemBase64);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        SuitcaseCellData parsed = new SuitcaseCellData(
                tag.getString(KEY_STYLE),
                tag.getFloat(KEY_YAW),
                tag.getFloat(KEY_OX),
                tag.getFloat(KEY_OZ),
                tag.getString(KEY_ITEM));
        this.styleId = parsed.styleId();
        this.yawDeg = parsed.yawDeg();
        this.offsetX = parsed.offsetX();
        this.offsetZ = parsed.offsetZ();
        this.cachedItemBase64 = parsed.itemBase64();
        if (registries != null && !cachedItemBase64.isEmpty()) {
            try {
                ItemStack decoded = LuggageRackStorage.decode(cachedItemBase64, registries);
                SuitcaseDataComponents.clearRackPose(decoded);
                this.templateStack = decoded;
                SuitcaseDataComponents.readInventory(decoded, items);
            } catch (IllegalArgumentException ignored) {
                resetItems();
            }
        } else {
            resetItems();
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY_STYLE, styleId);
        tag.putFloat(KEY_YAW, yawDeg);
        tag.putFloat(KEY_OX, offsetX);
        tag.putFloat(KEY_OZ, offsetZ);
        return tag;
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
