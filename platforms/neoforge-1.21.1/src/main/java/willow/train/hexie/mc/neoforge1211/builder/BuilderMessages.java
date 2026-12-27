package willow.train.hexie.mc.neoforge1211.builder;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.network.PacketIO;
import willow.train.hexie.base.text.DisplayText;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.mc.neoforge1211.builder.BuilderNetworkHandlers.ClientSink;

/** Builder menu wire formats. Optional fields were appended to older packets in the order below. */
final class BuilderMessages {
    private static final int MAX_ARGS = 8;
    private static final int LONG_LIST_TEXT = Integer.MIN_VALUE;

    private BuilderMessages() {}

    record Menu(int id, BlockPos pos) {
        static Menu read(DataInputStream in) throws IOException {
            return new Menu(in.readInt(), new BlockPos(in.readInt(), in.readInt(), in.readInt()));
        }

        void write(DataOutputStream out) throws IOException {
            out.writeInt(id);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
        }
    }

    record Offset(int x, int y, int z) {
        static final Offset ZERO = new Offset(0, 0, 0);

        Offset {
            x = clamp(x);
            y = clamp(y);
            z = clamp(z);
        }

        private static int clamp(int coordinate) {
            return Math.clamp(coordinate, CarriageAssemblyBench.MIN_OFFSET, CarriageAssemblyBench.MAX_OFFSET);
        }

        static Offset of(CarriageAssemblyBench bench) {
            return new Offset(bench.offsetX(), bench.offsetY(), bench.offsetZ());
        }
    }

    record Settings(String title, int floor, int width, int height, int length, @Nullable Boolean xAxis,
                    @Nullable String trainName, @Nullable Offset offset) {
        static Settings edit(String title, int floor, int width, int height, int length,
                             boolean xAxis, String trainName, Offset offset) {
            return new Settings(title == null ? "" : title.trim(), floor, width, height, length,
                    xAxis, TrainName.normalize(trainName), offset);
        }

        static Settings of(CarriageAssemblyBench bench) {
            return new Settings(bench.carriageTitle(), bench.floorHeight(), bench.widthX(), bench.heightY(),
                    bench.lengthZ(), AssemblyBenchMenu.isXAxis(bench.benchFacing()), bench.trainName(), Offset.of(bench));
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(title);
            out.writeInt(floor);
            out.writeInt(width);
            out.writeInt(height);
            out.writeInt(length);
            if (xAxis == null) return;
            out.writeBoolean(xAxis);
            if (trainName == null) return;
            out.writeUTF(trainName);
            if (offset == null) return;
            out.writeInt(offset.x);
            out.writeInt(offset.y);
            out.writeInt(offset.z);
        }

        static Settings read(DataInputStream in) throws IOException {
            String title = in.readUTF();
            int floor = Math.clamp(in.readInt(), CarriageAssemblyBench.MIN_FLOOR_HEIGHT, CarriageAssemblyBench.MAX_FLOOR_HEIGHT);
            int width = Math.clamp(in.readInt(), CarriageAssemblyBench.MIN_WIDTH_X, CarriageAssemblyBench.MAX_WIDTH_X);
            int height = Math.clamp(in.readInt(), CarriageAssemblyBench.MIN_HEIGHT_Y, CarriageAssemblyBench.MAX_HEIGHT_Y);
            int length = Math.clamp(in.readInt(), CarriageAssemblyBench.MIN_LENGTH_Z, CarriageAssemblyBench.MAX_LENGTH_Z);
            Boolean axis = in.available() == 0 ? null : in.readBoolean();
            String name = in.available() == 0 ? null : in.readUTF();
            // The offset is one field. Never substitute zeroes for part of a truncated triple.
            Offset offset = in.available() == 0 ? null : new Offset(in.readInt(), in.readInt(), in.readInt());
            return new Settings(title, floor, width, height, length, axis, name, offset);
        }

        boolean validEdit() {
            return MediaText.fits(title, CrhArchiveCodec.MAX_TITLE_BYTES)
                    && (trainName == null || trainName.strip().equals(TrainName.normalize(trainName)));
        }
    }

    static void readState(ClientSink sink, DataInputStream in) throws IOException {
        int ordinal = in.readUnsignedByte();
        var states = CarriageAssemblyBench.SlotState.values();
        var state = ordinal < states.length ? states[ordinal] : CarriageAssemblyBench.SlotState.EMPTY;
        int conflicts = in.readInt();
        var s = Settings.read(in);
        var offset = s.offset == null ? Offset.ZERO : s.offset;
        sink.onBenchState(state, conflicts, s.title, s.floor, s.width, s.height, s.length,
                Boolean.TRUE.equals(s.xAxis), TrainName.normalize(s.trainName), offset.x, offset.y, offset.z);
    }

