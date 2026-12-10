package willow.train.hexie.mc.neoforge1211.packs;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.mc.neoforge1211.carbody.HexieSeatBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PantographBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Carriage25GBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Cr200jFrontBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh1aAndSs7dHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor45Block;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor6Block;
import willow.train.hexie.mc.neoforge1211.packs.blocks.LocomotiveBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.WindowAndLadderBlocks;
import willow.train.hexie.mc.neoforge1211.packs.carriage25.Carriage25PackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.cr200j.Cr200jPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.crh1a.Crh1aPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.crh2a.Crh2aPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.df11g.Df11gPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.hxd3d.Hxd3dPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.qj.QjPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.series25.Series25PackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper;
import willow.train.hexie.mc.neoforge1211.packs.ss7d.Ss7dPackRegistries;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberInteraction;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/**
 * Thin Z11 NeoForge pack coordinator delegating all 9 built-in rolling-stock packs to their own
 * isolated subpackages while registering shared catalog blocks, pack BlockEntities, panel
 * conversions, {@link PartStructures.OwnerResolver}s, {@link HexieSeatBlock.ConsoleResolver},
 * and {@link ColoredBrushItem.HeadNumberHook}.
 */
public final class NeoForgePacksRegistries {
    public static final DeferredRegister.Blocks BLOCKS = PackRegistrationHelper.BLOCKS;
    public static final DeferredRegister.Items ITEMS = PackRegistrationHelper.ITEMS;
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = PackRegistrationHelper.BLOCK_ENTITIES;

    private static final AtomicBoolean OWNER_RESOLVERS_REGISTERED = new AtomicBoolean(false);

    // ---- Shared Core Interior / Roof / Slab Catalog Blocks ----
    public static final DeferredBlock<HexieSeatBlock.HardSeat4Block> SEAT_YZ =
            reg("seat_yz", () -> new HexieSeatBlock.HardSeat4Block(passengerSeatProps()));
    public static final DeferredBlock<HexieSeatBlock.WaterloggedSeatBlock> SEAT_RZ =
            reg("seat_rz", () -> new HexieSeatBlock.WaterloggedSeatBlock(passengerSeatProps()));
    public static final DeferredBlock<HexieSeatBlock.HardSeat4Block> YZ_SEAT22 =
            reg("yz_seat22", () -> new HexieSeatBlock.HardSeat4Block(hardSeat22Props()));
    public static final DeferredBlock<PantographBlock> PANTOGRAPH =
            reg("pantograph", () -> new PantographBlock(copperProps().mapColor(MapColor.NONE)));
    public static final DeferredBlock<FacingAndHingeBlocks.StaticFrontBlock> QJ_POT_CARCASS =
            QjPackRegistries.QJ_POT_CARCASS;
    public static final DeferredBlock<FacingAndHingeBlocks.FacingBlock> SLAB_25_MARSHALLED_TOP =
            reg("slab_25_marshalled_top", () -> new FacingAndHingeBlocks.FacingBlock(
                    copperProps().mapColor(MapColor.NONE),
                    s -> PackCollisionShapes.TOP_PANEL_SLAB));
    public static final DeferredBlock<PackDrivingConsoleBlock> TEST_DRIVING_CONSOLE =
            reg("test_driving_console", () -> new PackDrivingConsoleBlock(
                    metalPropsNoTool(), ConsoleKind.CRH2A_STANDARD, true, PackCollisionShapes.DRIVING_CONSOLE));

