package willow.train.hexie.mc.neoforge1211.packs.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import willow.train.hexie.HexieCore;

/**
 * Pure-NeoForge client tooltip injector aligned 1:1 with original {@code H:\hexie}
 * {@code LocalizedItemTooltips}: renders {@code .tooltip.summary}, numbered
 * {@code .tooltip.conditionN}/{@code .behaviourN}, and numbered
 * {@code .tooltip.controlN}/{@code .actionN} with {@code _highlight_} formatting and
 * pure-MC CJK/Latin word wrapping inserted at tooltip index {@code 1}.
 *
 * <p>Single-line {@code .tooltip}/{@code .tooltip2}/{@code .tooltip3} keys remain owned by
 * {@code ToolTipsItemHelper} and item subclasses.
 */
public final class LocalizedItemTooltips {
    private static final int MAX_WRAP_PX = 210;
    private static final Style PRIMARY_STYLE = Style.EMPTY.withColor(0xC9974C);
    private static final Style HIGHLIGHT_STYLE = Style.EMPTY.withColor(0xF1DD79);

    private static boolean installed;

    private LocalizedItemTooltips() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(LocalizedItemTooltips::addTooltip);
    }

    public static void addTooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        if (stack.isEmpty()) return;
        var itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null || !HexieCore.MOD_ID.equals(itemId.getNamespace())) return;

        String tipKey = stack.getItem().getDescriptionId() + ".tooltip";
        boolean hasSummary = I18n.exists(tipKey + ".summary");
        boolean hasCondition = I18n.exists(tipKey + ".condition1");
        boolean hasControl = I18n.exists(tipKey + ".control1");
        if (!hasSummary && !hasCondition && !hasControl) return;

        List<Component> lines = new ArrayList<>();
        if (hasSummary) {
            lines.addAll(formatWrapped(I18n.get(tipKey + ".summary"), PRIMARY_STYLE, HIGHLIGHT_STYLE, 0));
        }
        appendSections(lines, tipKey, "condition", "behaviour");
        appendSections(lines, tipKey, "control", "action");
        if (!lines.isEmpty()) {
            int insertAt = Math.min(1, event.getToolTip().size());
            event.getToolTip().addAll(insertAt, lines);
        }
    }

    private static void appendSections(List<Component> lines, String baseKey, String heading, String body) {
        for (int i = 1; i < 100; i++) {
            String headingKey = baseKey + "." + heading + i;
            String bodyKey = baseKey + "." + body + i;
            if (!I18n.exists(headingKey) || !I18n.exists(bodyKey)) break;
            lines.add(Component.translatable(headingKey).withStyle(ChatFormatting.GRAY));
            lines.addAll(formatWrapped(I18n.get(bodyKey), PRIMARY_STYLE, HIGHLIGHT_STYLE, 1));
        }
    }

    /**
     * Parses {@code _highlighted_} spans and wraps text cleanly across both CJK and Latin words.
     */
    public static List<Component> formatWrapped(String raw, Style primary, Style highlight, int indentSpaces) {
        List<Component> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc != null ? mc.font : null;
        String indent = indentSpaces > 0 ? " ".repeat(indentSpaces) : "";
        int indentPx = indent.isEmpty() ? 0 : measure(font, indent);
        int limitPx = Math.max(40, MAX_WRAP_PX - indentPx);

        for (String paragraph : raw.split("\\r?\\n", -1)) {
            if (paragraph.isEmpty()) continue;
            List<Segment> segments = parseUnderscoreSegments(paragraph);
            MutableComponent line = indent.isEmpty() ? Component.empty() : Component.literal(indent).withStyle(primary);
            int linePx = 0;

            for (Segment seg : segments) {
                Style st = seg.highlighted ? highlight : primary;
                List<String> tokens = tokenizeWrapUnits(seg.text);
                for (String tok : tokens) {
                    int tokPx = measure(font, tok);
                    if (linePx > 0 && linePx + tokPx > limitPx) {
                        out.add(line);
                        line = indent.isEmpty() ? Component.empty() : Component.literal(indent).withStyle(primary);
                        linePx = 0;
                        String trimmed = tok.stripLeading();
                        if (trimmed.isEmpty()) continue;
                        tok = trimmed;
                        tokPx = measure(font, tok);
                    }
                    line.append(Component.literal(tok).withStyle(st));
                    linePx += tokPx;
                }
            }
            if (linePx > 0) out.add(line);
        }
        return out;
    }

    private record Segment(String text, boolean highlighted) {}

    private static List<Segment> parseUnderscoreSegments(String s) {
        List<Segment> out = new ArrayList<>();
        boolean hi = false;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '_') {
                if (!cur.isEmpty()) {
                    out.add(new Segment(cur.toString(), hi));
                    cur.setLength(0);
                }
                hi = !hi;
            } else {
                cur.append(c);
            }
        }
        if (!cur.isEmpty()) out.add(new Segment(cur.toString(), hi));
        return out;
    }

    private static List<String> tokenizeWrapUnits(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isCjkOrBreakable(c)) {
                if (!word.isEmpty()) {
                    out.add(word.toString());
                    word.setLength(0);
                }
                out.add(String.valueOf(c));
            } else if (Character.isWhitespace(c)) {
                word.append(c);
                out.add(word.toString());
                word.setLength(0);
            } else {
                word.append(c);
            }
        }
        if (!word.isEmpty()) out.add(word.toString());
        return out;
    }

    private static boolean isCjkOrBreakable(char c) {
        Character.UnicodeBlock b = Character.UnicodeBlock.of(c);
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || b == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }

    private static int measure(Font font, String s) {
        if (font != null) return font.width(s);
        int px = 0;
        for (int i = 0; i < s.length(); i++) px += isCjkOrBreakable(s.charAt(i)) ? 9 : 6;
        return px;
    }
}
