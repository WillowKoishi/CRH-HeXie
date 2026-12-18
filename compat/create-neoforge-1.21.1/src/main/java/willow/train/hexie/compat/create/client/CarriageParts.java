package willow.train.hexie.compat.create.client;

import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import dev.engine_room.flywheel.api.visualization.VisualizerRegistry;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.apache.commons.lang3.tuple.MutablePair;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;

/** Render-thread adapter for the Create payload of HeXie carriages only. */
public final class CarriageParts {
    private CarriageParts() {}

    private static final Map<UUID, Car> cars = new HashMap<>();
    private static CarriageModels models;
    private static ClientLevel level;
    private static long generation, frame;
    private static volatile boolean reload;
    private static final ThreadLocal<Car> drawing = new ThreadLocal<>();

    static void install(IEventBus modBus) {
        HexieV3NeoForgeRenderConsumer.setExternalCarriageParts(CarriageParts::collect);
        modBus.addListener((ModelEvent.BakingCompleted event) -> reload = true);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel() == level) clear();
        });
    }

    private static void clear() {
        for (Car car : cars.values()) car.close();
        cars.clear();
        models = null;
        level = null;
    }

    private static void collect(HexieRenderEngine engine, float partialTick, LongPredicate hasPose,
                                List<GroupPose> poses) {
        var current = Minecraft.getInstance().level;
        if (current != level || reload || generation != engine.clearGeneration()
                || (models != null && models.engine != engine)) {
            reload = false;
            clear();
            generation = engine.clearGeneration();
            level = current;
        }
        if (current == null) return;
        frame++;
        float ticks = Minecraft.getInstance().levelRenderer.getTicks() + partialTick;
        for (var raw : current.entitiesForRendering()) {
            if (!(raw instanceof ShadowCarriageEntity entity) || entity.isRemoved()) continue;
            var contraption = entity.getContraption();
            UUID id = entity.hexieCarriageId().orElse(null);
            if (id == null || contraption == null || contraption.getBlocks().isEmpty()) continue;
            Car car = cars.get(id);
            if (car != null && car.seen == frame) continue;
            var client = contraption.getOrCreateClientContraptionLazy();
            if (client == null) continue;
            if (car == null || !car.matches(entity, client)) {
                if (car != null) car.close();
                if (models == null) models = new CarriageModels(engine);
                car = new Car(id, entity, client, models);
                cars.put(id, car);
            }
            car.seen = frame;
            car.submit(partialTick, ticks, hasPose, poses);
        }
        var iterator = cars.values().iterator();
        while (iterator.hasNext()) {
            Car car = iterator.next();
            if (car.seen != frame) {
                car.close();
                iterator.remove();
            }
        }
        if (models != null) models.currentDoors.clear();
        if (cars.isEmpty()) models = null;
    }

    static final class Car {
        final UUID id;
        final ShadowCarriageEntity entity;
        final ClientContraption client;
        final CarriageModels models;
        final long group;
        final StructureRevision.SurfaceHostId host;
        final List<CarriagePartSource> sources = new ArrayList<>();
        final BitSet nativeBlocks = new BitSet();
        final List<MutablePair<StructureBlockInfo, MovementContext>> nativeActors = new ArrayList<>();
        private final int childrenVersion, structureVersion, actorCount;
        private final long body;
        private final GroupPose follow;
        int nextInstance;
        long seen;
        boolean active, published, supplemental, hasText;

        Car(UUID id, ShadowCarriageEntity entity, ClientContraption client, CarriageModels models) {
            this.id = id;
            this.entity = entity;
            this.client = client;
            this.models = models;
            body = ActionGroupId.forMovingPart(id, "body");
            group = ActionGroupId.forMovingPart(id, "create/parts");
            follow = new GroupPose(group, body, Pose.IDENTITY, Optional.empty());
            host = new StructureRevision.SurfaceHostId.Carriage(id, new StructureRevision.Cell(0, 0, 0));
            childrenVersion = client.childrenVersion();
            structureVersion = client.structureVersion();
            var dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
            var enabled = client.getAndAdjustShouldRenderBlockEntities();
            for (int i = enabled.nextSetBit(0); i >= 0 && i < client.renderedBlockEntityView.size();
                 i = enabled.nextSetBit(i + 1)) {
                var be = client.renderedBlockEntityView.get(i);
                var renderer = dispatcher.getRenderer(be);
                var visualizer = VisualizerRegistry.getVisualizer(be.getType());
                if (renderer != null || visualizer != null)
                    sources.add(new CarriagePartSource(i, be, renderer, visualizer));
            }
            var contraption = entity.getContraption();
            var actors = contraption.getActors();
            actorCount = actors.size();
            for (var actor : actors) {
                if (actor.getRight() == null || contraption.isHiddenInPortal(actor.getLeft().pos())) continue;
                var behaviour = MovementBehaviour.REGISTRY.get(actor.getLeft().state());
                if (behaviour != null && (CarriageRenderActors.hasRenderer(behaviour)
                        || CarriageRenderActors.hasVisual(behaviour))) {
                    sources.add(new CarriagePartSource(actor, behaviour));
                }
            }
        }

        boolean matches(ShadowCarriageEntity e, ClientContraption cc) {
            return entity == e && client == cc && childrenVersion == cc.childrenVersion()
                    && structureVersion == cc.structureVersion() && actorCount == e.getContraption().getActors().size();
        }

        private GroupPose parent(float pt, LongPredicate hasPose) {
            if (hasPose.test(body)) return follow;
            // The shadow packet can precede the carbody submission during initial tracking.
            var pose = NeoForgeConsistClientBridge.interpolatedRenderPose(id, pt).orElse(null);
            if (pose == null) return null;
            var t = pose.translation();
            var q = pose.rotation();
            return new GroupPose(group, GroupPose.ROOT,
                    new Pose(new Vec(t.x(), t.y(), t.z()), q.x(), q.y(), q.z(), q.w()), Optional.empty());
        }

        void submit(float pt, float ticks, LongPredicate hasPose, List<GroupPose> poses) {
            if (sources.isEmpty()) {
                active = true;
                return;
            }
            var parent = parent(pt, hasPose);
            active = parent != null;
            if (!active) return;
            int start = poses.size();
            poses.add(parent);
            hasText = false;
            boolean changed = false;
            for (int i = 0; i < sources.size(); i++)
                changed |= sources.get(i).update(this, pt, ticks, poses);
            if (changed || (published && !models.engine.hasGroup(group))) {
                var refs = new ArrayList<StructureRevision.ModelRef>(sources.size());
                for (var source : sources) if (source.ref != null) refs.add(source.ref);
                published = !refs.isEmpty();
                if (published) {
                    models.engine.structure(new StructureRevision(group, models.nextRevision(), host, refs, List.of()));
                } else {
                    models.engine.removeGroup(group);
                }
            }
            if (!published && !hasText && poses.size() == start + 1) poses.remove(start);
        }

        void close() {
            if (published) models.engine.removeGroup(group);
            for (var source : sources) source.close();
            ShadowCarriageEntityRenderer.forgetCustomVisuals(entity);
        }
    }

    private static Car activeCar(ShadowCarriageEntity entity) {
        var id = entity.hexieCarriageId().orElse(null);
        Car car = id == null ? null : cars.get(id);
        return car != null && car.active && car.entity == entity ? car : null;
    }

    static boolean needsNativePass(ShadowCarriageEntity entity) {
        Car car = activeCar(entity);
        return car == null || !car.nativeBlocks.isEmpty() || !car.nativeActors.isEmpty();
    }

    static void enterNative(ShadowCarriageEntity entity) {
        Car car = activeCar(entity);
        if (car != null) enter(car, false);
    }

    static void enter(Car car, boolean supplemental) {
        car.supplemental = supplemental;
        drawing.set(car);
    }

    // Release the car, but reuse the render thread's slot for the next callback.
    static void leave() { drawing.set(null); }

    public static boolean visualization(boolean enabled, LevelAccessor world) {
        Car car = drawing.get();
        if (car == null || (world != car.client.getRenderLevel() && world != car.entity.level())) return enabled;
        return car.supplemental;
    }

    public static BitSet nativeBlocks(ClientContraption client, BitSet enabled) {
        Car car = drawing.get();
        if (car == null || car.client != client) return enabled;
        car.nativeBlocks.and(enabled);
        return car.nativeBlocks;
    }

    public static List<MutablePair<StructureBlockInfo, MovementContext>> nativeActors(ShadowCarriageEntity entity) {
        Car car = drawing.get();
        return car != null && car.entity == entity ? car.nativeActors : null;
    }
}
