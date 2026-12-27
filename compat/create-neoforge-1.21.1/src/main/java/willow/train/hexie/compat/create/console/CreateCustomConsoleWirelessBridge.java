package willow.train.hexie.compat.create.console;

import com.simibubi.create.Create;
import com.simibubi.create.content.redstone.link.IRedstoneLinkable;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime.CreateFreqKey;

/**
 * Native Create Wireless Redstone bridge for {@code hexie:custom_driving_console}.
 *
 * <p>Registers live {@link IRedstoneLinkable} transmitters directly into Create's
 * {@code Create.REDSTONE_LINK_NETWORK_HANDLER} for every configured binding and opens the native
 * ghost-item frequency + MC player inventory {@link CreateFrequencyPickerMenu} on demand.</p>
 */
public final class CreateCustomConsoleWirelessBridge implements CustomConsoleCompatHooks.CreateWirelessBridge {
    private record ConsoleKey(ResourceKey<Level> dimension, BlockPos pos) {}

    private static final class VirtualTransmitter implements IRedstoneLinkable {
        private final BlockPos location;
        private final Couple<Frequency> key;
        private volatile int strength;
        private volatile boolean alive = true;

        VirtualTransmitter(BlockPos location, Couple<Frequency> key, int strength) {
            this.location = location.immutable();
            this.key = key;
            this.strength = Math.max(0, Math.min(15, strength));
        }

        void setStrength(int next) {
            this.strength = Math.max(0, Math.min(15, next));
        }

        void markDead() {
            this.alive = false;
            this.strength = 0;
        }

        @Override public int getTransmittedStrength() { return alive ? strength : 0; }
        @Override public void setReceivedStrength(int power) {}
        @Override public boolean isListening() { return false; }
        @Override public boolean isAlive() { return alive; }
        @Override public Couple<Frequency> getNetworkKey() { return key; }
        @Override public BlockPos getLocation() { return location; }
    }

    private static final CreateCustomConsoleWirelessBridge INSTANCE = new CreateCustomConsoleWirelessBridge();
    private final Map<ConsoleKey, Map<CreateFreqKey, VirtualTransmitter>> activeByConsole = new ConcurrentHashMap<>();

    private CreateCustomConsoleWirelessBridge() {}

    public static void register() {
        CustomConsoleCompatHooks.setCreateWirelessBridge(INSTANCE);
    }

    @Override
    public void syncTransmitters(ServerLevel level, BlockPos pos, Map<CreateFreqKey, Integer> strengths) {
        if (level == null || pos == null) return;
        ConsoleKey cKey = new ConsoleKey(level.dimension(), pos.immutable());
        Map<CreateFreqKey, Integer> desired = strengths != null ? strengths : Map.of();

        if (desired.isEmpty()) {
            removeTransmitters(level, pos);
            return;
        }

        Map<CreateFreqKey, VirtualTransmitter> existing = activeByConsole.computeIfAbsent(cKey, k -> new LinkedHashMap<>());
        // Remove stale frequencies no longer present on this console
        var it = existing.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!desired.containsKey(entry.getKey())) {
                VirtualTransmitter tx = entry.getValue();
                tx.markDead();
                Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(level, tx);
                it.remove();
            }
        }
        // Add or update active frequencies
        for (var e : desired.entrySet()) {
            CreateFreqKey fk = e.getKey();
            int str = Math.max(0, Math.min(15, e.getValue() != null ? e.getValue() : 0));
            VirtualTransmitter tx = existing.get(fk);
            if (tx == null) {
                Couple<Frequency> couple = Couple.create(toFrequency(fk.item1()), toFrequency(fk.item2()));
                tx = new VirtualTransmitter(pos, couple, str);
                existing.put(fk, tx);
                Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, tx);
            } else if (tx.getTransmittedStrength() != str) {
                tx.setStrength(str);
                Create.REDSTONE_LINK_NETWORK_HANDLER.updateNetworkOf(level, tx);
            }
        }
    }

    @Override
    public void removeTransmitters(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return;
        ConsoleKey cKey = new ConsoleKey(level.dimension(), pos.immutable());
        Map<CreateFreqKey, VirtualTransmitter> removed = activeByConsole.remove(cKey);
        if (removed == null || removed.isEmpty()) return;
        for (VirtualTransmitter tx : removed.values()) {
            tx.markDead();
            Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(level, tx);
        }
    }

    @Override
    public boolean openFrequencyPicker(ServerPlayer player, BlockPos consolePos,
                                       String controlUid, int notchIndex, int bindingIndex,
                                       String currentItem1, String currentItem2) {
        if (player == null || consolePos == null) return false;
        String uid = controlUid != null ? controlUid : "";
        String i1 = currentItem1 != null ? currentItem1 : "";
        String i2 = currentItem2 != null ? currentItem2 : "";
        CreateFrequencyPickerMenu.Target target = new CreateFrequencyPickerMenu.Target(
                consolePos.immutable(), uid, notchIndex, bindingIndex, i1, i2);
        player.openMenu(
                new SimpleMenuProvider(
                        (syncId, inv, p) -> new CreateFrequencyPickerMenu(syncId, inv, target),
                        Component.translatable("gui.hexie.custom_console.create_freq.title")),
                buf -> {
                    buf.writeBlockPos(consolePos);
                    buf.writeUtf(uid, 64);
                    buf.writeInt(notchIndex);
                    buf.writeInt(bindingIndex);
                    buf.writeUtf(i1, 128);
                    buf.writeUtf(i2, 128);
                });
        return true;
    }

    private static Frequency toFrequency(String itemId) {
        if (itemId == null || itemId.isBlank()) return Frequency.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null) return Frequency.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return item == Items.AIR ? Frequency.EMPTY : Frequency.of(new ItemStack(item, 1));
    }
}
