package willow.train.hexie.mc.forge1201.signage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import willow.train.hexie.base.network.PacketIO;
import willow.train.hexie.base.text.DisplayText;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PassengerCarriageNumber;

/**
 * Pure-V3 Z8 Signage &amp; PIS C2S network handlers over {@link HexieCore#network()}.
 * Replaces all 7 legacy sign/marking update packets with container-validated server handlers.
 */
public final class SignageNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Signage-Net");

    public static final PacketId CARRIAGE_TYPE_SIGN_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/carriage_type_sign_update");
    public static final PacketId CARRIAGE_NO_SIGN_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/carriage_no_sign_update");
    public static final PacketId LACQUERED_BOARD_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/lacquered_board_update");
    public static final PacketId TRAIN_SPEED_SIGN_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/train_speed_sign_update");
    public static final PacketId CARRIAGE_NUMBER_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/carriage_number_update");
    public static final PacketId PANEL_TEXT_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/panel_text_update");
    public static final PacketId CARRIAGE_MARKING_UPDATE =
            new PacketId(HexieCore.MOD_ID, "signage/carriage_marking_update");

    private static volatile boolean registered;

    private SignageNetworkHandlers() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(CARRIAGE_TYPE_SIGN_UPDATE, SignageNetworkHandlers::handleCarriageTypeSign);
        registerC2S(CARRIAGE_NO_SIGN_UPDATE, SignageNetworkHandlers::handleCarriageNoSign);
        registerC2S(LACQUERED_BOARD_UPDATE, SignageNetworkHandlers::handleLacqueredBoard);
        registerC2S(TRAIN_SPEED_SIGN_UPDATE, SignageNetworkHandlers::handleTrainSpeedSign);
        registerC2S(CARRIAGE_NUMBER_UPDATE, SignageNetworkHandlers::handleCarriageNumber);
        registerC2S(PANEL_TEXT_UPDATE, SignageNetworkHandlers::handlePanelText);
        registerC2S(CARRIAGE_MARKING_UPDATE, SignageNetworkHandlers::handleCarriageMarking);
    }

    @FunctionalInterface
    private interface PlayerHandler {
        void handle(ServerPlayer player, byte[] payload);
    }

    private static void registerC2S(PacketId id, PlayerHandler handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player != null) handler.handle(player, payload);
        });
    }

    public static void sendCarriageTypeSignUpdate(int containerId, BlockPos pos, String[] fields, int color) {
        sendEncoded(CARRIAGE_TYPE_SIGN_UPDATE, out -> {
            out.writeInt(containerId);
            writePos(out, pos);
            for (int i = 0; i < 5; i++) out.writeUTF(fields != null && i < fields.length && fields[i] != null ? fields[i] : "");
            out.writeInt(color & 0xFFFFFF);
        });
    }

    public static void sendCarriageNoSignUpdate(int containerId, BlockPos pos, String message, int color, boolean left) {
        sendEncoded(CARRIAGE_NO_SIGN_UPDATE, out -> {
            out.writeInt(containerId);
            writePos(out, pos);
            out.writeUTF(message == null ? "" : message);
            out.writeInt(color & 0xFFFFFF);
            out.writeBoolean(left);
        });
    }

    public static void sendLacqueredBoardUpdate(int containerId, BlockPos pos, String[] messages,
                                                double xOffset, int beltColor, int textColor, int pinyinColor) {
        sendEncoded(LACQUERED_BOARD_UPDATE, out -> {
            out.writeInt(containerId);
            writePos(out, pos);
            int count = messages == null ? 0 : Math.min(messages.length, LacqueredBoardEntity.SLOT_COUNT);
            out.writeInt(count);
            for (int i = 0; i < count; i++) out.writeUTF(messages[i] == null ? "" : messages[i]);
            out.writeDouble(xOffset);
            out.writeInt(beltColor & 0xFFFFFF);
            out.writeInt(textColor & 0xFFFFFF);
            out.writeInt(pinyinColor & 0xFFFFFF);
        });
    }

    public static void sendTrainSpeedSignUpdate(int containerId, BlockPos pos, String content, int color,
                                                float xOffset, float yOffset, boolean xRevert, boolean yRevert) {
        sendEncoded(TRAIN_SPEED_SIGN_UPDATE, out -> {
            out.writeInt(containerId);
            writePos(out, pos);
            out.writeUTF(content == null ? "" : content);
            out.writeInt(color & 0xFFFFFF);
            out.writeFloat(xOffset);
            out.writeFloat(yOffset);
            out.writeBoolean(xRevert);
            out.writeBoolean(yRevert);
        });
    }

    public static void sendCarriageNumberUpdate(int containerId, String number) {
        sendEncoded(CARRIAGE_NUMBER_UPDATE, out -> {
            out.writeInt(containerId);
            out.writeUTF(PassengerCarriageNumber.sanitize(number));
        });
    }

    public static void sendPanelTextUpdate(int containerId, PanelText label) {
        PanelText safe = label == null ? PanelText.EMPTY : label;
        sendEncoded(PANEL_TEXT_UPDATE, out -> {
            out.writeInt(containerId);
            out.writeUTF(safe.text());
            out.writeFloat(safe.size());
            out.writeInt(safe.x());
            out.writeInt(safe.y());
            out.writeUTF(safe.font());
            out.writeInt(safe.spacing());
        });
    }

    public static void sendCarriageMarkingUpdate(int containerId, BlockPos pos, PanelMarkingStyle style,
                                                 String[] fields, int color, boolean left) {
        PanelMarkingStyle safeStyle = style == null ? PanelMarkingStyle.EMU_3 : style;
        int expected = safeStyle == PanelMarkingStyle.SERIES_25 ? 5 : 3;
        sendEncoded(CARRIAGE_MARKING_UPDATE, out -> {
            out.writeInt(containerId);
            writePos(out, pos);
            out.writeUTF(safeStyle.serializedName());
            boolean longFields = false;
            for (int i = 0; fields != null && i < expected && i < fields.length; i++) {
                if (fields[i] != null && !DisplayText.fitsModifiedUtf(fields[i])) longFields = true;
            }
            // A negative field count selects a four-byte UTF-8 length for long markings.
            out.writeInt(longFields ? -expected : expected);
            for (int i = 0; i < expected; i++) {
                String value = fields != null && i < fields.length && fields[i] != null ? fields[i] : "";
                if (longFields) PacketIO.writeString(out, value);
                else out.writeUTF(value);
            }
            out.writeInt(color & 0xFFFFFF);
            out.writeBoolean(left);
        });
    }

    private static void handleCarriageTypeSign(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = readPos(in);
            String[] fields = new String[5];
            for (int i = 0; i < 5; i++) fields[i] = in.readUTF();
            int color = in.readInt();
            if (!(player.containerMenu instanceof CarriageTypeSignEditMenu menu)
                    || menu.containerId != containerId || !menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (menu.contentOnly() && menu.blockEntity != null) {
                menu.blockEntity.setMessages(fields);
                menu.blockEntity.setColor(color);
                menu.commitEdit(player);
            } else if (player.level().getBlockEntity(pos) instanceof CarriageTypeSignEntity sign) {
                sign.applyAndSync(fields, color);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed carriage type sign packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handleCarriageNoSign(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = readPos(in);
            String msg = in.readUTF();
            int color = in.readInt();
            boolean left = in.readBoolean();
            if (!(player.containerMenu instanceof CarriageNoSignEditMenu menu)
                    || menu.containerId != containerId || !menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (menu.contentOnly() && menu.blockEntity != null) {
                menu.blockEntity.setMessage(net.minecraft.network.chat.Component.literal(
                        willow.train.hexie.signage.SignTypography.clean(msg, 32)));
                menu.blockEntity.setColor(color);
                menu.commitEdit(player);
            } else if (player.level().getBlockEntity(pos) instanceof CarriageNoSignEntity sign) {
                sign.applyAndSync(msg, color, left);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed carriage no sign packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handleLacqueredBoard(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = readPos(in);
            int count = Math.max(0, Math.min(in.readInt(), LacqueredBoardEntity.SLOT_COUNT));
            String[] messages = new String[count];
            for (int i = 0; i < count; i++) messages[i] = in.readUTF();
            double xOffset = in.readDouble();
            int beltColor = in.readInt();
            int textColor = in.readInt();
            int pinyinColor = in.readInt();
            if (!(player.containerMenu instanceof LacqueredBoardEditMenu menu)
                    || menu.containerId != containerId || !menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (menu.contentOnly() && menu.blockEntity != null) {
                menu.blockEntity.setMessages(messages);
                menu.blockEntity.setColors(beltColor, textColor, pinyinColor);
                menu.commitEdit(player);
            } else if (player.level().getBlockEntity(pos) instanceof LacqueredBoardEntity board) {
                board.applyAndSync(messages, xOffset, beltColor, textColor, pinyinColor);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed lacquered board packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handleTrainSpeedSign(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = readPos(in);
            String content = in.readUTF();
            int color = in.readInt();
            float xOffset = in.readFloat();
            float yOffset = in.readFloat();
            boolean xRevert = in.readBoolean();
            boolean yRevert = in.readBoolean();
            if (!(player.containerMenu instanceof TrainSpeedSignEditMenu menu)
                    || menu.containerId != containerId || !menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (menu.contentOnly() && menu.blockEntity != null) {
                menu.blockEntity.setContent(net.minecraft.network.chat.Component.literal(
                        willow.train.hexie.signage.SignTypography.clean(content, 32)));
                menu.blockEntity.setColor(color);
                menu.commitEdit(player);
            } else if (player.level().getBlockEntity(pos) instanceof TrainSpeedSignEntity sign) {
                sign.applyAndSync(content, color, xOffset, yOffset, xRevert, yRevert);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed train speed sign packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handleCarriageNumber(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            String number = in.readUTF();
            if (!(player.containerMenu instanceof CarriageNumberMenu menu) || menu.containerId != containerId) return;
            menu.commit(player, number);
        } catch (IOException ex) {
            LOGGER.warn("Malformed carriage number packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handlePanelText(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            PanelText label = new PanelText(in.readUTF(), in.readFloat(), in.readInt(), in.readInt(), in.readUTF(), in.readInt());
            if (!(player.containerMenu instanceof PanelTextMenu menu) || menu.containerId != containerId) return;
            menu.commit(player, label);
        } catch (IOException ex) {
            LOGGER.warn("Malformed panel text packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static void handleCarriageMarking(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = readPos(in);
            PanelMarkingStyle style = PanelMarkingStyle.fromName(in.readUTF(), PanelMarkingStyle.EMU_3);
            int expected = style == PanelMarkingStyle.SERIES_25 ? 5 : 3;
            int count = in.readInt();
            if (count != expected && count != -expected) return;
            String[] fields = new String[expected];
            for (int i = 0; i < expected; i++) fields[i] = count < 0 ? PacketIO.readString(in) : in.readUTF();
            int color = in.readInt();
            boolean left = in.readBoolean();
            if (!(player.containerMenu instanceof CarriageMarkingMenu menu)
                    || menu.containerId != containerId || !menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (menu.contentOnly() && menu.editTarget() instanceof VehicleMarkingPartEntity part) {
                part.updateFull(style, fields, color, left);
                menu.commitEdit(player);
            } else if (player.level().getBlockEntity(pos) instanceof VehicleMarkingPartEntity part) {
                part.updateFull(style, fields, color, left);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed carriage marking packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    @FunctionalInterface
    private interface Encoder {
        void write(DataOutputStream out) throws IOException;
    }

    private static void sendEncoded(PacketId id, Encoder encoder) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            encoder.write(out);
            out.flush();
            HexieCore.network().sendToServer(id, baos.toByteArray());
        } catch (IOException ex) {
            LOGGER.error("Failed encoding signage packet {}", id, ex);
        }
    }

    private static void writePos(DataOutputStream out, BlockPos pos) throws IOException {
        out.writeInt(pos.getX());
        out.writeInt(pos.getY());
        out.writeInt(pos.getZ());
    }

    private static BlockPos readPos(DataInputStream in) throws IOException {
        return new BlockPos(in.readInt(), in.readInt(), in.readInt());
    }

    private static ServerPlayer resolvePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null ? server.getPlayerList().getPlayer(uuid) : null;
    }
}
