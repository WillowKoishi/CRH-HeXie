package willow.train.hexie.mc.forge1201.itrains;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.panel.ITrainsService;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.forge1201.custom.CustomClientHooks;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.forge1201.signage.CarriageNoSignEntity;
import willow.train.hexie.mc.forge1201.signage.CarriageTypeSignEntity;
import willow.train.hexie.mc.forge1201.signage.LacqueredBoardEntity;
import willow.train.hexie.mc.forge1201.signage.PanelText;
import willow.train.hexie.mc.forge1201.signage.PassengerDisplayHost;
import willow.train.hexie.mc.forge1201.signage.TrainSpeedSignEntity;
import willow.train.hexie.mc.forge1201.signage.VehicleMarkings;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PassengerCarriageNumber;

/**
 * Pure-V3 server-side {@code iTrains} carriage scanner, applier, and network bridge combining
 * `:core` {@link ITrainsService} ({@link PanelFacet.Registry}) with Z8 Signage block entities.
 */
public final class StaticITrainsService {
    public static final PacketId OPEN_S2C = new PacketId(HexieCore.MOD_ID, "itrains/open_s2c");
    public static final PacketId APPLY_C2S = new PacketId(HexieCore.MOD_ID, "itrains/apply_c2s");

    private static final PanelFacet.Registry FACET_REGISTRY = new PanelFacet.Registry();
    private static volatile boolean registered;

    private StaticITrainsService() {}

    public static PanelFacet.Registry facetRegistry() {
        return FACET_REGISTRY;
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        HexieCore.network().register(PacketDirection.C2S, APPLY_C2S, (ctx, payload) -> {
            UUID sender = ctx.senderPlayerId().orElse(null);
            if (sender == null) return;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(sender);
            if (player != null) handleApply(player, payload);
        });

        HexieCore.network().register(PacketDirection.S2C, OPEN_S2C, (ctx, payload) -> CustomClientHooks.openITrains(payload));
    }

    public static boolean scanAndOpen(ServerPlayer player, ServerLevel level, BlockPos clickedPos) {
        Set<BlockPos> blocks = StaticCarriageDiscovery.discover(level, clickedPos);
        if (blocks.isEmpty()) return false;

        List<Cell> cells = new ArrayList<>(blocks.size());
        for (BlockPos p : blocks) cells.add(ForgeLevelBlockSpace.toCell(p));
        ForgeLevelBlockSpace space = new ForgeLevelBlockSpace(level);
        ITrainsService.ScanSnapshot coreSnap = ITrainsService.scan(space, cells, FACET_REGISTRY);

        List<CarriageTypeSignEntity> ctList = new ArrayList<>();
        List<LacqueredBoardEntity> lbList = new ArrayList<>();
        List<CarriageNoSignEntity> cnList = new ArrayList<>();
        List<TrainSpeedSignEntity> tsList = new ArrayList<>();
        List<VehicleMarkings> mmList = new ArrayList<>();
        List<PassengerDisplayHost> enList = new ArrayList<>();
        int panelTextSlots = 0;
        PanelText firstPanelText = PanelText.EMPTY;

        for (BlockPos p : blocks) {
            BlockEntity be = level.getBlockEntity(p);
            if (be instanceof CarriageTypeSignEntity ct) ctList.add(ct);
            if (be instanceof LacqueredBoardEntity lb) lbList.add(lb);
            if (be instanceof CarriageNoSignEntity cn) cnList.add(cn);
            if (be instanceof TrainSpeedSignEntity ts) tsList.add(ts);
            if (be instanceof VehicleMarkings vm) {
                mmList.add(vm);
                for (int s = 0; s < 4; s++) {
                    PanelText t = vm.panelText(s);
                    if (!t.text().isBlank()) {
                        if (firstPanelText.text().isBlank()) firstPanelText = t;
                        panelTextSlots++;
                    }
                }
            }
            if (be instanceof PassengerDisplayHost host) enList.add(host);
        }

        String[] ctFields = {"", "", "", "", ""};
        int ctColor = 0xFFFFFF;
        if (!ctList.isEmpty()) {
            CarriageTypeSignEntity ct = ctList.get(0);
            for (int i = 0; i < 5; i++) ctFields[i] = ct.getMessage(i).getString();
            ctColor = ct.getColor();
        }
        String[] lbFields = {"", "", "", "", "", ""};
        int lbBg = 0x1F3B6D, lbFg = 0xFFFFFF, lbBelt = 0xFFFFFF;
        if (!lbList.isEmpty()) {
            LacqueredBoardEntity lb = lbList.get(0);
            for (int i = 0; i < 6; i++) lbFields[i] = lb.getMessage(i).getString();
            lbBg = lb.getBackGroundColor();
            lbFg = lb.getForGroundColor();
            lbBelt = lb.getBeltForGroundColor();
        }
        String cnText = cnList.isEmpty() ? "" : cnList.get(0).getMessage().getString();
        int cnColor = cnList.isEmpty() ? 0xFFFFFF : cnList.get(0).getColor();
        String tsText = tsList.isEmpty() ? "" : tsList.get(0).getContent().getString();
        int tsColor = tsList.isEmpty() ? 0xFFFFFF : tsList.get(0).getColor();

        boolean s25 = false;
        String[] mm25 = {"", "", "", "", ""};
        String[] mmEmu = {"", "", ""};
        int mmColor = 0xFFFFFF;
        boolean mmLeft = false;
        if (!mmList.isEmpty()) {
            VehicleMarkings vm = mmList.get(0);
            s25 = vm.markingStyle() == PanelMarkingStyle.SERIES_25;
            String[] a25 = vm.series25Fields();
            for (int i = 0; i < Math.min(5, a25.length); i++) mm25[i] = a25[i];
            String[] a3 = vm.fields();
            for (int i = 0; i < Math.min(3, a3.length); i++) mmEmu[i] = a3[i];
            mmColor = vm.markingColor();
            mmLeft = vm.descriptionLeft();
        }
        String enNum = enList.isEmpty() ? "" : enList.get(0).carriageNumber();

        ITrainsSnapshot snapshot = new ITrainsSnapshot(
                clickedPos,
                coreSnap.dimensions().scannedBlocks(),
                coreSnap.dimensions().lengthBlocks(),
                coreSnap.dimensions().widthBlocks(),
                coreSnap.dimensions().heightBlocks(),
                ctList.size(), lbList.size(), cnList.size(), tsList.size(),
                mmList.size(), panelTextSlots, enList.size(),
                ctFields, ctColor, lbFields, lbBg, lbFg, lbBelt,
                cnText, cnColor, tsText, tsColor,
                s25, mm25, mmEmu, mmColor, mmLeft,
                firstPanelText.text(), firstPanelText.size(), enNum,
                coreSnap.facetPayloads());

        byte[] payload = CustomNetworkHandlers.encode(snapshot::writeBuf);
        HexieCore.network().sendToPlayer(player.getUUID(), OPEN_S2C, payload);
        return true;
    }

