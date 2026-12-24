package willow.train.hexie;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.collision.CollisionProvider;
import willow.train.hexie.base.host.WorldHost;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.base.panel.PanelFramework;
import willow.train.hexie.base.picking.RayPickService;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.custom.workbench.CouplerTypeDirectory;
import willow.train.hexie.packs.BuiltinPacks;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.render.RenderConsumer;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.coupler.ArticulatedCouplers;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;
import willow.train.hexie.running.dynamics.DynamicsSolverRegistry;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.traincontrol.spi.TrainControlRegistry;

/**
 * Pure-Java HeXie V3 bootstrap entrypoint. Holds host-supplied SPI bindings and shared registries
 * with zero Minecraft, loader, or OpenGL dependencies.
 */
public final class HexieCore {
    public static final String MOD_ID = "hexie";
    public static final String PROTOCOL_VERSION = "3";

    private static volatile NetworkChannel networkChannel;
    private static volatile WorldHost worldHost;
    private static final RayPickService RAY_PICKER = new RayPickService();
    private static final CollisionProvider.Registry COLLISIONS = new CollisionProvider.Registry();
    private static final ArchiveParticipant.Registry ARCHIVES = new ArchiveParticipant.Registry();
    private static final PanelFacet.Registry PANELS = new PanelFacet.Registry();
    private static final PanelFramework PANEL_FRAMEWORK = new PanelFramework(PANELS);
    private static final TrackNetwork.Manager TRACK_NETWORKS = new TrackNetwork.Manager();
    private static final BogeyRegistry BOGEYS = new BogeyRegistry();
    private static final CouplerRegistry COUPLERS = new CouplerRegistry();
    private static final DynamicsSolverRegistry DYNAMICS_SOLVERS = new DynamicsSolverRegistry();
    private static final TrainMotionFeedbackSink.Registry MOTION_FEEDBACK = new TrainMotionFeedbackSink.Registry();
    private static final TrainControlRegistry TRAIN_CONTROLS = new TrainControlRegistry();
    private static final RenderConsumer.Registry RENDERER = new RenderConsumer.Registry();
    private static final CarbodyVariantRegistry CARBODY_VARIANTS = new CarbodyVariantRegistry();
    private static final PartCatalog PART_CATALOG = new PartCatalog();
    private static final RollingStockPack.Registry PACKS = new RollingStockPack.Registry();

    static {
        BOGEYS.registerBuiltins();
        COUPLERS.registerType(ArticulatedCouplers.SEAT);
        COUPLERS.registerType(ArticulatedCouplers.PLATE);
        ARCHIVES.register(new SignageToolService());
        ARCHIVES.register(new CustomArchiveParticipant());
        ARCHIVES.register(new BogeyArchiveParticipant());
        BuiltinPacks.registerAll(PACKS, new RollingStockPack.RegistrationContext(
                BOGEYS, COUPLERS, TRAIN_CONTROLS, CARBODY_VARIANTS));
        CouplerTypeDirectory.registerProvider(() -> {
            Map<String, CouplerTypeDirectory.Entry> out = new LinkedHashMap<>();
            for (CouplerType ct : COUPLERS.allTypes()) {
                if (ct == null || !ct.kind().isRigid() || ct.model() == null || ct.model().isBlank()) continue;
                String id = ct.model();
                String label = switch (id) {
                    case "hexie:crh2_semiauto" -> "CRH2A半自动";
                    case "hexie:crh1a_semipermanent" -> "CRH1A半永久";
                    default -> id;
                };
                out.putIfAbsent(id, new CouplerTypeDirectory.Entry(id, label, false));
            }
            for (CouplerCatalog.Definition def : CouplerCatalog.instance().definitions().values()) {
                if (def == null || def.model() == null || def.model().isBlank()) continue;
                out.putIfAbsent(def.model(), new CouplerTypeDirectory.Entry(def.model(), def.model(), false));
            }
            return List.copyOf(new ArrayList<>(out.values()));
        });
    }

    private HexieCore() {}

    public static synchronized void initialize(NetworkChannel channel) {
        Objects.requireNonNull(channel, "channel");
        networkChannel = channel;
    }

    public static NetworkChannel network() {
        NetworkChannel ch = networkChannel;
        if (ch == null) {
            throw new IllegalStateException("HexieCore network channel has not been initialized");
        }
        return ch;
    }

    public static void setWorldHost(WorldHost host) {
        worldHost = host;
    }

    public static Optional<WorldHost> worldHost() {
        return Optional.ofNullable(worldHost);
    }

    public static RayPickService rayPicker() { return RAY_PICKER; }
    public static CollisionProvider.Registry collisions() { return COLLISIONS; }
    public static ArchiveParticipant.Registry archives() { return ARCHIVES; }
    public static PanelFacet.Registry panels() { return PANELS; }
    public static PanelFramework panelFramework() { return PANEL_FRAMEWORK; }
    public static TrackNetwork.Manager trackNetworks() { return TRACK_NETWORKS; }
    public static BogeyRegistry bogeys() { return BOGEYS; }
    public static CouplerRegistry couplers() { return COUPLERS; }
    public static DynamicsSolverRegistry dynamicsSolvers() { return DYNAMICS_SOLVERS; }
    public static TrainMotionFeedbackSink.Registry motionFeedback() { return MOTION_FEEDBACK; }
    public static TrainControlRegistry trainControls() { return TRAIN_CONTROLS; }
    public static RenderConsumer.Registry renderer() { return RENDERER; }
    public static CarbodyVariantRegistry carbodyVariants() { return CARBODY_VARIANTS; }
    public static PartCatalog partCatalog() { return PART_CATALOG; }
    public static RollingStockPack.Registry packs() { return PACKS; }
}