    // ---- Public Aliases Forwarding to the 9 Per-Pack Subpackages & Running Gear ----
    // Pack 1: carriage25
    public static final DeferredBlock<PackEndFaceBlocks.Carriage25GEndFaceBlock> CARRIAGE25G_ENDFACE_DC600 =
            Carriage25PackRegistries.CARRIAGE25G_ENDFACE_DC600;
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFloorBlock> CARRIAGE25G_FLOOR_DC600 =
            Carriage25PackRegistries.CARRIAGE25G_FLOOR_DC600;
    public static final DeferredBlock<? extends Part16Blocks.Crh2PanelBlock> CARRIAGE25G_PANEL_BOTTOM =
            Carriage25PackRegistries.CARRIAGE25G_PANEL_BOTTOM;
    public static final DeferredBlock<? extends Part16Blocks.Crh2PanelBlock> CARRIAGE25G_PANEL_UPPER =
            Carriage25PackRegistries.CARRIAGE25G_PANEL_UPPER;
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GCarportBlock> CARRIAGE25G_CARPORT_MID =
            Carriage25PackRegistries.CARRIAGE25G_CARPORT_MID;
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GCarportBlock> CARRIAGE25G_CARPORT_SIDE =
            Carriage25PackRegistries.CARRIAGE25G_CARPORT_SIDE;
    public static final DeferredBlock<? extends FreePlaceBlock> CARRIAGE25G_AC_KLD29 =
            Carriage25PackRegistries.CARRIAGE25G_AC_KLD29;
    public static final DeferredBlock<? extends FreePlaceBlock> CARRIAGE25G_AC_KLD40 =
            Carriage25PackRegistries.CARRIAGE25G_AC_KLD40;
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFoldingDoorLadderBlock> CARRIAGE25G_FOLDINGDOOR_LADDER =
            Carriage25PackRegistries.CARRIAGE25G_FOLDINGDOOR_LADDER;
    public static final DeferredBlock<Carriage25GBlocks.Carriage25GFoldingDoorBlock> CARRIAGE25G_FOLDING_DOOR =
            Carriage25PackRegistries.CARRIAGE25G_FOLDING_DOOR;

    // Pack 2: cr200j
    public static final DeferredBlock<Cr200jFrontBlocks.Cr200jFrontBlock> CR200J_FRONT =
            Cr200jPackRegistries.CR200J_FRONT;

    // Pack 3: crh1a
    public static final DeferredBlock<HeadFloor6Block> CRH1A_HEAD_FLOOR =
            Crh1aPackRegistries.CRH1A_HEAD_FLOOR;
    public static final DeferredBlock<Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock> CRH1A_HEAD =
            Crh1aPackRegistries.CRH1A_HEAD;
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH1A_DRIVING_CONSOLE =
            Crh1aPackRegistries.CRH1A_DRIVING_CONSOLE;
    public static final DeferredBlock<PackEndFaceBlocks.Crh1aEndFaceBlock> CRH1A_ENDFACE =
            Crh1aPackRegistries.CRH1A_ENDFACE;
    public static final DeferredBlock<Part16Blocks.Crh1FloorBlock> CRH1A_FLOOR =
            Crh1aPackRegistries.CRH1A_FLOOR;
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock> CRH1A_PSG_DOOR_MEMBER =
            Crh1aPackRegistries.CRH1A_PSG_DOOR_MEMBER;
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh1DoorBlock> CRH1A_PSG_DOOR =
            Crh1aPackRegistries.CRH1A_PSG_DOOR;
    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_MOTOR_BOGEY =
            NeoForgeRunningRegistries.CRH1A_MOTOR_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_TRAILER_BOGEY =
            NeoForgeRunningRegistries.CRH1A_TRAILER_BOGEY;

