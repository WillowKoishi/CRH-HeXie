package willow.train.hexie.mc.neoforge1211.codec;

import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StationDeviceCellData;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.station.sign.GroundStationSignService;
import willow.train.hexie.station.ticketing.TicketSystem;

/**
 * Outer-boundary save-compatible MC 1.21.1 NBT &amp; ItemStack codecs for Z10 Station entities &amp; ticketing items,
 * preserving 100% original {@code H:\hexie} NBT keys and {@code defaultLegacy()} semantics verbatim.
 */
public final class StationNbtCodec {
    public static final String KEY_FONT_STYLE = "FontStyle";
    public static final String KEY_STATION_NAME = "StationName";
    public static final String KEY_PINYIN = "Pinyin";
    public static final String KEY_PREVIOUS_STATION = "PreviousStation";
    public static final String KEY_NEXT_STATION = "NextStation";

    public static final String KEY_TICKET_INFO = "ticketInfo";
    public static final String KEY_CARD_INFO = "cardInfo";
    public static final String KEY_STATION_INFO = "stationInfo";
    public static final String KEY_VALID = "valid";
    public static final String KEY_MONEY = "money";
    public static final String KEY_USED = "used";
    public static final String KEY_ENTERED_STATION = "enteredStation";
    public static final String KEY_STATION_IN = "station_in";
    public static final String KEY_STATION_OUT = "station_out";

    public static final String KEY_TIMER = "timer";
    public static final String KEY_EXIT = "exit";

    private static final String[] SIGN_KEYS = {
            KEY_STATION_NAME,
            KEY_PINYIN,
            KEY_PREVIOUS_STATION,
            KEY_NEXT_STATION
    };

    private StationNbtCodec() {}

    // ---------------------------------------------------------------------
    // Ground Station Sign
    // ---------------------------------------------------------------------

    public static void writeGroundStationSign(CompoundTag tag, GroundStationSignService.SignContent content) {
        Objects.requireNonNull(tag, "tag");
        GroundStationSignService.SignContent c = content != null ? content : GroundStationSignService.SignContent.DEFAULT;
        tag.putInt(KEY_FONT_STYLE, c.fontStyle());
        String[] fields = c.toFields();
        for (int i = 0; i < SIGN_KEYS.length; i++) {
            tag.putString(SIGN_KEYS[i], fields[i]);
        }
    }

    public static GroundStationSignService.SignContent readGroundStationSign(CompoundTag tag) {
        if (tag == null) return GroundStationSignService.SignContent.DEFAULT;
        int savedStyle = tag.getInt(KEY_FONT_STYLE);
        String[] loaded = new String[SIGN_KEYS.length];
        for (int i = 0; i < SIGN_KEYS.length; i++) {
            loaded[i] = tag.contains(SIGN_KEYS[i])
                    ? GroundStationSignService.clean(tag.getString(SIGN_KEYS[i]))
                    : GroundStationSignService.DEFAULT_TEXT;
        }
        return GroundStationSignService.SignContent.fromFields(loaded, savedStyle);
    }

    public static void writeGroundStationSignCellData(CompoundTag tag, SignageCellData.GroundStationSign data) {
        SignageCellData.GroundStationSign d = data != null ? data : SignageCellData.GroundStationSign.DEFAULT;
        List<String> f = d.fields();
        writeGroundStationSign(tag, new GroundStationSignService.SignContent(
                f.get(0), f.get(1), f.get(2), f.get(3), d.fontStyle()));
    }

    public static SignageCellData.GroundStationSign readGroundStationSignCellData(CompoundTag tag) {
        GroundStationSignService.SignContent c = readGroundStationSign(tag);
        return new SignageCellData.GroundStationSign(
                c.fontStyle(),
                List.of(c.stationName(), c.stationPinyin(), c.prevStation(), c.nextStation()));
    }

    // ---------------------------------------------------------------------
    // Single-Trip Ticket & Stored-Value Transit Card (Override #1 verbatim)
    // ---------------------------------------------------------------------

    public static TicketSystem.TicketData defaultLegacyTicket() {
        return TicketSystem.TicketData.defaultLegacy();
    }

    public static TicketSystem.TransitCardData defaultLegacyCard() {
        return TicketSystem.TransitCardData.defaultLegacy();
    }