    static void readConfirm(ClientSink sink, DataInputStream in) throws IOException {
        Menu menu = Menu.read(in);
        int request = in.readInt();
        int occupied = Math.max(0, in.readInt());
        int kind = in.available() == 0 ? BuilderNetworkHandlers.CONFIRM_KIND_OVERWRITE_TWO_CLICK : in.readUnsignedByte();
        sink.onBenchOverwriteConfirm(menu.id, menu.pos, request, occupied, kind);
    }

    static void readMorph(ClientSink sink, DataInputStream in) throws IOException {
        Menu menu = Menu.read(in);
        sink.onBenchCreateMorph(menu.id, menu.pos);
    }

    static void writeStatus(DataOutputStream out, boolean success, boolean translated, String text, String[] args)
            throws IOException {
        out.writeBoolean(success);
        out.writeBoolean(translated);
        out.writeUTF(text == null ? "" : text);
        int count = args == null ? 0 : Math.min(MAX_ARGS, args.length);
        out.writeByte(count);
        for (int i = 0; i < count; i++) out.writeUTF(args[i] == null ? "" : args[i]);
    }

    static void readStatus(ClientSink sink, DataInputStream in) throws IOException {
        boolean ok = in.readBoolean();
        boolean translated = in.readBoolean();
        String text = in.readUTF();
        int count = Math.min(MAX_ARGS, in.readUnsignedByte());
        Object[] args = new Object[count];
        for (int i = 0; i < count; i++) args[i] = in.readUTF();
        sink.onStatusMessage(ok, translated ? Component.translatable(text, args) : Component.literal(text));
    }

    static void writeList(DataOutputStream out, List<BlueprintEntry> files) throws IOException {
        int count = files.size();
        // A .crh may contain a title or author longer than DataOutput.writeUTF can represent.
        boolean wide = files.stream().anyMatch(f -> !DisplayText.fitsModifiedUtf(f.fileName())
                || f.title() != null && !DisplayText.fitsModifiedUtf(f.title())
                || f.author() != null && !DisplayText.fitsModifiedUtf(f.author()));
        if (wide) out.writeInt(LONG_LIST_TEXT);
        out.writeInt(count);
        for (int i = 0; i < count; i++) {
            var file = files.get(i);
            writeListText(out, file.fileName(), wide);
            out.writeByte(file.kind().ordinal());
            writeListText(out, file.title(), wide);
            out.writeInt(file.carriageCount());
            out.writeLong(file.fileSizeBytes());
        }
        for (var file : files) writeListText(out, file.author(), wide);
    }

    private static void writeListText(DataOutputStream out, String text, boolean wide) throws IOException {
        if (text == null) text = "";
        if (wide) PacketIO.writeString(out, text);
        else out.writeUTF(text);
    }

    static void readList(ClientSink sink, DataInputStream in) throws IOException {
        int total = in.readInt();
        boolean wide = total == LONG_LIST_TEXT;
        if (wide) total = in.readInt();
        // Each entry requires at least two UTF lengths, a kind, an int and a long.
        if (total < 0 || total > in.available() / (wide ? 21 : 17)) throw new IOException("Invalid blueprint count");
        List<BlueprintEntry> files = new ArrayList<>(total);
        var kinds = CrhArchive.Kind.values();
        for (int i = 0; i < total; i++) {
            String name = wide ? PacketIO.readString(in) : in.readUTF();
            int ordinal = in.readUnsignedByte();
            var kind = ordinal < kinds.length ? kinds[ordinal] : CrhArchive.Kind.CARRIAGE;
            String title = wide ? PacketIO.readString(in) : in.readUTF();
            int cars = in.readInt();
            long size = in.readLong();
            files.add(new BlueprintEntry(name, kind, title, "", cars, size));
        }
        // The optional author table starts after ALL entries, even on older servers with long lists.
        if (wide || in.available() > 0) {
            for (int i = 0; i < total; i++) {
                String author = wide ? PacketIO.readString(in) : in.readUTF();
                var e = files.get(i);
                files.set(i, new BlueprintEntry(e.fileName(), e.kind(), e.title(), author, e.carriageCount(), e.fileSizeBytes()));
            }
        }
        sink.onBlueprintList(files);
    }
}
