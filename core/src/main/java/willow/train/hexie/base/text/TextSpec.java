package willow.train.hexie.base.text;

import java.util.List;
import java.util.Objects;

/**
 * Pure-Java localized text representation decoupled from Minecraft's Component.
 * Platform compatibility layers render this directly to native Component instances.
 */
public sealed interface TextSpec permits TextSpec.Literal, TextSpec.Translatable, TextSpec.Compound {

    static TextSpec literal(String text) {
        return new Literal(text);
    }

    static TextSpec translatable(String key, Object... args) {
        return new Translatable(key, List.of(args));
    }

    static TextSpec empty() {
        return Literal.EMPTY;
    }

    static TextSpec concat(TextSpec... parts) {
        return new Compound(List.of(parts));
    }

    record Literal(String text) implements TextSpec {
        public static final Literal EMPTY = new Literal("");

        public Literal {
            Objects.requireNonNull(text, "text");
        }
    }

    record Translatable(String key, List<Object> args) implements TextSpec {
        public Translatable {
            Objects.requireNonNull(key, "key");
            args = List.copyOf(args);
        }
    }

    record Compound(List<TextSpec> parts) implements TextSpec {
        public Compound {
            parts = List.copyOf(parts);
        }
    }
}
