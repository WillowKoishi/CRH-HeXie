package willow.train.hexie.traincontrol.omniconsole;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.*;

/**
 * Pure-Java big-endian binary codec for {@link OmniConsoleConfig} used by {@code OmniConsoleCellData},
 * network packets, NBT persistence, and {@link OmniConsoleShareCode}.
 */
public final class OmniConsoleBinaryCodec {
    public static final int FORMAT_VERSION = 6;
    private static final int LEGACY_VERSION_5 = 5;
    private static final int LEGACY_VERSION_4 = 4;
    private static final int LEGACY_VERSION_1 = 1;
    private static final int BINDING_CREATE = 1;
    private static final int BINDING_SABLE = 2;

    private OmniConsoleBinaryCodec() {}

    public static byte[] encode(OmniConsoleConfig config) throws IOException {
        Objects.requireNonNull(config, "config");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            write(out, config);
        }
        return baos.toByteArray();
    }

    public static OmniConsoleConfig decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            return OmniConsoleConfig.DEFAULT;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            OmniConsoleConfig config = read(in);
            if (in.read() != -1) throw new IOException("Trailing bytes in console configuration");
            return config;
        }
    }

    // Keep the byte-for-byte v4 layout whenever the legacy unsigned fields can hold the counts.
    private static boolean needsWideCounts(OmniConsoleConfig cfg) {
        if (cfg.controls().size() > 0xffff
                || (cfg.customDesk() != null && cfg.customDesk().textureHashes().size() > 0xffff)) return true;
        for (PlacedControl c : cfg.controls()) {
            if (c.buttonBindings().size() > 0xff) return true;
            for (NotchSpec n : c.notches()) if (n.bindings().size() > 0xff) return true;
        }
        return false;
    }

    private static int readWideCount(DataInput in) throws IOException {
        int count = in.readInt();
        if (count < 0) throw new IOException("Negative console list length: " + count);
        // A DataInput can be a GZIP stream. Grow lists only after each complete record is read.
        return count;
    }

    public static void write(DataOutput out, OmniConsoleConfig cfg) throws IOException {
        boolean hasName = cfg.consoleName() != null && !cfg.consoleName().isEmpty();
        boolean wide = hasName || needsWideCounts(cfg);
        int ver = hasName ? FORMAT_VERSION : (wide ? LEGACY_VERSION_5 : LEGACY_VERSION_4);
        out.writeByte(ver);
        writeStr(out, cfg.deskStyleId());
        out.writeByte(cfg.consoleMode().ordinal());
        CustomDeskMeshRef ref = cfg.customDesk();
        out.writeBoolean(ref != null);
        if (ref != null) {
            writeStr(out, ref.meshHash());
            if (wide) out.writeInt(ref.textureHashes().size());
            else out.writeShort(ref.textureHashes().size());
            for (String th : ref.textureHashes()) writeStr(out, th);
            out.writeFloat((float) ref.scale());
            out.writeFloat((float) ref.offsetX());
            out.writeFloat((float) ref.offsetY());
            out.writeFloat((float) ref.offsetZ());
            out.writeFloat((float) ref.yawDeg());
        }
        List<PlacedControl> ctrls = cfg.controls();
        if (wide) out.writeInt(ctrls.size());
        else out.writeShort(ctrls.size());
        for (PlacedControl c : ctrls) {
            writeControl(out, c, wide);
        }
        List<PlacedSeat> seats = cfg.seats();
        out.writeByte(seats.size());
        for (PlacedSeat s : seats) {
            writeStr(out, s.uid());
            writeStr(out, s.seatStyleId());
            out.writeFloat((float) s.pos().x());
            out.writeFloat((float) s.pos().y());
            out.writeFloat((float) s.pos().z());
            out.writeFloat((float) s.yawDeg());
            out.writeFloat((float) s.eyeHeight());
        }
        if (hasName) {
            writeStr(out, cfg.consoleName());
        }
    }

    public static OmniConsoleConfig read(DataInput in) throws IOException {
        int ver = in.readUnsignedByte();
        if (ver < LEGACY_VERSION_1 || ver > FORMAT_VERSION) {
            throw new IOException("Unsupported OmniConsoleConfig version: " + ver);
        }
        String deskStyleId = readStr(in, 64);
        OutputMode consoleMode = ver >= 2
                ? readEnum(OutputMode.values(), in.readUnsignedByte(), OutputMode.TRAIN)
                : null;
        CustomDeskMeshRef ref = null;
        if (in.readBoolean()) {
            String meshHash = readStr(in, 128);
            int texCount = ver >= 5 ? readWideCount(in) : in.readUnsignedShort();
            List<String> texHashes = new ArrayList<>();
            for (int i = 0; i < texCount; i++) texHashes.add(readStr(in, 128));
            double scale = in.readFloat();
            double ox = in.readFloat();
            double oy = in.readFloat();
            double oz = in.readFloat();
            double yaw = in.readFloat();
            ref = new CustomDeskMeshRef(meshHash, texHashes, scale, ox, oy, oz, yaw);
        }
        int ctrlCount = ver >= 5 ? readWideCount(in) : in.readUnsignedShort();
        List<PlacedControl> ctrls = new ArrayList<>();
        for (int i = 0; i < ctrlCount; i++) {
            ctrls.add(repairPresetMount(deskStyleId, readControl(in, ver)));
        }
        if (consoleMode == null) {
            // Legacy v1 compatibility: default to REDSTONE only if every interactive control was REDSTONE
            boolean anyInteractive = false;
            boolean allRedstone = true;
            for (PlacedControl c : ctrls) {
                if (c.kind() == ControlKind.DMI) continue;
                anyInteractive = true;
                if (c.outputMode() != OutputMode.REDSTONE) {
                    allRedstone = false;
                    break;
                }
            }
            consoleMode = (anyInteractive && allRedstone) ? OutputMode.REDSTONE : OutputMode.TRAIN;
        }
        List<PlacedSeat> seats = List.of();
        if (ver >= 3) {
            int seatCount = in.readUnsignedByte();
            if (seatCount > OmniConsoleConfig.MAX_SEATS) {
                throw new IOException("Too many placed seats: " + seatCount);
            }
            if (seatCount > 0) {
                List<PlacedSeat> sList = new ArrayList<>(seatCount);
                for (int i = 0; i < seatCount; i++) {
                    String sUid = readStr(in, 64);
                    String sStyle = readStr(in, 64);
                    Vec sPos = new Vec(in.readFloat(), in.readFloat(), in.readFloat());
                    double sYaw = in.readFloat();
                    double sEye = in.readFloat();
                    sList.add(new PlacedSeat(sUid, sStyle, sPos, sYaw, sEye));
                }
                seats = sList;
            }
        }
        String consoleName = ver >= 6 ? readStr(in, OmniConsoleConfig.MAX_CONSOLE_NAME_LENGTH) : "";
        return new OmniConsoleConfig(deskStyleId, consoleMode, ref, ctrls, seats, consoleName);
    }

    /**
     * Old saves, carriage payloads and share codes have no preset identifier. Match only the original
     * preset UID and unedited mount (positions are stored as floats), retaining bindings and appearance.
     */
    private static PlacedControl repairPresetMount(String desk, PlacedControl c) {
        if (c.rotDeg() != 0.0) return c;
        if (OmniConsoleCatalog.DESK_MINI_LOCO_A.equals(desk) && c.kind() == ControlKind.DMI
                && "p_dmi".equals(c.uid()) && c.scale() == 0.75
                && c.pos().equals(new Vec(0.5, 1.135f, 0.425f))) {
            Vec oldNormal = new Vec(0.0, 0.316, 0.949);
            if (c.normal().subtract(oldNormal.scale(1.0 / oldNormal.length())).lengthSquared() < 1e-12) {
                return c.withPose(OmniConsoleCatalog.MINI_DMI_CENTER, OmniConsoleCatalog.MINI_DMI_NORMAL,
                        c.rotDeg(), c.scale());
            }
        }
        if (OmniConsoleCatalog.DESK_CRH1A.equals(desk) && c.kind() == ControlKind.BUTTON
                && c.scale() == 1.0 && c.normal().y() == 1.0) {
            if ("p_dl".equals(c.uid()) && c.pos().equals(new Vec(-0.35f, 0.875, 0.75))) {
                return c.withPose(OmniConsoleCatalog.CRH1A_LEFT_DOOR_BUTTON, c.normal(), c.rotDeg(), c.scale());
            }
            if ("p_dr".equals(c.uid()) && c.pos().equals(new Vec(1.35f, 0.875, 0.75))) {
                return c.withPose(OmniConsoleCatalog.CRH1A_RIGHT_DOOR_BUTTON, c.normal(), c.rotDeg(), c.scale());
            }
        }
        return c;
    }

    private static void writeControl(DataOutput out, PlacedControl c, boolean wide) throws IOException {
        writeStr(out, c.uid());
        writeStr(out, c.partId());
        out.writeByte(c.kind().ordinal());
        writeStr(out, c.name());
        out.writeFloat((float) c.pos().x());
        out.writeFloat((float) c.pos().y());
        out.writeFloat((float) c.pos().z());
        out.writeFloat((float) c.normal().x());
        out.writeFloat((float) c.normal().y());
        out.writeFloat((float) c.normal().z());
        out.writeFloat((float) c.rotDeg());
        out.writeFloat((float) c.scale());
        out.writeByte(c.outputMode().ordinal());

        switch (c.kind()) {
            case HANDLE -> {
                out.writeByte(c.notches().size());
                out.writeByte(c.defaultNotch());
                out.writeInt(c.keyUpCode());
                out.writeInt(c.keyDownCode());
                for (NotchSpec n : c.notches()) {
                    writeStr(out, n.name());
                    out.writeByte(n.action().ordinal());
                    out.writeFloat((float) n.param());
                    out.writeByte(n.returnTo());
                    writeBindings(out, n.bindings(), wide);
                }
            }
            case BUTTON -> {
                out.writeByte(c.buttonColor().ordinal());
                out.writeByte(c.pressMode().ordinal());
                out.writeByte(c.buttonAction().ordinal());
                out.writeFloat((float) c.buttonParam());
                out.writeInt(c.keyCode());
                writeBindings(out, c.buttonBindings(), wide);
            }
            case DMI -> {
                out.writeBoolean(c.darkShell());
                writeStr(out, c.dmiSystem());
            }
        }
    }

    private static PlacedControl readControl(DataInput in, int ver) throws IOException {
        String uid = readStr(in, 64);
        String partId = readStr(in, 64);
        ControlKind kind = readEnum(ControlKind.values(), in.readUnsignedByte(), ControlKind.HANDLE);
        String name = readStr(in, 64);
        Vec pos = new Vec(in.readFloat(), in.readFloat(), in.readFloat());
        Vec normal = new Vec(in.readFloat(), in.readFloat(), in.readFloat());
        double rotDeg = in.readFloat();
        double scale = in.readFloat();
        OutputMode outputMode = readEnum(OutputMode.values(), in.readUnsignedByte(), OutputMode.TRAIN);

        List<NotchSpec> notches = List.of();
        int defaultNotch = 0;
        int keyUp = 0, keyDown = 0;
        ButtonColor btnColor = ButtonColor.RED;
        ButtonPressMode pressMode = ButtonPressMode.MOMENTARY;
        TrainAction btnAction = TrainAction.NONE;
        double btnParam = 1.0;
        List<RedstoneBinding> btnBindings = List.of();
        int keyCode = 0;
        boolean darkShell = false;
        String dmiSystem = "ctcs2_200h";

        switch (kind) {
            case HANDLE -> {
                int nCount = in.readUnsignedByte();
                if (nCount > OmniConsoleConfig.MAX_NOTCHES) {
                    throw new IOException("Too many notches: " + nCount);
                }
                defaultNotch = in.readUnsignedByte();
                keyUp = in.readInt();
                keyDown = in.readInt();
                List<NotchSpec> list = new ArrayList<>(nCount);
                for (int i = 0; i < nCount; i++) {
                    String nName = readStr(in, 64);
                    TrainAction act = readEnum(TrainAction.values(), in.readUnsignedByte(), TrainAction.NONE);
                    double param = in.readFloat();
                    int ret = in.readByte();
                    List<RedstoneBinding> binds = readBindings(in, ver);
                    list.add(new NotchSpec(nName, act, param, ret, binds));
                }
                notches = list;
            }
            case BUTTON -> {
                btnColor = readEnum(ButtonColor.values(), in.readUnsignedByte(), ButtonColor.RED);
                pressMode = readEnum(ButtonPressMode.values(), in.readUnsignedByte(), ButtonPressMode.MOMENTARY);
                btnAction = readEnum(TrainAction.values(), in.readUnsignedByte(), TrainAction.NONE);
                btnParam = ver >= 4 ? in.readFloat() : 1.0;
                keyCode = in.readInt();
                btnBindings = readBindings(in, ver);
            }
            case DMI -> {
                darkShell = in.readBoolean();
                dmiSystem = readStr(in, 64);
            }
        }
        return new PlacedControl(uid, partId, kind, name, pos, normal, rotDeg, scale, outputMode,
                notches, defaultNotch, keyUp, keyDown, btnColor, pressMode, btnAction, btnParam, btnBindings,
                keyCode, darkShell, dmiSystem);
    }

    private static void writeBindings(DataOutput out, List<RedstoneBinding> bindings, boolean wide) throws IOException {
        if (wide) out.writeInt(bindings.size());
        else out.writeByte(bindings.size());
        for (RedstoneBinding b : bindings) {
            if (b instanceof CreateLinkBinding cl) {
                out.writeByte(BINDING_CREATE);
                writeStr(out, cl.freqItem1());
                writeStr(out, cl.freqItem2());
                out.writeByte(cl.strength());
            } else if (b instanceof SableChannelBinding sb) {
                out.writeByte(BINDING_SABLE);
                out.writeByte(sb.channel());
                out.writeByte(sb.strength());
            }
        }
    }

    private static List<RedstoneBinding> readBindings(DataInput in, int ver) throws IOException {
        int count = ver >= 5 ? readWideCount(in) : in.readUnsignedByte();
        if (count == 0) return List.of();
        List<RedstoneBinding> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int tag = in.readUnsignedByte();
            if (tag == BINDING_CREATE) {
                String f1 = readStr(in, 128);
                String f2 = readStr(in, 128);
                int str = in.readUnsignedByte();
                out.add(new CreateLinkBinding(f1, f2, str));
            } else if (tag == BINDING_SABLE) {
                int ch = in.readUnsignedByte();
                int str = in.readUnsignedByte();
                out.add(new SableChannelBinding(ch, str));
            } else {
                throw new IOException("Unknown redstone binding tag: " + tag);
            }
        }
        return out;
    }

    private static void writeStr(DataOutput out, String s) throws IOException {
        byte[] bytes = s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readStr(DataInput in, int maxBytes) throws IOException {
        int len = in.readUnsignedShort();
        if (len > maxBytes * 4) throw new IOException("String length exceeds cap: " + len);
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }

    private static <E extends Enum<E>> E readEnum(E[] values, int ord, E fallback) {
        return ord >= 0 && ord < values.length ? values[ord] : fallback;
    }
}
