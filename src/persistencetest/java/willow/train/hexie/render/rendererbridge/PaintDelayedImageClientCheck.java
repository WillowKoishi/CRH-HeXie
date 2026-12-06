package willow.train.hexie.render.rendererbridge;

import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.paint.*;
import dev.hexie.renderer.parse.CompiledMesh;

@EventBusSubscriber(modid="hexie",value=Dist.CLIENT)
public final class PaintDelayedImageClientCheck {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger("PaintDelayedCheck");
    private static final BlockPos POS=new BlockPos(80,100,80);
    private static int phase,ticks,idle;
    private static byte[] png;
    private static String hash;
    private static long revision;
    private static boolean done;
    private static Map<?,?> groups() throws Exception {
        var field=FreePaintGroups.class.getDeclaredField("WORLD_CHUNKS");field.setAccessible(true);
        return (Map<?,?>)field.get(null);
    }
    private static boolean publishedMaterial(String material) throws Exception {
        for(var group:groups().values()) {
            var field=group.getClass().getDeclaredField("mesh");field.setAccessible(true);
            var mesh=(CompiledMesh)field.get(group);
            if(mesh!=null && mesh.triangles().stream().anyMatch(t->t.materialId().equals(material)))return true;
        }
        return false;
    }
    private static void require(boolean condition,String message) {if(!condition)throw new AssertionError(message);}
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if(done)return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.getSingleplayerServer()==null) {
            if(++idle>1800){done=true;LOG.error("PERSISTENCE_CLIENT_CHECK FAILED: startup timeout");mc.stop();}return;
        }
        try {
            if(phase==0) {
                int[] pixels=new int[256];
                for(int y=0;y<16;y++)for(int x=0;x<16;x++)pixels[y*16+x]=((x/4+y/4)%2==0)?0xFF27BAC8:0xFFEAF9FC;
                png=PaintImageCodec.encodeArgbToPng(16,pixels);hash=PaintLimits.sha256Hex(png);
                require(HexieBridges.Client.freePaintClient().getCachedBlob(hash)==null,"Test must begin with an empty cache");
                revision=HexieBridges.Client.freePaintClient().textureCacheRevision();
                var server=mc.getSingleplayerServer();var uuid=mc.player.getUUID();
                server.execute(()->{
                    var level=server.overworld();level.setDayTime(6000);level.setWeatherParameters(6000,0,false,false);
                    level.getChunkAt(POS);
                    var state=HexieBridges.worldRegistry().blockInit().freePaintPanel().defaultBlockState()
                            .setValue(BlockStateProperties.FACING,Direction.NORTH);
                    level.setBlock(POS,state,3);
                    ((FreePaintPanelBlockEntityView)level.getBlockEntity(POS)).setConfig(FreePaintConfig.DEFAULT.withFrontHash(hash));
                    var player=server.getPlayerList().getPlayer(uuid);player.setGameMode(GameType.CREATIVE);player.getInventory().clearContent();
                    player.teleportTo(80.5,100,74.5);player.setYRot(0);player.setXRot(10);
                    player.getAbilities().flying=true;player.onUpdateAbilities();
                });
                phase=1;ticks=0;
            } else if(phase==1 && ++ticks>=80) {
                require(publishedMaterial("paint:builtin_paint_loading"),"Visible missing texture must publish neutral placeholder");
                require(HexieBridges.Client.freePaintClient().getCachedBlob(hash)==null,"No early cache bytes should exist");
                LOG.info("PERSISTENCE_CLIENT_CHECK loading mesh observed; saving delayed image without push");
                var server=mc.getSingleplayerServer();server.execute(()->HexieBridges.freePaint().saveBlob(server,png));
                phase=2;ticks=0;
            } else if(phase==2) {
                ++ticks;
                if(publishedMaterial("paint:"+hash+":cutout")) {
                    require(HexieBridges.Client.freePaintClient().textureCacheRevision()>revision,"Image arrival must invalidate cached geometry");
                    require(Arrays.equals(png,HexieBridges.Client.freePaintClient().getCachedBlob(hash)),"Received bytes must match");
                    var roof=FreePaintRoofConfig.DEFAULT.withSlotHash(RoofPaintSlot.WALL_OUTER,hash);
                    require(FreePaintGroups.compileSingleRoof(POS,Direction.NORTH,roof,false).triangles().stream()
                            .anyMatch(t->t.materialId().equals("paint:"+hash+":cutout")),"Roof must use the received image");
                    var omni=new FreePaintOmniConfig(hash,"","","","","",PaintResolution.RES_16,16,16,16,0,0,0,
                            OmniUvMode.PIXEL_LOCK,OmniFaceMode.INDEPENDENT_6,false,0xFFFFFF,"","");
                    require(FreePaintGroups.compileSingleOmni(POS,Direction.NORTH,omni).triangles().stream()
                            .anyMatch(t->t.materialId().equals("paint:"+hash+":cutout")),"Omni must use the received image");
                    var client=HexieBridges.Client.freePaintClient();
                    client.onManifestDelta(0L,List.of(),List.of(hash),List.of(),List.of());
                    require(Files.isRegularFile(mc.gameDirectory.toPath().resolve("hexie_cache/paints/blobs/"+hash+".png")),"Server removal must not delete player cache files");
                    phase=3;ticks=0;
                } else if(ticks>700)throw new AssertionError("Image retry or cached world mesh refresh timed out");
            } else if(phase==3 && ++ticks>=30) {
                    try(var screenshot=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {screenshot.writeToFile(Path.of("paint-delayed-arrival.png"));}
                    LOG.info("PERSISTENCE_CLIENT_CHECK PASS: empty cache, missing reply, retry, durable receive, automatic world mesh rebuild, roof and omni");
                    done=true;mc.stop();
            }
            mc.player.setYRot(0);mc.player.setXRot(10);mc.setScreen(null);
        } catch(Throwable error) {LOG.error("PERSISTENCE_CLIENT_CHECK FAILED",error);done=true;mc.stop();}
    }
}
