package willow.train.hexie.custom.workbench;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.base.util.MiniJson.Arr;
import willow.train.hexie.base.util.MiniJson.Obj;

/** A glTF document and its bounded, little-endian buffer views. */
final class GltfBuffers {
    private static final Logger LOG = Logger.getLogger(GltfBuffers.class.getName());
    private static final int MAX_ACCESSOR_COUNT = 2_000_000;
    private static final int BYTE = 5120, UBYTE = 5121, SHORT = 5122, USHORT = 5123, UINT = 5125, FLOAT = 5126;

    final Obj root;
    private final Path directory;
    private final Arr views;
    private final Arr accessors;
    private final ByteBuffer[] buffers;

    static GltfBuffers read(Path file, Path dir, boolean binary) throws IOException {
        if (!binary) return new GltfBuffers(MiniJson.parseObject(Files.readString(file)), dir, null);
        byte[] bytes = Files.readAllBytes(file);
        var src = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (src.remaining() < 20 || src.getInt() != 0x46546C67 || src.getInt() != 2 || src.getInt() != bytes.length) {
            throw new IOException("无效的 GLB 2.0 文件头");
        }
        Obj json = null;
        ByteBuffer bin = null;
        while (src.hasRemaining()) {
            if (src.remaining() < 8) throw new IOException("GLB 数据块头不完整");
            int len = src.getInt(), type = src.getInt();
            if (len < 0 || len > src.remaining()) throw new IOException("GLB 数据块长度错误");
            if (type == 0x4E4F534A) {
                json = MiniJson.parseObject(new String(bytes, src.position(), len, StandardCharsets.UTF_8));
            } else if (type == 0x004E4942) {
                bin = src.slice(src.position(), len);
            }
            src.position(src.position() + len);
        }
        if (json == null) throw new IOException("GLB 缺少 JSON 数据块");
        return new GltfBuffers(json, dir, bin);
    }

    private GltfBuffers(Obj root, Path directory, ByteBuffer bin) {
        this.root = root;
        this.directory = directory;
        views = array(root, "bufferViews");
        accessors = array(root, "accessors");
        Arr sources = array(root, "buffers");
        buffers = new ByteBuffer[Math.max(sources.size(), bin == null ? 0 : 1)];
        if (bin != null) buffers[0] = bin;
        for (int i = 0; i < sources.size(); i++) {
            Obj obj = object(sources, i);
            String uri = obj.getString("uri", "");
            ByteBuffer data = uri.isEmpty() ? buffers[i] : load(uri);
            if (data == null) continue;
            int length = obj.getInt("byteLength", data.limit());
            buffers[i] = length < 0 ? null : data.slice(0, Math.min(data.limit(), length));
        }
    }

    static Arr array(Obj obj, String name) {
        Arr arr = obj.getArr(name);
        return arr != null ? arr : Arr.EMPTY;
    }

    static Obj object(Arr arr, int i) {
        return i >= 0 && i < arr.size() && arr.get(i) instanceof Obj obj ? obj : Obj.EMPTY;
    }

    private ByteBuffer load(String uri) {
        if (uri.isEmpty()) return null;
        try {
            if (uri.startsWith("data:")) {
                int comma = uri.indexOf(',');
                if (comma >= 0) return ByteBuffer.wrap(Base64.getDecoder().decode(uri.substring(comma + 1)));
            } else if (directory != null) {
                Path target = directory.resolve(uri).normalize();
                if (Files.isRegularFile(target)) return ByteBuffer.wrap(Files.readAllBytes(target));
            }
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            LOG.log(Level.FINE, "Cannot read a glTF resource", e);
        }
        return null;
    }

    private ByteBuffer view(Obj def) {
        if (def == Obj.EMPTY) return null;
        int index = def.getInt("buffer", 0);
        if (index < 0 || index >= buffers.length || buffers[index] == null) return null;
        ByteBuffer src = buffers[index];
        int start = def.getInt("byteOffset", 0);
        if (start < 0 || start > src.limit()) return null;
        int size = def.getInt("byteLength", src.limit() - start);
        if (size < 0 || size > src.limit() - start) return null;
        return src.slice(start, size).order(ByteOrder.LITTLE_ENDIAN);
    }

    byte[] image(Obj image) {
        ByteBuffer source = image.has("bufferView")
                ? view(object(views, image.getInt("bufferView", -1))) : load(image.getString("uri", ""));
        if (source == null || !source.hasRemaining()) return null;
        if (source.hasArray() && source.array().length == source.remaining()) return source.array();
        byte[] bytes = new byte[source.remaining()];
        source.get(bytes);
        return bytes;
    }

    /** Each read stays inside the declared view, even for interleaved vertex attributes. */
    record Accessor(ByteBuffer bytes, int count, int stride, int type, int width, boolean normalized) {
        int index(int i) {
            int p = i * stride;
            return switch (type) {
                case UBYTE -> Byte.toUnsignedInt(bytes.get(p));
                case USHORT -> Short.toUnsignedInt(bytes.getShort(p));
                default -> bytes.getInt(p);
            };
        }

        float value(int i, int component) {
            int p = i * stride + component * width;
            if (type == FLOAT) return bytes.getFloat(p);
            int raw = switch (type) {
                case BYTE -> bytes.get(p);
                case UBYTE -> Byte.toUnsignedInt(bytes.get(p));
                case SHORT -> bytes.getShort(p);
                case USHORT -> Short.toUnsignedInt(bytes.getShort(p));
                default -> throw new IllegalStateException("Unknown glTF attribute component");
            };
            if (!normalized) return raw;
            return switch (type) {
                case BYTE -> Math.max(-1f, raw / 127f);
                case UBYTE -> raw / 255f;
                case SHORT -> Math.max(-1f, raw / 32767f);
                default -> raw / 65535f;
            };
        }
    }

    Accessor accessor(int index, int components) {
        Obj def = object(accessors, index);
        int count = def.getInt("count", 0);
        if (count < 1 || count > MAX_ACCESSOR_COUNT) return null;
        String shape = components == 1 ? "SCALAR" : components == 2 ? "VEC2" : "VEC3";
        if (!shape.equals(def.getString("type", shape))) return null;
        int type = def.getInt("componentType", components == 1 ? USHORT : FLOAT);
        int width = switch (type) {
            case BYTE, UBYTE -> 1;
            case SHORT, USHORT -> 2;
            case UINT, FLOAT -> 4;
            default -> 0;
        };
        if (width == 0) return null;
        if (components == 1 ? (type != UBYTE && type != USHORT && type != UINT) : type == UINT) return null;
        Obj layout = object(views, def.getInt("bufferView", -1));
        ByteBuffer view = view(layout);
        if (view == null) return null;
        int start = def.getInt("byteOffset", 0);
        int size = components * width;
        int stride = layout.getInt("byteStride", size);
        if (start < 0 || stride < size || start + (long) (count - 1) * stride + size > view.limit()) return null;
        return new Accessor(view.slice(start, view.limit() - start).order(ByteOrder.LITTLE_ENDIAN),
                count, stride, type, width, def.getBoolean("normalized", false));
    }
}
