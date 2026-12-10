package willow.train.hexie.compat.aeronautics.bogey;

import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity;
import com.simibubi.create.content.trains.bogey.BogeySizes;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import com.simibubi.create.content.trains.track.TrackMaterial;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;

/**
 * Lightweight internal {@link AbstractBogeyBlock} registered under {@code hexie_aeronautics:}
 * solely to back Create {@link BogeyStyle} / SimuRail {@code BogeyType} geometry metadata without
 * conflicting with {@code hexie:}'s standalone bogey blocks.
 */
public final class SimurailBogeyDescriptorBlock extends AbstractBogeyBlock<AbstractBogeyBlockEntity> {
    private final Supplier<BogeyStyle> defaultStyle;
    private final double wheelPointSpacing;
    private final double wheelRadius;

    public SimurailBogeyDescriptorBlock(Properties properties, BogeySizes.BogeySize size,
                                        Supplier<BogeyStyle> defaultStyle,
                                        double wheelPointSpacing, double wheelRadius) {
        super(properties, size);
        this.defaultStyle = defaultStyle;
        this.wheelPointSpacing = wheelPointSpacing;
        this.wheelRadius = wheelRadius;
    }

    @Override
    public TrackMaterial.TrackType getTrackType(BogeyStyle style) {
        return CreateTrackRegistries.STANDARD_TRACK_TYPE;
    }

    @Override
    public Set<TrackMaterial.TrackType> getValidPathfindingTypes(BogeyStyle style) {
        return Set.of(CreateTrackRegistries.STANDARD_TRACK_TYPE, TrackMaterial.TrackType.STANDARD);
    }

    @Override
    public double getWheelPointSpacing() {
        return wheelPointSpacing;
    }

    @Override
    public double getWheelRadius() {
        return wheelRadius;
    }

    @Override
    protected Vec3 getConnectorAnchorOffset() {
        return new Vec3(0.0, 7.0 / 32.0, 1.0);
    }

    @Override
    public BogeyStyle getDefaultStyle() {
        return defaultStyle.get();
    }

    @Override
    public Class<AbstractBogeyBlockEntity> getBlockEntityClass() {
        return AbstractBogeyBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends AbstractBogeyBlockEntity> getBlockEntityType() {
        return null;
    }
}
