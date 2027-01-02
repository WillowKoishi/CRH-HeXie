package willow.train.hexie.mc.neoforge1211.station.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Quaternionf;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.TableMealData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.station.*;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.station.facilities.NoodleBite;
import willow.train.hexie.station.facilities.NoodleMesh;

public final class DiningClient implements IClientItemExtensions {
    private static NoodleBite motion;
    private static double upward;
    // Consume vertical motion only during an actual bite. Horizontal look still belongs to the player.
    public static double drag(double dy) {
        if (motion == null) return dy;
        upward += Math.max(0, Minecraft.getInstance().options.invertYMouse().get() ? dy : -dy);
        return 0;
    }
    private static boolean suppressShift, waitForRelease;
    private record Target(RenderPose pose, TableMealData.Cup cup, TableMealData.Spot spot) {}

    public static void install(IEventBus bus) {
        bus.addListener((RegisterClientExtensionsEvent e) -> {
            e.registerItem(new MealRenderer(), DiningItems.BRAISED.get(), DiningItems.SPICY.get(), DiningItems.MUSHROOM.get());
            e.registerItem(new DiningClient(), DiningItems.FORK.get());
        });
        bus.addListener((FMLClientSetupEvent e) -> e.enqueueWork(() -> ItemProperties.register(
                DiningItems.FORK.get(), ResourceLocation.fromNamespaceAndPath("hexie","lift"),
                (stack, level, entity, seed) -> {
                    if (entity == null || entity.getUseItem() != stack) return 0;
                    float phase = entity == Minecraft.getInstance().player && motion != null ?
                            motion.progress() : entity.getTicksUsingItem()%30/30f;
                    return phase > .08f && phase < .66f ? 1 : 0;
                })));
        NeoForge.EVENT_BUS.addListener(DiningClient::hud);
        NeoForge.EVENT_BUS.addListener(DiningClient::preview);
        NeoForge.EVENT_BUS.addListener(DiningClient::tick);
        NeoForge.EVENT_BUS.addListener(DiningClient::movement);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (InputEvent.InteractionKeyMappingTriggered e) -> {
            if (!e.isUseItem()) return;
            if (waitForRelease) {
                e.setSwingHand(false);
                e.setCanceled(true);
                return;
            }
            var mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null) return;
            var held = mc.player.getItemInHand(e.getHand());
            if (held.isEmpty() || held.getItem() instanceof NoodleItem || held.is(DiningItems.FORK.get())) {
                var t = target(mc,ClientRayPicker.partialTick(mc));
                waitForRelease = t != null && (!held.isEmpty() || t.cup != null);
            }
        });
    }

    private static void movement(MovementInputUpdateEvent event) {
        var mc = Minecraft.getInstance();
        if (event.getEntity() != mc.player) return;
        var input = event.getInput();
        if (!input.shiftKeyDown) { suppressShift = false; return; }
        if (mc.player.getUseItem().is(DiningItems.FORK.get())) {
            mc.gameMode.releaseUsingItem(mc.player);
            waitForRelease = true;
            suppressShift = true;
            if (mc.options.toggleCrouch().get()) mc.options.keyShift.setDown(true);
        }
        if (suppressShift) input.shiftKeyDown = false;
    }

    private static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!mc.options.keyUse.isDown()) waitForRelease = false;
        if (mc.player == null || !mc.player.getUseItem().is(DiningItems.FORK.get())) {
            motion = null;
            upward = 0;
        } else {
            if (motion == null) motion = new NoodleBite();
            int steps = Math.min(18, (int)(upward/6));
            if (steps > 0) {
                upward %= 6;
                StationNetworkHandlers.lift(steps);
                motion.raise(steps);
            }
            if (motion.tick()) motion = new NoodleBite();
        }
        if (mc.level == null || mc.isPaused() || mc.level.getGameTime()%6 != 0) return;
        for (var car : NeoForgeConsistClientBridge.allCurrentPoses()) {
            var id = car.carriageId();
            var tables = NeoForgeConsistClientBridge.tableCells(id);
            if (tables.isEmpty()) continue;
            var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
            var pose = NeoForgeConsistClientBridge.interpolatedRenderPose(id,1).orElse(null);
            if (body == null || pose == null) continue;
            for (var cell : tables) {
                var state = body.cells().get(cell);
                if (state == null || !(state.payload().orElse(null) instanceof TableMealData data)) continue;
                for (var cup : data.cups()) {
                    if (cup.bites() == TableMealData.EMPTY_CUP) continue;
                    var v = pose.transformPoint(new Vec(cell.x()+cup.x()/16,cell.y()+1.14,cell.z()+cup.z()/16));
                    if (mc.player.distanceToSqr(v.x(),v.y(),v.z()) < 100)
                        mc.level.addParticle(ParticleTypes.WHITE_SMOKE,v.x(),v.y(),v.z(),0,.015,0);
                }
            }
        }
    }

    public static float lift(float phase) {
        return (float)Math.pow(Math.sin(Math.PI * phase),2);
    }

    @Override public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm,
            ItemStack stack, float partial, float equip, float swing) {
        if (motion == null || (player.getMainArm() == arm) !=
                (player.getUsedItemHand() == net.minecraft.world.InteractionHand.MAIN_HAND)) return false;
        float f = lift(motion.progress());
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        pose.translate(side*(.38-.23*f),-.49+.29*f,-.79+.4*f);
        pose.mulPose(Axis.ZP.rotationDegrees(side*(25+26*f)));
        pose.mulPose(Axis.XP.rotationDegrees(-45+55*f));
        return true;
    }

    private static Target target(Minecraft mc, float partial) {
        var pick = ClientRayPicker.current(mc);
        var car = pick.carriageHit();
        TableMealData table;
        RenderPose pose;
        Face facing;
        Vec delta;
        boolean top;
        if (car != null) {
            var cell = car.localCell();
            var body = NeoForgeConsistClientBridge.clientBody(car.carriageId()).orElse(null);
            var state = body == null ? null : body.cells().get(cell);
            if (state == null || !state.blockId().isHexie() || !"yz_table".equals(state.blockId().path())) return null;
            var frame = NeoForgeConsistClientBridge.interpolatedRenderPose(car.carriageId(),partial).orElse(null);
            if (frame == null) return null;
            table = state.payloadAs(TableMealData.class).orElse(TableMealData.EMPTY);
            pose = frame.compose(RenderPose.translated(cell.x(),cell.y(),cell.z()));
            facing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
            delta = car.localPoint().sub(new Vec(cell.x(),cell.y(),cell.z()));
            top = car.hitFace() == Face.UP;
        } else {
            var hit = pick.worldBlock();
            if (hit == null || !(mc.level.getBlockEntity(hit.getBlockPos()) instanceof MealTableEntity be)) return null;
            var pos = hit.getBlockPos();
            table = be.meals();
            pose = SableCompatHooks.render(mc.level,pos,partial).poseAt(pos);
            facing = Face.valueOf(be.getBlockState().getValue(YZTableBlock.FACING).name());
            var v = hit.getLocation().subtract(Vec3.atLowerCornerOf(pos));
            delta = new Vec(v.x,v.y,v.z);
            top = hit.getDirection().getStepY() == 1;
        }
        double x = delta.x()*16, z = delta.z()*16;
        return new Target(pose,table.at(x,z),top ? table.spot(facing,x,z) : null);
    }

    private static void preview(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.screen != null) return;
        var held = mc.player.getMainHandItem();
        if (!(held.getItem() instanceof NoodleItem item) || NoodleItem.stage(held)<-1) return;
        var t = target(mc,event.getPartialTick().getGameTimeDeltaPartialTick(false));
        if (t == null || t.spot == null) return;
        var pose = event.getPoseStack();
        var eye = event.getCamera().getPosition();
        var v = t.pose.translation();
        var q = t.pose.rotation();
        pose.pushPose();
        pose.translate(v.x()-eye.x,v.y()-eye.y,v.z()-eye.z);
        pose.mulPose(new Quaternionf((float)q.x(),(float)q.y(),(float)q.z(),(float)q.w()));
        pose.translate(t.spot.x()/16,TableMealData.TOP/16,t.spot.z()/16);
        MealRenderer.draw(NoodleMesh.of(item.flavor,NoodleItem.stage(held)),pose,
                mc.renderBuffers().bufferSource(),LightTexture.FULL_BRIGHT,135);
        pose.popPose();
    }

    private static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) return;
        var held = mc.player.getMainHandItem();
        var active = mc.player.getUseItem();
        Component line;
        if (active.is(DiningItems.FORK.get())) line = hint("busy");
        else if (active.getItem() instanceof NoodleItem item) {
            int percent = 100*mc.player.getTicksUsingItem()/item.getUseDuration(active,mc.player);
            line = hint(NoodleItem.stage(active)==NoodleMesh.SEALED ? "opening":"filling",percent);
        } else {
            var t = target(mc,event.getPartialTick().getGameTimeDeltaPartialTick(false));
            if (held.getItem() instanceof NoodleItem) {
                int stage = NoodleItem.stage(held);
                line = hint(stage==NoodleMesh.SEALED ? "open" : stage==NoodleMesh.DRY ? "fill" :
                        t != null && t.spot == null ? "space" : "place");
            } else if (t != null && t.cup != null) {
                var cup = t.cup;
                long now = mc.level.getGameTime();
                if (!cup.ready(now)) line = hint("wait",(cup.readyAt()-now+19)/20);
                else if (cup.covered()) line = hint("ready");
                else if (cup.bites()==TableMealData.EMPTY_CUP) line = hint("empty");
                else if (!held.is(DiningItems.FORK.get())) line = hint("take");
                else if (!mc.player.canEat(false)) line = hint("full");
                else if (cup.bites()==TableMealData.SOUP) line = hint("soup");
                else line = hint("eat",cup.bites());
            } else return;
        }
        var gui = event.getGuiGraphics();
        int x = gui.guiWidth()/2, y = gui.guiHeight()-Math.max(76,mc.gui.leftHeight+22);
        int half = mc.font.width(line)/2+6;
        gui.fill(x-half,y-4,x+half,y+13,0xb0121b25);
        gui.drawCenteredString(mc.font,line,x,y,0xffe3f0fa);
    }

    private static Component hint(String key, Object... args) {
        return Component.translatable("hud.hexie.cup."+key,args);
    }
}
