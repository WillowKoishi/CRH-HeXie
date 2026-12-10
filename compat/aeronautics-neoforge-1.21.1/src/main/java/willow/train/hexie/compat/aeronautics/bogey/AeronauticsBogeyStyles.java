package willow.train.hexie.compat.aeronautics.bogey;

import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.BogeySizes;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import java.util.function.Supplier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Registers HeXie's 14 custom Create {@link BogeySizes.BogeySize}s and 4 {@link BogeyStyle}s
 * under the exact canonical {@code hexie:} IDs expected by SimuRail and existing saves.
 */
public final class AeronauticsBogeyStyles {
    private static final DeferredRegister<Block> DESCRIPTOR_BLOCKS =
            DeferredRegister.create(Registries.BLOCK, HexieAeronauticsMod.MOD_ID);

    private static final ResourceLocation HEXIE_CYCLE_GROUP = HexieAeronauticsMod.hexieId("standard_bogeys");

    // --- 14 Custom BogeySizes (exact IDs & radii matching original BogeySizesInit) ---
    public static final BogeySizes.BogeySize EXTRA = createSize("extra", 6.5f / 16f);
    public static final BogeySizes.BogeySize BACKWARD = createSize("backward", 1.05f / 2f);
    public static final BogeySizes.BogeySize SS7D_FRONT = createSize("ss7d_front", 9.5f / 16f);
    public static final BogeySizes.BogeySize PK209P = createSize("pk209p", 0.915f / 2f);
    public static final BogeySizes.BogeySize PK209P_NO_MOTOR = createSize("pk209p_no_motor", 0.915f / 2f);
    public static final BogeySizes.BogeySize PK209P_BACKWARD = createSize("pk209p_backward", 0.915f / 2f);
    public static final BogeySizes.BogeySize SW220K = createSize("sw220k", 0.915f / 2f);
    public static final BogeySizes.BogeySize SW220K_BACKWARD = createSize("sw220k_backward", 0.915f / 2f);
    public static final BogeySizes.BogeySize QJ = createSize("qj", 1.5f / 2f);
    public static final BogeySizes.BogeySize QJ_BACKWARD = createSize("qj_backward", 1.5f / 2f);
    public static final BogeySizes.BogeySize SW160 = createSize("sw160", 0.915f / 2f);
    public static final BogeySizes.BogeySize DT206 = createSize("dt206", 0.915f / 2f);
    public static final BogeySizes.BogeySize SKTB200 = createSize("sktb200", 0.43f);
    public static final BogeySizes.BogeySize CRH1A_MOTOR = createSize("crh1a_motor", 7.328f / 16f);
    public static final BogeySizes.BogeySize CRH1A_TRAILER = createSize("crh1a_trailer", 7.328f / 16f);

    // --- Internal descriptor AbstractBogeyBlocks (under hexie_aeronautics: namespace) ---
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_CW2 = desc("cw2", BogeySizes.SMALL, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.CW2);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_PK209P = desc("pk209p", PK209P, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.PK209P);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_PK209P_NO_MOTOR = desc("pk209p_no_motor", PK209P_NO_MOTOR, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.PK209P_NO_MOTOR);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_PK209P_BACKWARD = desc("pk209p_backward", PK209P_BACKWARD, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.PK209P_BACKWARD);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_SW220K = desc("sw220k", SW220K, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.SW220K);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_SW220K_BACKWARD = desc("sw220k_backward", SW220K_BACKWARD, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.SW220K_BACKWARD);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_SW160 = desc("sw160", SW160, () -> AeronauticsBogeyStyles.HXSTANDARDBOGEY, BuiltinBogeyModel.SW160);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_DF11G = desc("df11g", BogeySizes.SMALL, () -> AeronauticsBogeyStyles.LOCOBOGEY, BuiltinBogeyModel.DF11G);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_DF11G_BACKWARD = desc("df11g_backward", BACKWARD, () -> AeronauticsBogeyStyles.LOCOBOGEY, BuiltinBogeyModel.DF11G_BACKWARD);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_SS7D_FRONT = desc("ss7d_front", SS7D_FRONT, () -> AeronauticsBogeyStyles.LOCOBOGEY, BuiltinBogeyModel.SS7D_FRONT);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_QJ = desc("qj", QJ, () -> AeronauticsBogeyStyles.STEAMBOGEY, BuiltinBogeyModel.QJ);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_QJ_BACKWARD = desc("qj_backward", QJ_BACKWARD, () -> AeronauticsBogeyStyles.STEAMBOGEY, BuiltinBogeyModel.QJ_BACKWARD);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_DT206 = desc("dt206", DT206, () -> AeronauticsBogeyStyles.CRHBOGEY, BuiltinBogeyModel.DT206);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_SKTB200 = desc("sktb200", SKTB200, () -> AeronauticsBogeyStyles.CRHBOGEY, BuiltinBogeyModel.SKTB200);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_CRH1A_MOTOR = desc("crh1a_motor", CRH1A_MOTOR, () -> AeronauticsBogeyStyles.CRHBOGEY, BuiltinBogeyModel.CRH1A_MOTOR);
    private static final DeferredHolder<Block, SimurailBogeyDescriptorBlock> BLK_CRH1A_TRAILER = desc("crh1a_trailer", CRH1A_TRAILER, () -> AeronauticsBogeyStyles.CRHBOGEY, BuiltinBogeyModel.CRH1A_TRAILER);

