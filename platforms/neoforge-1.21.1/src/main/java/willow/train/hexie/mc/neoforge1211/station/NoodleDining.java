package willow.train.hexie.mc.neoforge1211.station;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.TableMealData;
import willow.train.hexie.base.space.payload.TableMealData.Cup;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.mc.neoforge1211.base.HexieEffects;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.custom.LuggageRackStorage;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.station.facilities.NoodleBite;
import willow.train.hexie.station.facilities.NoodleMesh;
import willow.train.hexie.station.facilities.NoodleSmell;

/** The table owns the stack. Only a successful write issues a fork, meal or food point. */
public final class NoodleDining {
    private static final BlockId TABLE = BlockId.hexie("yz_table"), WATER = BlockId.hexie("boiling_water_place");
    private record Serving(Target target, Cup cup, NoodleBite bite) {}
    private static final Map<UUID, Serving> eating = new HashMap<>();
    private static final Map<UUID, Target> filling = new HashMap<>();
    private static final NoodleSmell smell = new NoodleSmell();
    private NoodleDining() {}

    record Target(CarriageBlockSpace car, Cell cell) {
        static Target world(BlockPos pos) { return new Target(null, new Cell(pos.getX(),pos.getY(),pos.getZ())); }
        BlockPos pos() { return new BlockPos(cell.x(),cell.y(),cell.z()); }

        BlockStateData state(Level level) {
            return car != null ? car.getBlock(cell) :
                    BlockStateCodec.capture(level, level.getBlockState(pos()), level.getBlockEntity(pos()));
        }

        boolean reachable(ServerPlayer player) {
            Vec center = new Vec(cell.x()+.5,cell.y()+.5,cell.z()+.5);
            if (car != null) {
                var sim = NeoForgeHexieServerState.simulationWorld();
                if (sim.consists().blockSpace(car.spaceId()).orElse(null) != car) return false;
                center = car.worldPose().transform(center);
            }
            double reach = player.blockInteractionRange()+1;
            return player.getEyePosition().distanceToSqr(center.x(),center.y(),center.z()) <= reach*reach;
        }

        boolean write(Level level, BlockStateData state, TableMealData next) {
            if (car == null) {
                ((MealTableEntity) level.getBlockEntity(pos())).update(next);
                return true;
            }
            long rev = car.revision();
            if (!car.setBlock(cell,state.withPayload(next))) return false;
            NeoForgeHexieServerState.markSavedDirty();
            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(car,rev,List.of(cell));
            return true;
        }
    }

    public static boolean useCarriage(ServerPlayer player, CarriageBlockSpace car, InteractMsg msg, BlockStateData state) {
        if (!TABLE.equals(state.blockId()) && !WATER.equals(state.blockId())) return false;
        var target = new Target(car,msg.localCell());
        if (!target.reachable(player) || player.isSpectator()) return true;
        var hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (WATER.equals(state.blockId())) {
            if (!(player.getItemInHand(hand).getItem() instanceof NoodleItem)) return false;
            fill(player,hand,target);
            return true;
        }
        var point = msg.localHitPoint();
        return table(player,hand,target,(point.x()-target.cell.x())*16,(point.z()-target.cell.z())*16,
                msg.hitFace() == Face.UP);
    }

    static void fill(Player player, InteractionHand hand, Target target) {
        int stage = NoodleItem.stage(player.getItemInHand(hand));
        if (stage == NoodleMesh.DRY && player instanceof ServerPlayer) filling.put(player.getUUID(),target);
        if (stage <= NoodleMesh.DRY) player.startUsingItem(hand);
    }

    static boolean finishFill(ServerPlayer player) {
        Target target = filling.remove(player.getUUID());
        return target != null && target.reachable(player) && WATER.equals(target.state(player.level()).blockId());
    }

    static ItemStack take(Cup cup, Level level) {
        if (cup.bites() == TableMealData.EMPTY_CUP) return DiningItems.EMPTY_CUP.toStack();
        var stack = LuggageRackStorage.decode(cup.stack(),level.registryAccess());
        NoodleItem.set(stack,cup.bites(),cup.readyAt());
        return stack;
    }

