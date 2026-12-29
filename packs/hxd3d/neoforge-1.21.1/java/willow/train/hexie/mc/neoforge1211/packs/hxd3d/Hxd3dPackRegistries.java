package willow.train.hexie.mc.neoforge1211.packs.hxd3d;

import static willow.train.hexie.mc.neoforge1211.packs.shared.PackRegistrationHelper.*;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.registries.DeferredBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.FacingAndHingeBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.LocomotiveBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.packs.hxd3d.Hxd3dPack;

/**
 * Pack 6: {@code hxd3d} (6 blocks — Harmony HXD3D electric locomotive), matching
 * {@code BlockInit}, {@code LocomotiveFrontBlockRegistration}, and {@code HXD3DPanelBlocks}
 * verbatim (all 6 blocks require the correct tool for drops; {@code hxd3d_carport_general}
 * uses {@code moduleType = 2 -> supportsPassengerDisplay = false}).
 */
public final class Hxd3dPackRegistries {
    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_PANEL_RED =
            reg("hxd3d_panel_red", () -> new FacingAndHingeBlocks.DisplayFacingBlock(
                    copperProps().mapColor(MapColor.NONE),
                    s -> PackCollisionShapes.jsonShape("centered_panel", s.getValue(HorizontalDirectionalBlock.FACING)),
                    null,
                    Hxd3dPack.supportsPassengerDisplay(Hxd3dPack.MODULE_PANEL_RED)));

    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_PANEL_HEXIE =
            reg("hxd3d_panel_hexie", () -> new FacingAndHingeBlocks.DisplayFacingBlock(
                    copperProps().mapColor(MapColor.NONE),
                    s -> PackCollisionShapes.jsonShape("centered_wide_panel", s.getValue(HorizontalDirectionalBlock.FACING)),
                    null,
                    Hxd3dPack.supportsPassengerDisplay(Hxd3dPack.MODULE_PANEL_HEXIE)));

    public static final DeferredBlock<FacingAndHingeBlocks.DisplayFacingBlock> HXD3D_CARPORT_GENERAL =
            reg("hxd3d_carport_general", () -> new FacingAndHingeBlocks.DisplayFacingBlock(
                    copperProps().mapColor(MapColor.NONE),
                    s -> PackCollisionShapes.jsonShape("lower_half_slab", s.getValue(HorizontalDirectionalBlock.FACING)),
                    null,
                    Hxd3dPack.supportsPassengerDisplay(Hxd3dPack.MODULE_CARPORT_GENERAL)));

    public static final DeferredBlock<FacingAndHingeBlocks.StaticFrontBlock> HXD3D_FRONT =
            regStaticFront("hxd3d_front", FacingAndHingeBlocks.StaticFrontBlock::new);

    public static final DeferredBlock<LocomotiveBlocks.Hxd3dCabDoorBlock> HXD3D_CAB_DOOR =
            reg("hxd3d_cab_door", () -> new LocomotiveBlocks.Hxd3dCabDoorBlock(
                    copperProps().mapColor(MapColor.WATER)));

    public static final DeferredBlock<SlabBlock> HXD3D_SLAB =
            reg("hxd3d_slab", () -> new SlabBlock(deepslateProps()) {
                @Override
                protected VoxelShape getCollisionShape(
                        BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
                    return PackCollisionShapes.FLOOR_COLLISION;
                }
            });

    private Hxd3dPackRegistries() {}

    public static void init() {}
}