    // --- 4 Canonical BogeyStyles (exact hexie: IDs) ---
    public static final BogeyStyle HXSTANDARDBOGEY = new BogeyStyle.Builder(HexieAeronauticsMod.hexieId("hxstandardbogey"), HEXIE_CYCLE_GROUP)
            .displayName(Component.translatable("hexie.bogeys.styles.hxstandardbogey"))
            .size(BogeySizes.SMALL, bogey(BLK_CW2), renderer("cw2"))
            .size(PK209P, bogey(BLK_PK209P), renderer("pk209p"))
            .size(PK209P_NO_MOTOR, bogey(BLK_PK209P_NO_MOTOR), renderer("pk209p_no_motor"))
            .size(PK209P_BACKWARD, bogey(BLK_PK209P_BACKWARD), renderer("pk209p_backward"))
            .size(SW220K, bogey(BLK_SW220K), renderer("sw220k"))
            .size(SW220K_BACKWARD, bogey(BLK_SW220K_BACKWARD), renderer("sw220k_backward"))
            .size(SW160, bogey(BLK_SW160), renderer("sw160"))
            .contactParticle(ParticleTypes.CRIT)
            .smokeParticle(ParticleTypes.POOF)
            .soundEvent(AllSoundEvents.TRAIN2::getMainEvent)
            .build();

    public static final BogeyStyle LOCOBOGEY = new BogeyStyle.Builder(HexieAeronauticsMod.hexieId("loco"), HEXIE_CYCLE_GROUP)
            .displayName(Component.translatable("hexie.bogeys.styles.loco"))
            .size(BogeySizes.SMALL, bogey(BLK_DF11G), renderer("df11g"))
            .size(BACKWARD, bogey(BLK_DF11G_BACKWARD), renderer("df11g_backward"))
            .size(SS7D_FRONT, bogey(BLK_SS7D_FRONT), renderer("ss7d_front"))
            .build();

    public static final BogeyStyle STEAMBOGEY = new BogeyStyle.Builder(HexieAeronauticsMod.hexieId("steambogey"), HEXIE_CYCLE_GROUP)
            .displayName(Component.translatable("hexie.bogeys.styles.steambogey"))
            .size(QJ, bogey(BLK_QJ), renderer("qj"))
            .size(QJ_BACKWARD, bogey(BLK_QJ_BACKWARD), renderer("qj_backward"))
            .build();

    public static final BogeyStyle CRHBOGEY = new BogeyStyle.Builder(HexieAeronauticsMod.hexieId("crhbogey"), HEXIE_CYCLE_GROUP)
            .displayName(Component.translatable("hexie.bogeys.styles.crhbogey"))
            .size(DT206, bogey(BLK_DT206), renderer("dt206"))
            .size(SKTB200, bogey(BLK_SKTB200), renderer("sktb200"))
            .size(CRH1A_MOTOR, bogey(BLK_CRH1A_MOTOR), renderer("crh1a_motor"))
            .size(CRH1A_TRAILER, bogey(BLK_CRH1A_TRAILER), renderer("crh1a_trailer"))
            .build();

    private AeronauticsBogeyStyles() {}

    public static void register(IEventBus modBus) {
        DESCRIPTOR_BLOCKS.register(modBus);
        HexieAeronauticsMod.LOGGER.info("Registered 4 Create BogeyStyles (16 bogey sizes) for SimuRail compatibility.");
    }

    private static BogeySizes.BogeySize createSize(String name, float wheelRadius) {
        BogeySizes.BogeySize size = new BogeySizes.BogeySize(HexieAeronauticsMod.hexieId(name), wheelRadius);
        BogeySizes.register(size);
        return size;
    }

    private static DeferredHolder<Block, SimurailBogeyDescriptorBlock> desc(
            String key, BogeySizes.BogeySize size, Supplier<BogeyStyle> style, BuiltinBogeyModel model) {
        var geom = model.profile().geometry();
        return DESCRIPTOR_BLOCKS.register("simurail_bogey_" + key, () -> new SimurailBogeyDescriptorBlock(
                BlockBehaviour.Properties.of().strength(4.0f, 6.0f).sound(SoundType.METAL).noOcclusion().noLootTable(),
                size, style, geom.axleSpan(), geom.wheelRadius()));
    }

    private static Supplier<AbstractBogeyBlock<?>> bogey(DeferredHolder<Block, SimurailBogeyDescriptorBlock> holder) {
        return holder::get;
    }

    private static Supplier<Supplier<? extends BogeyStyle.SizeRenderer>> renderer(String bogeyModelKey) {
        return () -> () -> {
            CoreBackedCreateBogeyRenderer r = new CoreBackedCreateBogeyRenderer(bogeyModelKey);
            return new BogeyStyle.SizeRenderer(r, r::createVisual);
        };
    }
}