    static boolean table(Player player, InteractionHand hand, Target target, double x, double z, boolean top) {
        var held = player.getItemInHand(hand);
        if (!held.isEmpty() && !(held.getItem() instanceof NoodleItem) && !held.is(DiningItems.FORK.get())) return false;
        var level = player.level();
        var state = target.state(level);
        var meals = state.payloadAs(TableMealData.class).orElse(TableMealData.EMPTY);
        Cup cup = meals.at(x,z);
        if (held.isEmpty() && cup == null) return false;
        if (!(player instanceof ServerPlayer) || player.isSpectator() || player.isUsingItem()) return true;
        if (held.getItem() instanceof NoodleItem item) {
            var spot = meals.spot(BlockStateData.parseHorizontalFace(state.properties().get("facing")),x,z);
            int stage = NoodleItem.stage(held);
            if (stage < NoodleMesh.STEEPING) {
                player.displayClientMessage(Component.translatable(stage == NoodleMesh.SEALED ?
                        "hud.hexie.cup.open" : "hud.hexie.cup.fill"),true);
            } else if (top && spot != null) {
                var next = new Cup(spot.x(),spot.z(),item.flavor,NoodleItem.readyAt(held),stage,
                        LuggageRackStorage.encode(held.copyWithCount(1),level.registryAccess()));
                if (target.write(level,state,meals.replace(null,next))) {
                    held.consume(1,player);
                    level.playSound(null,player.blockPosition(),SoundEvents.WOOD_PLACE,SoundSource.PLAYERS,.5f,1.4f);
                }
            }
        } else if (cup != null) {
            if (held.isEmpty()) {
                if (cup.covered() && cup.ready(level.getGameTime())) {
                    if (target.write(level,state,meals.replace(cup,cup.advance()))) {
                        player.setItemInHand(hand,DiningItems.FORK.toStack());
                        level.playSound(null,player.blockPosition(),SoundEvents.BOOK_PAGE_TURN,SoundSource.PLAYERS,1,1);
                    }
                } else {
                    var taken = take(cup,level);
                    if (target.write(level,state,meals.replace(cup,null))) player.setItemInHand(hand,taken);
                }
            } else if (!cup.covered() && cup.bites() < TableMealData.EMPTY_CUP && player.canEat(false)) {
                eating.put(player.getUUID(),new Serving(target,cup,new NoodleBite()));
                player.startUsingItem(hand);
            }
        }
        return true;
    }

    static void lift(UUID player, int steps) {
        var serving = eating.get(player);
        if (serving != null) serving.bite.raise(steps);
    }

    static void eat(ServerPlayer player) {
        var serving = eating.get(player.getUUID());
        if (serving == null || !player.canEat(false) || !serving.target.reachable(player)) {
            player.stopUsingItem();
            return;
        }
        if (!serving.bite.tick()) return;
        var target = serving.target;
        var state = target.state(player.level());
        var table = state.payloadAs(TableMealData.class).orElse(TableMealData.EMPTY);
        var cup = serving.cup;
        var next = cup.advance();
        if (!table.cups().contains(cup) || !target.write(player.level(),state,table.replace(cup,next))) {
            player.stopUsingItem();
            return;
        }
        player.getFoodData().eat(1,.5f);
        boolean soup = cup.bites() == TableMealData.SOUP;
        player.level().playSound(null,player.blockPosition(),soup ? SoundEvents.GENERIC_DRINK : SoundEvents.GENERIC_EAT,
                SoundSource.PLAYERS,.75f,1.1f);
        UUID car = target.car == null ? carriage(player) : target.car.spaceId();
        smell.bite(car,player.level().getGameTime());
        if (soup) player.stopUsingItem();
        else eating.put(player.getUUID(),new Serving(target,next,new NoodleBite()));
    }

    private static UUID carriage(ServerPlayer player) {
        if (player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent())
            return seat.attachedCarriageId().get();
        return ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).orElse(null);
    }

    private static void syncSmell(ServerPlayer player, long now) {
        // The existing train meal grants its own visible, non-ambient effect.
        var current = player.getEffect(HexieEffects.NOODLE_SMELL);
        int remaining = smell.remaining(carriage(player),now);
        if (remaining > 0) {
            if (current == null || current.isAmbient() && current.getDuration() < remaining-1)
                player.addEffect(new MobEffectInstance(HexieEffects.NOODLE_SMELL, remaining, 0, true, false, true));
        } else if (current != null && current.isAmbient() && !current.isVisible()) {
            player.removeEffect(HexieEffects.NOODLE_SMELL);
        }
    }

    static void install() {
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) syncSmell(player,player.level().getGameTime());
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            filling.clear();
            eating.clear();
            smell.clear();
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> {
            var players = event.getServer().getPlayerList();
            eating.keySet().removeIf(id -> {
                var p = players.getPlayer(id);
                return p == null || !p.getUseItem().is(DiningItems.FORK.get());
            });
            filling.keySet().removeIf(id -> {
                var p = players.getPlayer(id);
                return p == null || !(p.getUseItem().getItem() instanceof NoodleItem);
            });
            if (!smell.active()) return;
            long now = event.getServer().overworld().getGameTime();
            smell.expire(now);
            for (var player : players.getPlayers()) syncSmell(player,now);
        });
    }
}
