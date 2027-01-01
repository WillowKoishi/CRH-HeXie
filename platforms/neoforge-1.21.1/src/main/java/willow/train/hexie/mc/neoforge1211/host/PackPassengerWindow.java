package willow.train.hexie.mc.neoforge1211.host;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.WindowLeanPath.Aperture;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.CarriagePartGeometry;
import willow.train.hexie.consist.ConsistPickTarget.HitPayload;
import willow.train.hexie.mc.neoforge1211.carbody.PartMemberBlock;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.consist.PassengerWindow;
import willow.train.hexie.mc.neoforge1211.consist.WindowLeanCamera;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks;
import willow.train.hexie.packs.WindowProfile;

import static willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace.toBlockPos;
import static willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace.toCell;

/** Refine only the surface already selected by the host. No second pick through other vehicles or walls. */
public record PackPassengerWindow(UUID carriage, Cell anchor, BlockStateData state, WindowProfile profile,
                                  Aperture pane) implements PassengerWindow {
    public boolean operable() { return profile.operable(); }

    public record Press(PackPassengerWindow window, ClientLevel level, long deadline) {
        public boolean held() { return Util.getMillis() >= deadline; }

        public void finish(Minecraft mc) {
            if (mc.level != level) return;
            // Never replay a delayed use on another block, after a conversion or after a remote toggle.
            var current = hit(mc);
            if (current == null || !window.equals(current.window())) return;
            if (held()) current.use(mc);
            else WindowLeanCamera.begin(window);
        }
    }

    private record Hit(PackPassengerWindow window, BlockHitResult block, HitPayload car) {
        /** Preserve vanilla prediction and existing server permissions for original block actions. */
        public void use(Minecraft mc) {
            if (car != null) {
                // As with PartMemberBlock on the ground, the owning block carries the open state.
                var target = car.localCell().equals(window.anchor()) ? car : new HitPayload(car.trainId(),
                        car.carriageId(), window.anchor(), car.hitFace(), car.localPoint(), car.subPart());
                NeoForgeConsistClientBridge.sendCarriageUse(target, InteractionHand.MAIN_HAND, mc.player.isShiftKeyDown());
                mc.player.swing(InteractionHand.MAIN_HAND);
            } else if (mc.gameMode != null && mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, block).shouldSwing()) {
                mc.player.swing(InteractionHand.MAIN_HAND);
            }
        }
    }

    private static BlockStateData read(UUID carriage, Cell cell) {
        if (carriage != null) {
            var body = NeoForgeConsistClientBridge.clientBody(carriage).orElse(null);
            return body == null ? null : body.cells().get(cell);
        }
        var level = Minecraft.getInstance().level;
        var pos = toBlockPos(cell);
        if (level == null || !level.isLoaded(pos)) return null;
        var state = level.getBlockState(pos);
        if (state.isAir()) return null;
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) return null;
        if (!(state.getBlock() instanceof PartMemberBlock)
                && HexieCore.packs().windowProfile(new BlockId(id.getNamespace(), id.getPath())).isEmpty()) return null;
        return BlockStateCodec.toData(state, Optional.empty());
    }

    public static PackPassengerWindow pointed(Minecraft mc) {
        var hit = hit(mc);
        return hit == null ? null : hit.window();
    }

    private static Hit hit(Minecraft mc) {
        var picker = ClientRayPicker.current(mc);
        if (picker.consoleHit() != null) return null;
        var car = picker.carriageHit();
        var block = picker.worldBlock();
        if ((car == null && block == null) || (car != null && car.subPart() != PickSubPart.DEFAULT)) return null;
        UUID id = car == null ? null : car.carriageId();
        Cell cell = car == null ? toCell(block.getBlockPos()) : car.localCell();
        var state = read(id, cell);
        if (state == null) return null;
        // Older parts use explicit owner offsets. CRH panels use a numbered 16-part layout.
        Cell owner = CarriagePartGeometry.memberOwner(cell, state);
        if (owner != null) {
            var member = BlockStateCodec.resolve(state);
            if (member == null || !(member.getBlock() instanceof PartMemberBlock)) return null;
            cell = owner;
            state = read(id, cell);
            if (state == null) return null;
        }
        var profile = HexieCore.packs().windowProfile(state.blockId()).orElse(null);
        if (profile == null) return null;
        if (state.intProperty("part", 0) != 0) {
            var part = BlockStateCodec.resolve(state);
            if (part == null || !(part.getBlock() instanceof Part16Blocks.Part16Block panel)) return null;
            cell = toCell(panel.root(toBlockPos(cell), part));
            var root = read(id, cell);
            if (root == null || !state.blockId().equals(root.blockId())) return null;
            state = root;
        }
        var pane = profile.resolve(cell, state);
        Vec point = car == null ? NeoForgeRayPickBridge.toVec(block.getLocation()) : car.localPoint();
        if (pane == null || !pane.contains(point)) return null;
        return new Hit(new PackPassengerWindow(id, cell, state, profile, pane), block, car);
    }

    @Override public PassengerWindow refresh() {
        var live = read(carriage, anchor);
        if (live == null || !live.blockId().equals(state.blockId())) return null;
        if (state.equals(live)) return this;
        var next = profile.resolve(anchor, live);
        if (next == null || !next.center().equals(pane.center()) || !next.normal().equals(pane.normal())) return null;
        return new PackPassengerWindow(carriage, anchor, live, profile, next);
    }
}