    // Pack 4: crh2a
    public static final DeferredBlock<HeadFloor45Block> CRH2A_HEAD_FLOOR =
            Crh2aPackRegistries.CRH2A_HEAD_FLOOR;
    public static final DeferredBlock<Crh2aHeadBlocks.Crh2aHeadBlock> CRH2A_HEAD =
            Crh2aPackRegistries.CRH2A_HEAD;
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH2A_DRIVING_CONSOLE =
            Crh2aPackRegistries.CRH2A_DRIVING_CONSOLE;
    public static final DeferredBlock<PackDrivingConsoleBlock> CRH2A_NONSTANDARD_DRIVING_CONSOLE =
            Crh2aPackRegistries.CRH2A_NONSTANDARD_DRIVING_CONSOLE;
    public static final DeferredBlock<HexieSeatBlock> CRH2A_DRIVER_SEAT =
            Crh2aPackRegistries.CRH2A_DRIVER_SEAT;
    public static final DeferredBlock<HexieSeatBlock> CRH2A_CAB_SEAT =
            Crh2aPackRegistries.CRH2A_CAB_SEAT;
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_CAB_DOOR =
            Crh2aPackRegistries.CRH2A_CAB_DOOR;
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_PASSENGER_DOOR =
            Crh2aPackRegistries.CRH2A_PASSENGER_DOOR;
    public static final DeferredBlock<Crh1AndCrh2DoorBlocks.Crh2DoorBlock> CRH2A_PASSENGER_DOOR_WIDE =
            Crh2aPackRegistries.CRH2A_PASSENGER_DOOR_WIDE;
    public static final DeferredBlock<Part16Blocks.Crh2aAntennaCarportBlock> CRH2A_CARPORT_MID_ANTENNA =
            Crh2aPackRegistries.CRH2A_CARPORT_MID_ANTENNA;
    public static final DeferredBlock<PackEndFaceBlocks.Crh2aEndFaceBlock> CRH2A_ENDFACE =
            Crh2aPackRegistries.CRH2A_ENDFACE;
    public static final DeferredBlock<UniversalCouplerBlock> CRH2A_AUTO_COUPLER =
            Crh2aPackRegistries.CRH2A_AUTO_COUPLER;
    public static final DeferredBlock<StandaloneBogeyBlock> DT206_BOGEY =
            NeoForgeRunningRegistries.DT206_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SKTB200_BOGEY =
            NeoForgeRunningRegistries.SKTB200_BOGEY;

    // Pack 5: df11g
    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BOGEY =
            NeoForgeRunningRegistries.DF11G_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.DF11G_BACKWARD_BOGEY;

    // Pack 6: hxd3d
    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_PANEL_RED =
            Hxd3dPackRegistries.HXD3D_PANEL_RED;
    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_PANEL_HEXIE =
            Hxd3dPackRegistries.HXD3D_PANEL_HEXIE;
    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_CARPORT_GENERAL =
            Hxd3dPackRegistries.HXD3D_CARPORT_GENERAL;
    public static final DeferredBlock<FacingAndHingeBlocks.StaticFrontBlock> HXD3D_FRONT =
            Hxd3dPackRegistries.HXD3D_FRONT;
    public static final DeferredBlock<LocomotiveBlocks.Hxd3dCabDoorBlock> HXD3D_CAB_DOOR =
            Hxd3dPackRegistries.HXD3D_CAB_DOOR;
    public static final DeferredBlock<SlabBlock> HXD3D_SLAB =
            Hxd3dPackRegistries.HXD3D_SLAB;

    // Pack 7: qj
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BOGEY =
            QjPackRegistries.QJ_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BACKWARD_BOGEY =
            QjPackRegistries.QJ_BACKWARD_BOGEY;

    // Pack 8: series25
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BOGEY =
            NeoForgeRunningRegistries.PK209P_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_NO_MOTOR_BOGEY =
            NeoForgeRunningRegistries.PK209P_NO_MOTOR_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.PK209P_BACKWARD_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW160_BOGEY =
            NeoForgeRunningRegistries.SW160_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BOGEY =
            NeoForgeRunningRegistries.SW220K_BOGEY;
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BACKWARD_BOGEY =
            NeoForgeRunningRegistries.SW220K_BACKWARD_BOGEY;
    public static final DeferredBlock<WindowAndLadderBlocks.Window25ZLevelBlock> ORIGINAL_COLOR_WINDOW_25Z_LEVEL =
            Series25PackRegistries.ORIGINAL_COLOR_WINDOW_25Z_LEVEL;
    public static final DeferredBlock<WindowAndLadderBlocks.MultiType25ZMidBlock> PANEL_25Z_ORIGINAL_MID =
            Series25PackRegistries.PANEL_25Z_ORIGINAL_MID;

