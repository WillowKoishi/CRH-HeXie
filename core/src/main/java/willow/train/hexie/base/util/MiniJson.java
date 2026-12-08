package willow.train.hexie.base.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compact zero-dependency RFC 8259 JSON parser and immutable DOM for pure-Java `:core`
 * model importers ({@code .bbmodel}, Minecraft {@code .json}, {@code .gltf}/{@code .glb}).
 */
public final class MiniJson {
    public static final int MAX_DEPTH = 128;

    private MiniJson() {}

    public sealed interface Value permits Obj, Arr, Str, Num, Bool, Null {
        default boolean isObj() { return this instanceof Obj; }
        default boolean isArr() { return this instanceof Arr; }
        default boolean isNull() { return this instanceof Null; }
        default boolean isPrimitive() { return this instanceof Str || this instanceof Num || this instanceof Bool; }
        default Obj asObj() { return (Obj) this; }
        default Arr asArr() { return (Arr) this; }
        default String asString() {
            if (this instanceof Str s) return s.value();
            if (this instanceof Num n) return n.raw();
            if (this instanceof Bool b) return Boolean.toString(b.value());
            return "";
        }
        default double asDouble() {
            if (this instanceof Num n) return n.value();
            if (this instanceof Str s) return Double.parseDouble(s.value());
            throw new IllegalStateException("Not a number: " + this);
        }
        default float asFloat() { return (float) asDouble(); }
        default int asInt() { return (int) asDouble(); }
        default boolean asBoolean() {
            if (this instanceof Bool b) return b.value();
            if (this instanceof Str s) return Boolean.parseBoolean(s.value());
            throw new IllegalStateException("Not a boolean: " + this);
        }
    }

    public record Obj(Map<String, Value> entries) implements Value {
        public static final Obj EMPTY = new Obj(Map.of());
        public Obj { entries = Collections.unmodifiableMap(entries); }
        public boolean has(String key) { return entries.containsKey(key); }
        public Value get(String key) { return entries.get(key); }
        public Obj getObj(String key) { Value v = entries.get(key); return v instanceof Obj o ? o : null; }
        public Arr getArr(String key) { Value v = entries.get(key); return v instanceof Arr a ? a : null; }
        public String getString(String key, String fallback) {
            Value v = entries.get(key);
            if (v == null || v.isNull() || !v.isPrimitive()) return fallback;
            return v.asString();
        }
        public int getInt(String key, int fallback) {
            Value v = entries.get(key);
            if (v == null || v.isNull()) return fallback;
            try { return v.asInt(); } catch (Exception e) { return fallback; }
        }
        public float getFloat(String key, float fallback) {
            Value v = entries.get(key);
            if (v == null || v.isNull()) return fallback;
            try { return v.asFloat(); } catch (Exception e) { return fallback; }
        }
        public boolean getBoolean(String key, boolean fallback) {
            Value v = entries.get(key);
            if (v == null || v.isNull()) return fallback;
            try { return v.asBoolean(); } catch (Exception e) { return fallback; }
        }
    }

    public record Arr(List<Value> items) implements Value {
        public static final Arr EMPTY = new Arr(List.of());
        public Arr { items = List.copyOf(items); }
        public int size() { return items.size(); }
        public Value get(int index) { return items.get(index); }
        public Obj getObj(int index) { return items.get(index).asObj(); }
    }

    public record Str(String value) implements Value {}
    public record Num(double value, String raw) implements Value {}
    public record Bool(boolean value) implements Value {}
    public record Null() implements Value { public static final Null INSTANCE = new Null(); }

    public static Value parse(String text) throws IOException {
        if (text == null) throw new IOException("Null JSON input");
        Parser p = new Parser(text);
        Value v = p.parseValue();
        p.skipWs();
        return v;
    }

    public static Obj parseObject(String text) throws IOException {
        Value v = parse(text);
        if (!(v instanceof Obj o)) throw new IOException("Expected JSON object");
        return o;
    }

    private static final class Parser {
        private final String s;
        private final int len;
        private int pos;
        private int depth;

        Parser(String s) {
            this.s = s;
            this.len = s.length();
            if (len > 0 && s.charAt(0) == '\uFEFF') this.pos = 1;
        }

