package willow.train.hexie.mc.neoforge1211.packs.client;

import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;

/**
 * Adds the short Harmony Wrench edit hint strictly to the exact {@code H:\hexie} set of compatible parts:
 * <ul>
 *   <li>CRH2A passenger doors ({@link CustomRenderedDoorBlock#supportsPassengerFrame()}),</li>
 *   <li>CRH2A end-face ({@code hexie:crh2a_endface}),</li>
 *   <li>25G DC600V end-face ({@code hexie:carriage25g_endface_dc600}),</li>
 *   <li>CRH2A variant center roof ({@code hexie:crh2a_carport_mid_antenna}), and</li>
 *   <li>CRH2A carriage number display ({@code hexie:crh2a_carriage_number_display}).</li>
 * </ul>
 */
public final class HarmonyWrenchTooltip {
    private static final Set<String> WRENCH_EDITABLE_PACK_BLOCK_PATHS = Set.of(
            "crh2a_endface",
            "carriage25g_endface_dc600",
            "crh2a_carport_mid_antenna"
    );

    private static boolean installed;

    private HarmonyWrenchTooltip() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(HarmonyWrenchTooltip::addTooltip);
    }

    public static void addTooltip(ItemTooltipEvent event) {
        if (event.getItemStack().getItem() instanceof BlockItem blockItem) {
            Block block = blockItem.getBlock();
            if (isWrenchEditable(block)) {
                event.getToolTip().add(Component.translatable("tooltip.hexie.harmony_wrench.edit")
                        .withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static boolean isWrenchEditable(Block block) {
        if (block instanceof CustomRenderedDoorBlock door && door.supportsPassengerFrame()) {
            return true;
        }
        if (NeoForgeSignageRegistries.CRH2A_CARRIAGE_NUMBER_DISPLAY.isBound()
                && block == NeoForgeSignageRegistries.CRH2A_CARRIAGE_NUMBER_DISPLAY.get()) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return id != null
                && HexieCore.MOD_ID.equals(id.getNamespace())
                && WRENCH_EDITABLE_PACK_BLOCK_PATHS.contains(id.getPath());
    }
}
