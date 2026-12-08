package willow.train.hexie.mc.forge1201.world;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;

/**
 * MC 1.20.1 Forge implementation of API-3 {@link BlockSpace} backed directly by a live {@link Level}.
 * Enables Z6–Z10 pure-Java services (Assembly Bench, MultiBlockTransaction, GroundStationSignService,
 * CarbodyPartSwitches, ITrainsService) to run verbatim against static Minecraft worlds.
 */
public final class ForgeLevelBlockSpace implements BlockSpace {
    private static final Map<String, Map<Cell, Map<UUID, AttachmentData>>> LEVEL_ATTACHMENTS = new ConcurrentHashMap<>();

    private final Level level;
    private final UUID spaceId;
    private final AtomicLong revision = new AtomicLong(1L);
    private final Map<Cell, Map<UUID, AttachmentData>> attachments;

    public ForgeLevelBlockSpace(Level level) {
        this.level = Objects.requireNonNull(level, "level");
        String dimKey = level.dimension().location().toString();
        this.spaceId = UUID.nameUUIDFromBytes(("hexie:level:" + dimKey).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        this.attachments = LEVEL_ATTACHMENTS.computeIfAbsent(dimKey, k -> new ConcurrentHashMap<>());
    }

    public static Cell toCell(BlockPos pos) {
        return new Cell(pos.getX(), pos.getY(), pos.getZ());
    }

    public static BlockPos toBlockPos(Cell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    public static Face toFace(Direction dir) {
        return switch (dir) {
            case DOWN -> Face.DOWN;
            case UP -> Face.UP;
            case NORTH -> Face.NORTH;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            case EAST -> Face.EAST;
        };
    }

    public static Direction toDirection(Face face) {
        return switch (face) {
            case DOWN -> Direction.DOWN;
            case UP -> Direction.UP;
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case EAST -> Direction.EAST;
        };
    }

    @Override
    public UUID spaceId() {
        return spaceId;
    }

    @Override
    public boolean isCarriageSpace() {
        return false;
    }

    @Override
    public long revision() {
        return revision.get();
    }

    private static final Pose IDENTITY_POSE = new Pose(
            new willow.train.hexie.base.spatial.model.Vec(0, 0, 0),
            new willow.train.hexie.base.spatial.model.Quat(0, 0, 0, 1));

    @Override
    public Pose worldPose() {
        return IDENTITY_POSE;
    }

    @Override
    public boolean inBounds(Cell cell) {
        return level.isInWorldBounds(toBlockPos(cell));
    }

    @Override
    public BlockStateData getBlock(Cell cell) {
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos)) return BlockStateData.AIR;
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) return BlockStateData.AIR;

        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId id = new BlockId(rl.getNamespace(), rl.getPath());
        Map<String, String> props = new LinkedHashMap<>();
        for (Property<?> prop : state.getProperties()) {
            props.put(prop.getName(), valueName(state, prop));
        }

        Optional<String> beSnbt = Optional.empty();
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) {
            CompoundTag tag = be.saveWithoutMetadata();
            if (!tag.isEmpty()) {
                beSnbt = Optional.of(tag.toString());
            }
        }
        return new BlockStateData(id, props, beSnbt);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData data) {
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos)) return false;

        BlockState target;
        if (data == null || data.isAir()) {
            target = Blocks.AIR.defaultBlockState();
        } else {
            ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(data.blockId().namespace(), data.blockId().path());
            Block block = BuiltInRegistries.BLOCK.get(rl);
            target = block.defaultBlockState();
            for (var entry : data.properties().entrySet()) {
                Property<?> prop = block.getStateDefinition().getProperty(entry.getKey());
                if (prop != null) {
                    target = applyProperty(target, prop, entry.getValue());
                }
            }
        }

        boolean changed = level.setBlock(pos, target, Block.UPDATE_ALL);
        if (data != null && data.blockEntityData().isPresent() && !target.isAir()) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) {
                try {
                    CompoundTag tag = TagParser.parseTag(data.blockEntityData().get());
                    be.load(tag);
                    be.setChanged();
                } catch (Exception ignored) {
                    // Invalid SNBT does not corrupt block placement
                }
            }
        }
        if (changed) revision.incrementAndGet();
        return true;
    }

    @Override
    public Collection<AttachmentData> attachmentsAt(Cell cell) {
        Map<UUID, AttachmentData> at = attachments.get(cell);
        return at == null ? List.of() : Collections.unmodifiableCollection(at.values());
    }

    @Override
    public Optional<AttachmentData> attachment(UUID attachmentId) {
        for (Map<UUID, AttachmentData> map : attachments.values()) {
            AttachmentData found = map.get(attachmentId);
            if (found != null) return Optional.of(found);
        }
        return Optional.empty();
    }

    @Override
    public void putAttachment(Cell cell, AttachmentData attachment) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(attachment, "attachment");
        attachments.computeIfAbsent(cell, k -> new ConcurrentHashMap<>()).put(attachment.attachmentId(), attachment);
        revision.incrementAndGet();
    }

    @Override
    public boolean removeAttachment(UUID attachmentId) {
        for (Map<UUID, AttachmentData> map : attachments.values()) {
            if (map.remove(attachmentId) != null) {
                revision.incrementAndGet();
                return true;
            }
        }
        return false;
    }

    public static void clearCachedAttachments() {
        LEVEL_ATTACHMENTS.clear();
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String raw) {
        return prop.getValue(raw).map(v -> state.setValue(prop, v)).orElse(state);
    }
}