    public static void writeTicket(CompoundTag root, TicketSystem.TicketData data) {
        Objects.requireNonNull(root, "root");
        TicketSystem.TicketData d = data != null ? data : defaultLegacyTicket();
        CompoundTag ticketInfo = root.contains(KEY_TICKET_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_TICKET_INFO).copy()
                : new CompoundTag();
        ticketInfo.putBoolean(KEY_VALID, d.valid());
        ticketInfo.putLong(KEY_MONEY, d.paidFare());
        ticketInfo.putBoolean(KEY_USED, d.used());
        root.put(KEY_TICKET_INFO, ticketInfo);

        CompoundTag stationInfo = root.contains(KEY_STATION_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_STATION_INFO).copy()
                : new CompoundTag();
        stationInfo.putBoolean(KEY_ENTERED_STATION, d.enteredStation());
        stationInfo.putString(KEY_STATION_IN, d.originStation());
        stationInfo.putString(KEY_STATION_OUT, d.destinationStation());
        root.put(KEY_STATION_INFO, stationInfo);
    }

    public static TicketSystem.TicketData readTicket(CompoundTag root) {
        if (root == null) return new TicketSystem.TicketData("", "", 0L, false, false, false);
        CompoundTag ticketInfo = root.contains(KEY_TICKET_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_TICKET_INFO)
                : new CompoundTag();
        CompoundTag stationInfo = root.contains(KEY_STATION_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_STATION_INFO)
                : new CompoundTag();
        return new TicketSystem.TicketData(
                stationInfo.getString(KEY_STATION_IN),
                stationInfo.getString(KEY_STATION_OUT),
                ticketInfo.getLong(KEY_MONEY),
                ticketInfo.getBoolean(KEY_USED),
                stationInfo.getBoolean(KEY_ENTERED_STATION),
                ticketInfo.getBoolean(KEY_VALID));
    }

    public static void writeTicket(ItemStack stack, TicketSystem.TicketData data) {
        if (stack == null || stack.isEmpty()) return;
        ItemData.updateTag(stack, tag -> writeTicket(tag, data));
    }

    public static TicketSystem.TicketData readTicket(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new TicketSystem.TicketData("", "", 0L, false, false, false);
        }
        return readTicket(ItemData.getTag(stack));
    }

    public static void writeCard(CompoundTag root, TicketSystem.TransitCardData data) {
        Objects.requireNonNull(root, "root");
        TicketSystem.TransitCardData d = data != null ? data : defaultLegacyCard();
        CompoundTag cardInfo = root.contains(KEY_CARD_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_CARD_INFO).copy()
                : new CompoundTag();
        cardInfo.putLong(KEY_MONEY, d.balance());
        cardInfo.putBoolean(KEY_VALID, d.valid());
        root.put(KEY_CARD_INFO, cardInfo);

        CompoundTag stationInfo = root.contains(KEY_STATION_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_STATION_INFO).copy()
                : new CompoundTag();
        stationInfo.putBoolean(KEY_ENTERED_STATION, d.enteredStation());
        stationInfo.putString(KEY_STATION_IN, d.entryStationId());
        root.put(KEY_STATION_INFO, stationInfo);
    }

    public static TicketSystem.TransitCardData readCard(CompoundTag root) {
        if (root == null) return new TicketSystem.TransitCardData(0L, false, "", false);
        CompoundTag cardInfo = root.contains(KEY_CARD_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_CARD_INFO)
                : new CompoundTag();
        CompoundTag stationInfo = root.contains(KEY_STATION_INFO, Tag.TAG_COMPOUND)
                ? root.getCompound(KEY_STATION_INFO)
                : new CompoundTag();
        return new TicketSystem.TransitCardData(
                cardInfo.getLong(KEY_MONEY),
                stationInfo.getBoolean(KEY_ENTERED_STATION),
                stationInfo.getString(KEY_STATION_IN),
                cardInfo.getBoolean(KEY_VALID));
    }

    public static void writeCard(ItemStack stack, TicketSystem.TransitCardData data) {
        if (stack == null || stack.isEmpty()) return;
        ItemData.updateTag(stack, tag -> writeCard(tag, data));
    }

    public static TicketSystem.TransitCardData readCard(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new TicketSystem.TransitCardData(0L, false, "", false);
        }
        return readCard(ItemData.getTag(stack));
    }

    // ---------------------------------------------------------------------
    // Turnstile BlockEntity
    // ---------------------------------------------------------------------

    public static void writeTurnstile(CompoundTag tag, int timer, boolean exit) {
        Objects.requireNonNull(tag, "tag");
        tag.putInt(KEY_TIMER, timer);
        tag.putBoolean(KEY_EXIT, exit);
    }

    public static StationDeviceCellData readTurnstile(CompoundTag tag, StationDeviceCellData.DeviceKind kind) {
        Objects.requireNonNull(kind, "kind");
        if (tag == null) return new StationDeviceCellData(kind, 0, false, false, 0f, "");
        return new StationDeviceCellData(kind, tag.getInt(KEY_TIMER), tag.getBoolean(KEY_EXIT), false, 0f, "");
    }
}