    // Pack 9: ss7d
    public static final DeferredBlock<HeadFloor6Block> SS7D_HEAD_FLOOR =
            Ss7dPackRegistries.SS7D_HEAD_FLOOR;
    public static final DeferredBlock<Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock> SS7D_HEAD =
            Ss7dPackRegistries.SS7D_HEAD;
    public static final DeferredBlock<? extends FacingAndHingeBlocks.FacingBlock> SS7D_PANEL_BOTTOM =
            Ss7dPackRegistries.SS7D_PANEL_BOTTOM;
    public static final DeferredBlock<? extends FacingAndHingeBlocks.FacingBlock> SS7D_PANEL_TOP =
            Ss7dPackRegistries.SS7D_PANEL_TOP;
    public static final DeferredBlock<? extends LocomotiveBlocks.Ss7dCarportBlock> SS7D_CARPORT_MID =
            Ss7dPackRegistries.SS7D_CARPORT_MID;
    public static final DeferredBlock<LocomotiveBlocks.Ss7dSideCarportBlock> SS7D_CARPORT_SIDE =
            Ss7dPackRegistries.SS7D_CARPORT_SIDE;
    public static final DeferredBlock<LocomotiveBlocks.Ss7dDoorBlock> SS7D_DOOR =
            Ss7dPackRegistries.SS7D_DOOR;
    public static final DeferredBlock<LocomotiveBlocks.Ss7dFloorBlock> SS7D_FLOOR =
            Ss7dPackRegistries.SS7D_FLOOR;
    public static final DeferredBlock<StandaloneBogeyBlock> SS7D_FRONT_BOGEY =
            NeoForgeRunningRegistries.SS7D_FRONT_BOGEY;

