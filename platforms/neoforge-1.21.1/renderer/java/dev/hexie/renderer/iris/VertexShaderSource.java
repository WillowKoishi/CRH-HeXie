package dev.hexie.renderer.iris;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A small source-to-source pass for the two vertex input layouts emitted by Iris. */
final class VertexShaderSource {
    enum Input {
        POSITION("iris_Position", "Position", "hexie_Pos"),
        NORMAL("iris_Normal", "Normal", "hexie_Norm"),
        TANGENT("at_tangent", null, "hexie_Tan"),
        COLOR("iris_Color", "Color", "hexie_Color"),
        UV("iris_UV0", "UV0", "hexie_UV0"),
        MID_TEX("mc_midTexCoord", null, "hexie_MidTex"),
        LIGHT("iris_UV2", "UV2", "hexie_UV2");

        final String iris, vanilla, local;

        Input(String iris, String vanilla, String local) {
            this.iris = iris;
            this.vanilla = vanilla;
            this.local = local;
        }

        boolean accepts(String type) {
            return switch (this) {
                case POSITION, NORMAL -> type.equals("vec3");
                case TANGENT -> type.equals("vec4");
                case COLOR -> type.equals("vec3") || type.equals("vec4");
                case UV, MID_TEX -> type.equals("vec2");
                case LIGHT -> type.equals("ivec2") || type.equals("vec2");
            };
        }
    }

    private static final Pattern DIRECTIVE = Pattern.compile(
            "\\G\\s*#\\h*(version|extension)\\h+(\\w+)[^\\r\\n]*(\\r\\n?|\\n|$)");
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+(main)\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
    private static final Pattern DECL = Pattern.compile(
            "(?:\\blayout\\s*\\(([^)]*)\\)\\s*)?\\bin\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+)\\s*;");
    private static final Pattern OCCUPIED = Pattern.compile("\\blocation\\s*=\\s*1[2-5]\\b");
    private static final Pattern COMMENTS = Pattern.compile("//[^\\r\\n]*|/\\*(?s:.*?)\\*/");
    private static final Input[] INPUTS = Input.values();
    private static final Pattern USE = Pattern.compile("\\bstruct\\s*\\w*\\s*\\{[^{}]*}|\\b(?:"
            + Arrays.stream(INPUTS).map(i -> i.vanilla == null ? i.iris : i.iris + "|" + i.vanilla)
                    .collect(Collectors.joining("|")) + ")\\b");

    private record Binding(Input input, String type, int nameStart, int end) {}

    private final boolean fallback;
    private final String source;
    private final String code;
    private final EnumMap<Input, String> types = new EnumMap<>(Input.class);
    private final Map<String, Binding> names = new HashMap<>();

    VertexShaderSource(String source, boolean fallback) {
        this.source = source;
        this.fallback = fallback;
        this.code = maskComments(source);
    }

    String name(Input input) {
        return fallback ? input.vanilla : input.iris;
    }

    boolean has(Input input) {
        return types.containsKey(input);
    }

    String type(Input input) {
        return types.get(input);
    }

    // Offsets in the masked text address the original source, including its exact line endings.
    private static String maskComments(String source) {
        Matcher comments = COMMENTS.matcher(source);
        if (!comments.find()) return source;
        char[] chars = source.toCharArray();
        do {
            Arrays.fill(chars, comments.start(), comments.end(), ' ');
        } while (comments.find());
        return new String(chars);
    }

    private boolean readInputs() {
        Matcher m = DECL.matcher(code);
        while (m.find()) {
            if (m.group(1) != null && OCCUPIED.matcher(m.group(1)).find()) return false;
            String name = m.group(3);
            String type = m.group(2);
            for (Input input : INPUTS) {
                if (!name.equals(name(input)) || !input.accepts(type)) continue;
                if (types.put(input, type) != null) return false;
                names.put(name, new Binding(input, type, m.start(3), m.end()));
                break;
            }
        }
        return has(Input.POSITION);
    }

    StringBuilder redirect(String header) {
        if (code.contains("hexie_Instanced") || code.contains("iris_widen_lines")) return null;
        Matcher main = MAIN.matcher(code);
        if (!main.find() || !readInputs()) return null;
        StringBuilder out = new StringBuilder(source.length() + header.length() + 3200);
        int from = preamble(out, header);
        substitute(out, from, main.start());
        if (source.regionMatches(main.start(), code, main.start(), main.end() - main.start())) {
            out.append("void hexie_orig_main() {");
        } else {
            out.append(source, main.start(), main.start(1)).append("hexie_orig_main")
                    .append(source, main.end(1), main.end());
        }
        substitute(out, main.end(), source.length());
        return out;
    }

    private void substitute(StringBuilder out, int from, int end) {
        Matcher uses = USE.matcher(code).region(from, end);
        while (uses.find()) {
            if (code.charAt(uses.end() - 1) == '}') continue;
            Binding binding = names.get(uses.group());
            if (binding == null || member(uses.start())) continue;
            if (uses.start() == binding.nameStart) {
                // Retain the original attribute declaration for Iris bindings and add a working copy.
                out.append(source, from, binding.end).append('\n').append(binding.type).append(' ')
                        .append(binding.input.local).append(';');
                from = binding.end;
            } else {
                out.append(source, from, uses.start()).append(binding.input.local);
                from = uses.end();
            }
        }
        out.append(source, from, end);
    }

    private boolean member(int at) {
        while (at > 0 && Character.isWhitespace(code.charAt(at - 1))) --at;
        return at > 0 && code.charAt(at - 1) == '.';
    }

    private int preamble(StringBuilder out, String header) {
        int from = 0, end = 0;
        Matcher m = DIRECTIVE.matcher(code);
        while (m.find()) {
            end = m.end();
            if (!m.group(1).equals("version")) continue;
            from = m.start(3);
            out.append(source, 0, from);
            int version;
            try {
                version = Integer.parseInt(m.group(2));
            } catch (NumberFormatException invalid) {
                version = 150;
            }
            if (version < 330) extension(out, "GL_ARB_explicit_attrib_location");
            if (version < 420) {
                extension(out, "GL_ARB_shading_language_420pack");
                // The SSBO extension alone does not expose the readonly qualifier on AMD.
                extension(out, "GL_ARB_shader_image_load_store");
            }
            if (version < 430) extension(out, "GL_ARB_shader_storage_buffer_object");
        }
        out.append(source, from, end).append('\n').append(header);
        return end;
    }

    private void extension(StringBuilder out, String name) {
        if (!code.contains(name)) out.append("\n#extension ").append(name).append(" : enable");
    }
}