        void skipWs() {
            while (pos < len) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }

        Value parseValue() throws IOException {
            skipWs();
            if (pos >= len) throw new IOException("Unexpected end of JSON");
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> new Str(parseString());
                case 't' -> parseLiteral("true", new Bool(true));
                case 'f' -> parseLiteral("false", new Bool(false));
                case 'n' -> parseLiteral("null", Null.INSTANCE);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield parseNumber();
                    throw new IOException("Unexpected char '" + c + "' at offset " + pos);
                }
            };
        }

        private Obj parseObject() throws IOException {
            if (depth >= MAX_DEPTH) {
                throw new IOException("JSON nesting depth exceeds " + MAX_DEPTH);
            }
            depth++;
            try {
                pos++; // '{'
                Map<String, Value> map = new LinkedHashMap<>();
                skipWs();
                if (pos < len && s.charAt(pos) == '}') {
                    pos++;
                    return new Obj(map);
                }
                while (pos < len) {
                    skipWs();
                    if (pos >= len || s.charAt(pos) != '"') throw new IOException("Expected object key at " + pos);
                    String key = parseString();
                    skipWs();
                    if (pos >= len || s.charAt(pos) != ':') throw new IOException("Expected ':' at " + pos);
                    pos++;
                    map.put(key, parseValue());
                    skipWs();
                    if (pos >= len) throw new IOException("Unterminated JSON object");
                    char sep = s.charAt(pos++);
                    if (sep == '}') return new Obj(map);
                    if (sep != ',') throw new IOException("Expected ',' or '}' at " + (pos - 1));
                }
                throw new IOException("Unterminated JSON object");
            } finally {
                depth--;
            }
        }

        private Arr parseArray() throws IOException {
            if (depth >= MAX_DEPTH) {
                throw new IOException("JSON nesting depth exceeds " + MAX_DEPTH);
            }
            depth++;
            try {
                pos++; // '['
                List<Value> list = new ArrayList<>();
                skipWs();
                if (pos < len && s.charAt(pos) == ']') {
                    pos++;
                    return new Arr(list);
                }
                while (pos < len) {
                    list.add(parseValue());
                    skipWs();
                    if (pos >= len) throw new IOException("Unterminated JSON array");
                    char sep = s.charAt(pos++);
                    if (sep == ']') return new Arr(list);
                    if (sep != ',') throw new IOException("Expected ',' or ']' at " + (pos - 1));
                }
                throw new IOException("Unterminated JSON array");
            } finally {
                depth--;
            }
        }

        private String parseString() throws IOException {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < len) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= len) throw new IOException("Unterminated escape");
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > len) throw new IOException("Invalid unicode escape at " + pos);
                            int codeUnit = 0;
                            for (int i = 0; i < 4; i++) {
                                char h = s.charAt(pos + i);
                                int digit;
                                if (h >= '0' && h <= '9') digit = h - '0';
                                else if (h >= 'a' && h <= 'f') digit = 10 + (h - 'a');
                                else if (h >= 'A' && h <= 'F') digit = 10 + (h - 'A');
                                else throw new IOException("Invalid unicode escape at " + pos);
                                codeUnit = (codeUnit << 4) | digit;
                            }
                            sb.append((char) codeUnit);
                            pos += 4;
                        }
                        default -> throw new IOException("Invalid escape \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IOException("Unterminated JSON string");
        }

        private Num parseNumber() throws IOException {
            int start = pos;
            if (pos < len && s.charAt(pos) == '-') pos++;
            while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            if (pos < len && s.charAt(pos) == '.') {
                pos++;
                while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            if (pos < len && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                pos++;
                if (pos < len && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            String raw = s.substring(start, pos);
            try {
                double val = Double.parseDouble(raw);
                if (!Double.isFinite(val)) {
                    throw new IOException("Non-finite number: " + raw);
                }
                return new Num(val, raw);
            } catch (NumberFormatException ex) {
                throw new IOException("Invalid number: " + raw, ex);
            }
        }

        private Value parseLiteral(String expected, Value result) throws IOException {
            if (!s.startsWith(expected, pos)) throw new IOException("Expected " + expected + " at " + pos);
            pos += expected.length();
            return result;
        }
    }
}
