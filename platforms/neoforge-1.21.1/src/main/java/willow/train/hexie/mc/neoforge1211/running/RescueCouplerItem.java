package willow.train.hexie.mc.neoforge1211.running;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;

/**
 * Removable, reversible CRH2A-auto / standard-knuckle rescue coupler adapter ({@code hexie:crh2a_rescue_coupler}).
 * Right-click a compatible {@link AdapterMountableCoupler} (standalone Janney, CRH2A auto, or 25G DC600V end-face)
 * to mount (disallowed on direct-only Scharfenberg); sneak + empty-hand right-click the coupler head to unmount.
 */
public final class RescueCouplerItem extends Item {
    public static final String ADAPTER_ID = CouplerAdapterRules.RESCUE_COUPLER_ID;
    public static final String AUTO_MODEL = CouplerAdapterRules.AUTO_MODEL;
    public static final String KNUCKLE_MODEL = CouplerAdapterRules.KNUCKLE_MODEL;

    public static final CouplerCellData.AdapterRecord DEFAULT_ADAPTER = new CouplerCellData.AdapterRecord(
            ADAPTER_ID,
            AUTO_MODEL,
            KNUCKLE_MODEL,
            CouplerAdapterRules.RESCUE_ADAPTER_THICKNESS,
            CouplerAdapterRules.RESCUE_ADAPTER_OFFSET);

    public RescueCouplerItem(Properties properties) {
        super(properties);
    }

    public static @Nullable CouplerGeometryLoader.CouplerShapeSet geometry() {
        return CouplerGeometryLoader.load(CouplerAdapterRules.RESCUE_COUPLER_GEOMETRY_RESOURCE);
    }

    public static boolean isCompatibleCouplerModel(String modelId) {
        return CouplerAdapterRules.isCompatibleWithRescueCoupler(modelId);
    }

    public CouplerCellData.AdapterRecord adapter() {
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(this);
        String itemId = key != null ? key.toString() : ADAPTER_ID;
        if (ADAPTER_ID.equals(itemId)) {
            return DEFAULT_ADAPTER;
        }
        return new CouplerCellData.AdapterRecord(
                itemId,
                AUTO_MODEL,
                KNUCKLE_MODEL,
                CouplerAdapterRules.RESCUE_ADAPTER_THICKNESS,
                CouplerAdapterRules.RESCUE_ADAPTER_OFFSET);
    }

    /** CUSTOM_DATA may override the registered adapter definition while preserving this item's identity. */
    public @Nullable CouplerCellData.AdapterRecord adapter(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return adapter();
        }
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!data.contains(BlockEntityPayloadCodec.KEY_COUPLER_ADAPTER)) {
            return adapter();
        }
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(this);
        String itemId = key != null ? key.toString() : ADAPTER_ID;
        data.getCompound(BlockEntityPayloadCodec.KEY_COUPLER_ADAPTER).putString("Item", itemId);
        CouplerCellData.AdapterRecord configured = BlockEntityPayloadCodec.readCouplerAdapter(data);
        if (configured == null) {
            return null;
        }
        try {
            return new CouplerCellData.AdapterRecord(
                    itemId,
                    configured.firstModel(),
                    configured.secondModel(),
                    configured.thickness(),
                    configured.offset());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** Preserves the configured adapter dimensions when an installed converter is unmounted or dropped. */
    public static ItemStack stack(@Nullable CouplerCellData.AdapterRecord adapter) {
        if (adapter == null) {
            return ItemStack.EMPTY;
        }
        ResourceLocation id = ResourceLocation.tryParse(adapter.itemId());
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(id));
        if (stack.isEmpty()) {
            return stack;
        }
        CompoundTag tag = new CompoundTag();
        BlockEntityPayloadCodec.writeCouplerAdapter(tag, adapter);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static boolean hasCustomAdapterOverride(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        return custom != null && custom.copyTag().contains(BlockEntityPayloadCodec.KEY_COUPLER_ADAPTER);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof AdapterMountableCoupler coupler) || !coupler.acceptsCouplerHit(pos)) {
            return InteractionResult.PASS;
        }
        Player player = context.getPlayer();
        if (player == null || player.isSpectator() || !player.mayBuild()
                || !level.mayInteract(player, pos)
                || !player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand())
                || coupler.isCouplerAssembled(state)) {
            return InteractionResult.FAIL;
        }
        UniversalCouplerBlockEntity entity = level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity be
                ? be
                : null;
        boolean hasGeometry = coupler.couplerSurfaceMesh() != null;
        BlockHitResult requested = new BlockHitResult(
                context.getClickLocation(), context.getClickedFace(), pos, context.isInside());
        CouplerAdapterRules.HitClassification surface = hasGeometry
                ? UniversalCouplerBlock.classifySurfaceHit(coupler, state, pos, entity, player, requested)
                : null;

        String hostModel = CouplerAdapterRules.canonicalizeModelId(coupler.couplerModelId(state));
        if (hostModel.isEmpty() && entity != null) {
            hostModel = entity.resolveHostModelId();
        }
        String exposedModelForEval = (entity != null && entity.adapter() != null)
                ? entity.adapter().otherModel(hostModel)
                : hostModel;
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(this);
        String heldAdapterId = itemKey != null ? itemKey.toString() : ADAPTER_ID;

        CouplerAdapterRules.InteractionContext ctx = new CouplerAdapterRules.InteractionContext(
                exposedModelForEval != null ? exposedModelForEval : hostModel,
                coupler.allowsAdapters(state),
                hasGeometry,
                coupler.hasCoverToggle(),
                coupler.isCoverOpen(state),
                coupler.isCouplerAssembled(state),
                "",
                false,
                heldAdapterId,
                false,
                player.isShiftKeyDown(),
                player.isSpectator(),
                player.mayBuild(),
                player.getAbilities().instabuild,
                surface);

        CouplerAdapterRules.ActionDecision decision = CouplerAdapterRules.decideAdapterItemUseOn(ctx);
        if (decision.kind() == CouplerAdapterRules.ActionKind.TOGGLE_COVER) {
            coupler.toggleCouplerCover(level, pos, state);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (entity == null) {
            return InteractionResult.FAIL;
        }

        boolean allowCustomOverride = false;
        if (decision.kind() != CouplerAdapterRules.ActionKind.MOUNT_ADAPTER) {
            CouplerAdapterRules.MountOutcome mount = decision.mountOutcome();
            boolean customEligible = hasCustomAdapterOverride(context.getItemInHand())
                    && mount != null
                    && (CouplerAdapterRules.REJECT_ALREADY_MOUNTED.equals(mount.rejectKey())
                            || CouplerAdapterRules.REJECT_INCOMPATIBLE_MODEL.equals(mount.rejectKey()));
            if (!customEligible) {
                return InteractionResult.FAIL;
            }
            allowCustomOverride = true;
        }

        CouplerCellData.AdapterRecord value = adapter(context.getItemInHand());
        if (value == null) {
            return InteractionResult.FAIL;
        }
        String exposedModel = entity.adapter() == null ? hostModel : entity.adapter().otherModel(hostModel);
        if (exposedModel == null || CouplerAdapterRules.isDirectOnlyModel(exposedModel)
                || value.otherModel(exposedModel) == null) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            if (!entity.install(value)) {
                return InteractionResult.FAIL;
            }
            boolean consume = allowCustomOverride
                    ? !player.getAbilities().instabuild
                    : (decision.mountOutcome() != null && decision.mountOutcome().consumeHeldItem()
                            && !player.getAbilities().instabuild);
            if (consume) {
                context.getItemInHand().shrink(1);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
