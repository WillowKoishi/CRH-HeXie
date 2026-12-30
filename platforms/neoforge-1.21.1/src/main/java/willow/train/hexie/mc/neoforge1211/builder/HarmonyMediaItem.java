package willow.train.hexie.mc.neoforge1211.builder;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.builder.carrier.DeployAndPickupService;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Harmony Floppy ({@link StorageMediaRef.MediaKind#FLOPPY}) and Harmony Magneto-Optical Disc
 * ({@link StorageMediaRef.MediaKind#MAGNETO_OPTICAL_DISC}) native MC 1.21.1 item.
 *
 * <p>Uses the same pickup path for on-track, derailed and end-of-track carriages.
 * {@link willow.train.hexie.base.picking.RayPickService} resolves the deployment target within
 * 4.5 metres. {@link DeployAndPickupService} handles deployment. Prefabs resolve lazily via
 * {@link CarriageFlowPrefabBridge#resolveIfPrefab}. Deployment does not couple distant cars.
 * The item stores an archive reference, keeping the raw {@code .crh} data on the server.
 */
public final class HarmonyMediaItem extends Item {
    public static final String PREFAB_SCHEMATIC_TAG = "HexiePrefabSchematic";
    public static final String PREFAB_MODEL_ID_TAG = "HexiePrefabModelId";
    public static final String PREFAB_TITLE_TAG = "HexiePrefabTitle";
    public static final String PREFAB_ICON_TAG = "HexiePrefabSchematicIcon";
    public static final String DEPLOY_REVERSED_TAG = "HexieDeployReversed";

    private static final double CARRIAGE_PICKUP_REACH_M = 6.0;
    private static final TagKey<Block> CREATE_TRACKS_TAG = TagKey.create(
            Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("create", "tracks"));
    private final StorageMediaRef.MediaKind mediaKind;

    public HarmonyMediaItem(StorageMediaRef.MediaKind mediaKind, Properties props) {
        super(props.stacksTo(1));
        this.mediaKind = mediaKind;
    }

    public StorageMediaRef.MediaKind mediaKind() { return mediaKind; }

    public StorageMediaRef readRef(ItemStack stack) {
        return NeoForgeMediaItemCodec.read(stack, mediaKind);
    }

    public void writeRef(ItemStack stack, StorageMediaRef ref) {
        clearPrefabTags(stack);
        NeoForgeMediaItemCodec.write(stack, ref);
    }

    /** Returns {@code true} if {@code stack} is a Harmony Floppy carrying a lightweight CarriageFlow prefab reference. */
    public static boolean hasPrefabSchematic(ItemStack stack) {
        if (stack == null || stack.isEmpty()
                || !(stack.getItem() instanceof HarmonyMediaItem media)
                || media.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
            return false;
        }
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return false;
        CompoundTag tag = cd.copyTag();
        return tag.contains(PREFAB_SCHEMATIC_TAG, Tag.TAG_STRING)
                && !tag.getString(PREFAB_SCHEMATIC_TAG).isBlank();
    }

    /** Returns {@code true} if {@code stack} holds either a compiled {@link StorageMediaRef} or a CarriageFlow prefab reference. */
    public boolean isLoadedOrPrefab(ItemStack stack) {
        return readRef(stack).isLoaded() || hasPrefabSchematic(stack);
    }

    /** Reads the display title recorded on a CarriageFlow prefab floppy, falling back to its model ID if blank. */
    public static String readPrefabTitle(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return "";
        CompoundTag tag = cd.copyTag();
        String title = tag.contains(PREFAB_TITLE_TAG, Tag.TAG_STRING) ? tag.getString(PREFAB_TITLE_TAG).trim() : "";
        if (!title.isEmpty()) return title;
        return tag.contains(PREFAB_MODEL_ID_TAG, Tag.TAG_STRING) ? tag.getString(PREFAB_MODEL_ID_TAG).trim() : "";
    }

    /** Returns {@code true} if the player left-clicked to flip deploy direction 180° (front/back). */
    public static boolean isDeployReversed(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null || cd.isEmpty()) return false;
        return cd.copyTag().getBoolean(DEPLOY_REVERSED_TAG);
    }

    /** Sets the 180° deploy orientation flip flag on a Harmony Floppy / Magneto-Optical Disc stack. */
    public static void setDeployReversed(ItemStack stack, boolean reversed) {
        if (stack == null || stack.isEmpty()) return;
        CustomData existing = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag root = existing != null ? existing.copyTag() : new CompoundTag();
        if (reversed) {
            root.putBoolean(DEPLOY_REVERSED_TAG, true);
        } else {
            root.remove(DEPLOY_REVERSED_TAG);
        }
        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    /** Toggles the 180° deploy orientation flip flag and returns the new value. */
    public static boolean toggleDeployReversed(ItemStack stack) {
        boolean next = !isDeployReversed(stack);
        setDeployReversed(stack, next);
        return next;
    }

    /** Strips lightweight CarriageFlow prefab metadata and programmatic item name when overwriting or consuming a prefab stack. */
    public static void clearPrefabTags(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return;
        CompoundTag tag = cd.copyTag();
        boolean removed = false;
        if (tag.contains(PREFAB_SCHEMATIC_TAG)) { tag.remove(PREFAB_SCHEMATIC_TAG); removed = true; }
        if (tag.contains(PREFAB_MODEL_ID_TAG)) { tag.remove(PREFAB_MODEL_ID_TAG); removed = true; }
        if (tag.contains(PREFAB_TITLE_TAG)) { tag.remove(PREFAB_TITLE_TAG); removed = true; }
        if (tag.contains(PREFAB_ICON_TAG)) { tag.remove(PREFAB_ICON_TAG); removed = true; }
        if (removed) {
            if (tag.isEmpty()) {
                stack.remove(DataComponents.CUSTOM_DATA);
            } else {
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            }
            stack.remove(DataComponents.ITEM_NAME);
        }
    }

    static boolean isTrackBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block block = state.getBlock();
        if (block instanceof McIntosh128KBlock || block instanceof CarriageAssemblyBenchBlock) {
            return false;
        }
        if (state.is(CREATE_TRACKS_TAG)) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id != null && "hexie_straight_track".equals(id.getNamespace()) && "straight_track".equals(id.getPath())) {
            return true;
        }
        return block.getClass().getSimpleName().endsWith("TrackBlock");
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        Level level = context.getLevel();
        if (player == null || level == null) return InteractionResult.PASS;
        BlockState state = level.getBlockState(context.getClickedPos());
        boolean trackBlock = isTrackBlock(state);
        if (!trackBlock) {
            if (!level.isClientSide && !isLoadedOrPrefab(stack)) {
                Optional<PickableTarget.Hit> hitOpt = NeoForgeRayPickBridge.pickCarriageBody(player, CARRIAGE_PICKUP_REACH_M);
                if (hitOpt.isPresent()) {
                    double blockDistSq = SableCompatHooks.logicalDistanceSquared(
                            level, player.getEyePosition(), context.getClickedPos(), context.getClickLocation());
                    double hitDist = hitOpt.get().distance();
                    if (hitDist * hitDist <= blockDistSq + 1e-4) {
                        return handleUse(level, player, context.getHand(), stack, context.getClickLocation(), false).getResult();
                    }
                }
            }
            return InteractionResult.PASS;
        }
        // Intercept track blocks BEFORE Create's TrackBlock#useItemOn (which returns SUCCESS on client
        // and swallows right-clicks so Item#use never fires on straight track blocks).
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        return handleUse(level, player, context.getHand(), stack, context.getClickLocation(), true).getResult();
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        Level level = context.getLevel();
        if (player == null || level == null) return InteractionResult.PASS;
        Block clickedBlock = level.getBlockState(context.getClickedPos()).getBlock();
        if (clickedBlock instanceof CarriageAssemblyBenchBlock || clickedBlock instanceof McIntosh128KBlock) {
            return InteractionResult.PASS;
        }
        ItemStack stack = context.getItemInHand();
        if (!isLoadedOrPrefab(stack)) {
            return InteractionResult.PASS;
        }
        // Reached only when the clicked non-track block did not consume the click (e.g. ground/ballast
        // directly under a floating straight rail). Handle deployment here so client does not send a
        // duplicate useItem packet after the floppy is emptied.
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        return handleUse(level, player, context.getHand(), stack, context.getClickLocation(), false).getResult();
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.pass(stack);
        return handleUse(level, player, hand, stack, null, false);
    }

    /** The server uses exactly this selection for both a preview request and a right click. */
    static DeployAndPickupService.RailHit pickDeployment(Player player, ItemStack stack, TrackNetwork network,
                                                        Vec3 clickLocation, boolean clickedTrackBlock) {
        String dimId = player.level().dimension().location().toString();
        DeployAndPickupService.RailHit railHit = null;
        Optional<PickableTarget.Hit> railOpt = NeoForgeRayPickBridge.pickFloatingRail(
                player, DeployAndPickupService.MAX_FLOATING_RAIL_RAYCAST_METERS);
        if (railOpt.isPresent() && railOpt.get().payload() instanceof DeployAndPickupService.RailHit hit) {
            railHit = hit;
        } else if (clickLocation != null && network != null) {
            // Clicking the wide sleeper edge or tilted RailX straight block may sit just outside the 0.75m
            // floating-rail ray tube; snap cleanly to the nearest rail centerline around the clicked point.
            double snapRadius = clickedTrackBlock ? 1.5 : 0.9;
            railHit = DeployAndPickupService.findNearestRailPoint(
                    network,
                    NeoForgeRayPickBridge.toVec(clickLocation),
                    NeoForgeRayPickBridge.toVec(player.getLookAngle()),
                    NeoForgeHexieServerState.knownTrackEdgeIds(dimId),
                    snapRadius).orElse(null);
        }
        if (railHit == null || !isDeployReversed(stack) || railHit.edge() == null || network == null) {
            return railHit;
        }
        double length = network.arcLength(railHit.edge().edgeId()).length();
        return new DeployAndPickupService.RailHit(railHit.edge().reverse(),
                Math.clamp(length - railHit.arcOffsetMeters(), 0.0, length), railHit.hitPoint());
    }

    private InteractionResultHolder<ItemStack> handleUse(
            Level level,
            Player player,
            InteractionHand hand,
            ItemStack stack,
            Vec3 clickLocation,
            boolean clickedTrackBlock) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (sim == null || storeOpt.isEmpty()) return InteractionResultHolder.pass(stack);
        ContentAssetStore assetStore = storeOpt.get();

        StorageMediaRef ref = readRef(stack);
        boolean prefabFloppy = false;
        if (ref.isEmpty() && mediaKind == StorageMediaRef.MediaKind.FLOPPY) {
            // Check CarriageFlow prefab floppy BEFORE entering empty-media pickup so a prefab stack
            // is never accidentally overwritten by right-clicking a live carriage.
            boolean taggedPrefab = hasPrefabSchematic(stack);
            try {
                Optional<StorageMediaRef> prefabOpt = CarriageFlowPrefabBridge.resolveIfPrefab(
                        stack, assetStore, HexieCore.bogeys(), HexieCore.couplers());
                if (prefabOpt.isPresent() && prefabOpt.get().isLoaded()) {
                    ref = prefabOpt.get();
                    prefabFloppy = true;
                } else if (taggedPrefab) {
                    player.displayClientMessage(Component.literal("Invalid prefab carriage schematic")
                            .withStyle(ChatFormatting.RED), true);
                    return InteractionResultHolder.fail(stack);
                }
            } catch (IOException ex) {
                player.displayClientMessage(Component.literal("Prefab load failed: " + ex.getMessage())
                        .withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            }
        }

        if (ref.isEmpty()) {
            // Sole authorized manual pickup & derailment recovery path (via Z0 RayPickService)
            if (MediaRackCargo.hasReceipt(stack)) {
                player.displayClientMessage(Component.translatable("message.hexie.media.luggage_invalid")
                        .withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            }
            Optional<PickableTarget.Hit> hitOpt = NeoForgeRayPickBridge.pickCarriageBody(player, CARRIAGE_PICKUP_REACH_M);
            if (hitOpt.isEmpty() || !(hitOpt.get().payload() instanceof ConsistPickTarget.HitPayload payload)) {
                return InteractionResultHolder.pass(stack);
            }
            try {
                String author = ref.author().isBlank() ? player.getGameProfile().getName() : ref.author();
                var cargo = MediaRackCargo.get(level);
                MediaTrainStateBridge.CapturedPickup captured = MediaTrainStateBridge.captureForPickup(
                        level.getServer(), payload.trainId(), payload.carriageId(), mediaKind);
                DeployAndPickupService.PickupResult res = mediaKind == StorageMediaRef.MediaKind.FLOPPY
                        ? DeployAndPickupService.pickUpCarriageWithFloppy(
                                payload.carriageId(), sim.consists(), assetStore,
                                HexieCore.archives(), ref.title(), author,
                                System.currentTimeMillis(), "3.0.0", captured.trainState())
                        : DeployAndPickupService.pickUpConsistWithMagnetoOpticalDisc(
                                payload.trainId(), sim.consists(), assetStore,
                                HexieCore.archives(), ref.title(), author,
                                System.currentTimeMillis(), "3.0.0", captured.trainState());
                if (res.success() && res.populatedMedia() != null) {
                    writeRef(stack, res.populatedMedia());
                    cargo.store(stack, res.populatedMedia(), res.archive());
                    NeoForgeHexieServerState.markSavedDirty();
                    captured.commit();
                    player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
                    return InteractionResultHolder.success(stack);
                }
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            } catch (IOException ex) {
                player.displayClientMessage(Component.literal("Pickup failed: " + ex.getMessage()).withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            }
        }

        // Loaded or resolved prefab media: 4.5m floating-rail Z0 raycast -> standalone deployment (ZERO 36m auto-coupling!)
        String dimId = level.dimension().location().toString();
        TrackNetwork network = NeoForgeHexieServerState.trackNetwork(dimId);
        var effectiveHit = pickDeployment(player, stack, network, clickLocation, clickedTrackBlock);
        if (effectiveHit == null) {
            player.displayClientMessage(Component.literal("Aim within 4.5m of a track to deploy")
                    .withStyle(ChatFormatting.YELLOW), true);
            return InteractionResultHolder.pass(stack);
        }
        try (var claim = MediaRackCargo.get(level).reserve(stack, ref)) {
            DeployAndPickupService.DeployResult res = DeployAndPickupService.deployOntoRail(
                    ref, effectiveHit, sim.consists(), assetStore,
                    HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers(), dimId, claim.cargo);
            if (res.success() && res.spawnedConsist() != null) {
                try {
                    MediaTrainStateBridge.restoreOnDeploy(
                            level.getServer(),
                            res.spawnedConsist().trainId(),
                            res.trainState(),
                            player.getUUID(),
                            player.getGameProfile().getName());
                    sim.attachConsistToTrack(res.spawnedConsist(), dimId,
                            network, effectiveHit.edge(), effectiveHit.arcOffsetMeters());
                } catch (RuntimeException attachFailure) {
                    try {
                        sim.consists().pickUpConsistWithMagnetoOpticalDisc(res.spawnedConsist().trainId());
                    } catch (RuntimeException ignored) {
                        // Already absent
                    }
                    player.displayClientMessage(Component.literal("Deploy failed: " + attachFailure.getMessage())
                            .withStyle(ChatFormatting.RED), true);
                    return InteractionResultHolder.fail(stack);
                }
                claim.commit();
                NeoForgeHexieServerState.markSavedDirty();
                if (!prefabFloppy || !player.getAbilities().instabuild) {
                    writeRef(stack, StorageMediaRef.empty(mediaKind));
                }
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
                return InteractionResultHolder.success(stack);
            }
            player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        } catch (MediaRackCargo.InvalidReceipt ex) {
            player.displayClientMessage(Component.translatable("message.hexie.media.luggage_invalid")
                    .withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        } catch (IOException ex) {
            player.displayClientMessage(Component.literal("Deploy failed: " + ex.getMessage()).withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        }
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return NeoForgeMediaItemCodec.loaded(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        StorageMediaRef ref = readRef(stack);
        if (MediaRackCargo.hasReceipt(stack)) {
            tooltip.add(Component.translatable("tooltip.hexie.media.luggage").withStyle(ChatFormatting.GOLD));
        }
        if (ref.isLoaded() || !ref.trainName().isBlank()) {
            tooltip.add(Component.translatable("tooltip.hexie.media.train_name", ref.trainName().isBlank()
                    ? Component.translatable("gui.hexie.media.unnamed_train") : ref.trainName()).withStyle(ChatFormatting.GREEN));
        }
        if (!ref.ownerName().isBlank()) {
            tooltip.add(Component.translatable("tooltip.hexie.media.owner", ref.ownerName())
                    .withStyle(ChatFormatting.YELLOW));
        }
        if (ref.hasNativeSchedule()) {
            tooltip.add(Component.translatable("tooltip.hexie.media.native_schedule")
                    .withStyle(ChatFormatting.GOLD));
        }
        if (ref.isLoaded() || !ref.title().isBlank() || !ref.author().isBlank()) {
            tooltip.add(Component.translatable("tooltip.hexie.media.title", ref.title().isBlank()
                    ? Component.translatable("gui.hexie.media.untitled") : ref.title()).withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("tooltip.hexie.media.author", ref.author().isBlank()
                    ? Component.translatable("gui.hexie.media.unknown") : ref.author()).withStyle(ChatFormatting.GRAY));
        }
        if (ref.isEmpty()) {
            if (hasPrefabSchematic(stack)) {
                String title = readPrefabTitle(stack);
                if (!title.isEmpty()) {
                    tooltip.add(Component.literal(title).withStyle(ChatFormatting.AQUA));
                }
                tooltip.add(Component.translatable("tooltip.hexie.media.prefab_carriage")
                        .withStyle(ChatFormatting.GRAY));
                tooltip.add(Component.translatable("tooltip.hexie.media.flip_hint")
                        .withStyle(ChatFormatting.DARK_GRAY));
                return;
            }
            tooltip.add(Component.translatable("tooltip.hexie.media.empty").withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.literal(
                ref.carriageCount() + " car(s) | " + ref.blockCount() + " blocks | floor " + ref.floorHeight())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(isDeployReversed(stack)
                        ? "gui.hexie.media.deploy_direction.reversed"
                        : "gui.hexie.media.deploy_direction.forward")
                .withStyle(isDeployReversed(stack) ? ChatFormatting.GOLD : ChatFormatting.GREEN));
        tooltip.add(Component.translatable("tooltip.hexie.media.flip_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.literal("SHA-256: " + ref.archiveHash().hex().substring(0, 12))
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