    public static void sendApply(ITrainsSnapshot draft, int categoryMask) {
        byte[] payload = CustomNetworkHandlers.encode(buf -> {
            buf.writeVarInt(categoryMask);
            draft.writeBuf(buf);
        });
        HexieCore.network().sendToServer(APPLY_C2S, payload);
    }

    private static void handleApply(ServerPlayer player, byte[] payload) {
        if (player.isSpectator() || !player.mayBuild()) return;
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        int mask = buf.readVarInt();
        ITrainsSnapshot draft = ITrainsSnapshot.readBuf(buf);

        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(draft.originPos())) return;
        if (player.distanceToSqr(draft.originPos().getX() + 0.5, draft.originPos().getY() + 0.5, draft.originPos().getZ() + 0.5) > 64.0 * 64.0) {
            return;
        }

        Set<BlockPos> blocks = StaticCarriageDiscovery.discover(level, draft.originPos());
        if (blocks.isEmpty()) return;

        int updated = 0;
        for (BlockPos p : blocks) {
            if (!level.mayInteract(player, p)) continue;
            BlockEntity be = level.getBlockEntity(p);
            if (be == null) continue;

            boolean dirty = false;
            if ((mask & ITrainsSnapshot.MASK_CARRIAGE_TYPE) != 0 && be instanceof CarriageTypeSignEntity ct) {
                ct.setMessages(draft.carriageTypeFields());
                ct.setColor(draft.carriageTypeColor());
                dirty = true;
            }
            if ((mask & ITrainsSnapshot.MASK_LACQUERED_BOARD) != 0 && be instanceof LacqueredBoardEntity lb) {
                lb.setMessages(draft.lacqueredFields());
                lb.setColors(draft.lacqueredBgColor(), draft.lacqueredFgColor(), draft.lacqueredBeltFgColor());
                dirty = true;
            }
            if ((mask & ITrainsSnapshot.MASK_CARRIAGE_NO) != 0 && be instanceof CarriageNoSignEntity cn) {
                cn.setMessage(Component.literal(draft.carriageNoText()));
                cn.setColor(draft.carriageNoColor());
                dirty = true;
            }
            if ((mask & ITrainsSnapshot.MASK_TRAIN_SPEED) != 0 && be instanceof TrainSpeedSignEntity ts) {
                ts.setContent(Component.literal(draft.trainSpeedText()));
                ts.setColor(draft.trainSpeedColor());
                dirty = true;
            }
            if ((mask & ITrainsSnapshot.MASK_MODERN_MARKING) != 0 && be instanceof VehicleMarkings vm) {
                vm.updateFull(
                        draft.markingSeries25() ? PanelMarkingStyle.SERIES_25 : PanelMarkingStyle.EMU_3,
                        draft.markingSeries25() ? draft.markingSeries25Fields() : draft.markingEmuFields(),
                        draft.markingColor(),
                        draft.markingDescLeft());
                dirty = true;
            }
            if ((mask & ITrainsSnapshot.MASK_PANEL_TEXT) != 0 && be instanceof VehicleMarkings vm
                    && !draft.panelText().isBlank()) {
                for (int s = 0; s < 4; s++) {
                    PanelText existing = vm.panelText(s);
                    if (!existing.text().isBlank()) {
                        vm.setPanelText(s, new PanelText(draft.panelText(), draft.panelTextSize(),
                                existing.x(), existing.y(), existing.font(), existing.spacing()));
                        dirty = true;
                    }
                }
            }
            if ((mask & ITrainsSnapshot.MASK_ELECTRONIC_NUMBER) != 0 && be instanceof PassengerDisplayHost host
                    && PassengerCarriageNumber.valid(draft.electronicCarriageNumber())) {
                host.setCarriageNumber(draft.electronicCarriageNumber());
                dirty = true;
            }
            if (dirty) {
                be.setChanged();
                level.getChunkSource().blockChanged(p);
                updated++;
            }
        }

        if (!draft.extraFacetPayloads().isEmpty()) {
            updated += ITrainsService.applyDrafts(new ForgeLevelBlockSpace(level),
                    draft.extraFacetPayloads(), FACET_REGISTRY);
        }
        player.displayClientMessage(Component.literal("iTrains 已批量更新 " + updated + " 处车厢标识"), true);
    }
}