    // ---- Pack-Specific BlockEntityTypes (verbatim save-compatible IDs from BlockEntitiesInit) ----
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Crh2aHeadBlocks.Crh2aHeadBlockEntity>>
            CRH2A_HEAD_BE = BLOCK_ENTITIES.register("crh2a_head", () -> {
                Set<Block> valid = new LinkedHashSet<>();
                valid.add(CRH2A_HEAD.get());
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (b instanceof Crh2aHeadBlocks.Crh2aHeadBlock) {
                        valid.add(b);
                    }
                }
                return BlockEntityType.Builder.of(
                        Crh2aHeadBlocks.Crh2aHeadBlockEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Crh1aAndSs7dHeadBlocks.Crh1aHeadBlockEntity>>
            CRH1A_HEAD_BE = BLOCK_ENTITIES.register("crh1a_head", () ->
            BlockEntityType.Builder.of(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlockEntity::new,
                    CRH1A_HEAD.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Crh1aAndSs7dHeadBlocks.Ss7dHeadBlockEntity>>
            SS7D_HEAD_BE = BLOCK_ENTITIES.register("ss7d_head", () ->
            BlockEntityType.Builder.of(Crh1aAndSs7dHeadBlocks.Ss7dHeadBlockEntity::new,
                    SS7D_HEAD.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Cr200jFrontBlocks.Cr200jFrontBlockEntity>>
            CR200J_FRONT_BE = BLOCK_ENTITIES.register("cr200j_front_block_entity", () ->
            BlockEntityType.Builder.of(Cr200jFrontBlocks.Cr200jFrontBlockEntity::new,
                    CR200J_FRONT.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PackDrivingConsoleBlockEntity>>
            DRIVING_CONSOLE_BE = BLOCK_ENTITIES.register("driving_console", () -> {
                Set<Block> valid = new LinkedHashSet<>();
                valid.add(CRH1A_DRIVING_CONSOLE.get());
                valid.add(CRH2A_DRIVING_CONSOLE.get());
                valid.add(CRH2A_NONSTANDARD_DRIVING_CONSOLE.get());
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (b instanceof PackDrivingConsoleBlock) {
                        valid.add(b);
                    }
                }
                return BlockEntityType.Builder.of(
                        PackDrivingConsoleBlockEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    private NeoForgePacksRegistries() {}

    public static void register(IEventBus modBus) {
        Carriage25PackRegistries.init();
        Cr200jPackRegistries.init();
        Crh1aPackRegistries.init();
        Crh2aPackRegistries.init();
        Df11gPackRegistries.init();
        Hxd3dPackRegistries.init();
        QjPackRegistries.init();
        Series25PackRegistries.init();
        Ss7dPackRegistries.init();

        boolean simurailPhysicalHeadActive = net.neoforged.fml.ModList.get().isLoaded("create")
                && net.neoforged.fml.ModList.get().isLoaded("simurail");
        if (!simurailPhysicalHeadActive) {
            BLOCKS.addAlias(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            willow.train.hexie.HexieCore.MOD_ID, "crh2a_physical_head"),
                    Crh2aPackRegistries.CRH2A_HEAD.getId());
            ITEMS.addAlias(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            willow.train.hexie.HexieCore.MOD_ID, "crh2a_physical_head"),
                    Crh2aPackRegistries.CRH2A_HEAD.getId());
        }
        BLOCKS.addAlias(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                        willow.train.hexie.HexieCore.MOD_ID, "crh2a_physical_head_floor"),
                Crh2aPackRegistries.CRH2A_HEAD_FLOOR.getId());

        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
    }

    /**
     * Populates all 46 original 25-series/CR200J panel conversion mappings, registers
     * {@link PartStructures.OwnerResolver}s for {@link HeadFloor6Block}, {@link HeadFloor45Block},
     * and {@code HEAD_MOUNTED} bogeys at {@code CRH2A_BOGEY_PART} ({@code P1-23}), wires
     * {@link HexieSeatBlock.ConsoleResolver} for console-seat placement/binding, and wires
     * {@link ColoredBrushItem.HeadNumberHook} via {@link HeadNumberInteraction#asBrushHook()}.
     */
    public static void registerPackInteractions() {
        Series25PackRegistries.registerPanelConversions();
        Cr200jPackRegistries.registerPanelConversions();

        if (OWNER_RESOLVERS_REGISTERED.compareAndSet(false, true)) {
            PartStructures.registerOwnerResolver(Crh2aHeadBlocks::owner);
            PartStructures.registerOwnerResolver(NeoForgePacksRegistries::resolveHeadFloor6Owner);
        }

        HexieSeatBlock.setConsoleResolver(new HexieSeatBlock.ConsoleResolver() {
            @Override
            public Direction consoleFacingForSeat(BlockGetter level, BlockPos seatPos) {
                if (level == null || seatPos == null) return null;
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos probe = seatPos.relative(dir);
                    BlockState ps = level.getBlockState(probe);
                    if (ps.getBlock() instanceof PackDrivingConsoleBlock
                            && ps.getValue(HorizontalDirectionalBlock.FACING) == dir) {
                        return dir;
                    }
                }
                return null;
            }

            @Override
            public HexieSeatBlock.ConsoleInfo adjacentConsole(BlockGetter level, BlockPos seatPos, Direction seatFacing) {
                if (level == null || seatPos == null || seatFacing == null || !seatFacing.getAxis().isHorizontal()) {
                    return null;
                }
                BlockPos front = seatPos.relative(seatFacing);
                BlockState fs = level.getBlockState(front);
                if (fs.getBlock() instanceof PackDrivingConsoleBlock c
                        && fs.getValue(HorizontalDirectionalBlock.FACING) == seatFacing) {
                    return new HexieSeatBlock.ConsoleInfo(front, c.isSimpleMode());
                }
                return null;
            }
        });

        ColoredBrushItem.setHeadNumberHook(HeadNumberInteraction.asBrushHook());
    }

    private static BlockPos resolveHeadFloor6Owner(BlockGetter level, BlockPos pos, BlockState state) {
        if (level == null || pos == null || state == null || !(state.getBlock() instanceof HeadFloor6Block floor)) {
            return null;
        }
        BlockPos root = floor.partRoot(level, pos, state);
        if (root == null) return null;
        if (level instanceof Level world && !world.hasChunkAt(root)) return null;
        BlockState owner = level.getBlockState(root);
        Direction facing = state.getValue(HeadFloor6Block.FACING);
        if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock crh1
                && crh1.floorBlock() == floor
                && owner.getValue(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock.FACING) == facing) {
            return root;
        }
        if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock ss7d
                && ss7d.floorBlock() == floor
                && owner.getValue(Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock.FACING) == facing) {
            return root;
        }
        return null;
    }
}
