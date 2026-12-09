package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.api.contraption.transformable.TransformableBlockEntity;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.trains.signal.SignalBlock;
import com.simibubi.create.content.trains.signal.SignalBlockEntity;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBoard;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Block entity for HeXie's Create color-light semaphore with selectable lamp color modes. */
public class ThroughSignalBlockEntity extends SignalBlockEntity implements TransformableBlockEntity {
    protected static final int LIGHT_MODE_DRAG_STEP = 16;

    private SignalState state;
    private OverlayState overlay;
    private int switchToRedAfterTrainEntered;
    private boolean lastReportedPower;
    private ScrollValueBehaviour lightMode;

    public ThroughSignalBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        this.state = SignalState.INVALID;
        this.overlay = OverlayState.SKIP;
        this.lastReportedPower = false;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putString("State", state.name());
        tag.putString("Overlay", overlay.name());
        tag.putBoolean("Power", lastReportedPower);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        state = readEnum(tag.getString("State"), SignalState.values());
        overlay = readEnum(tag.getString("Overlay"), OverlayState.values());
        lastReportedPower = tag.getBoolean("Power");
        invalidateRenderBoundingBox();
    }

    private static <E extends Enum<E>> E readEnum(String name, E[] values) {
        for (E value : values) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        return values[0];
    }

    @Override
    @Nullable
    public SignalBoundary getSignal() {
        return edgePoint.getEdgePoint();
    }

    @Override
    public boolean isPowered() {
        return state == SignalState.RED;
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);
        lightMode = new ScrollValueBehaviour(
                Component.translatable("gui.hexie.semaphore.light_mode"),
                this,
                new LightModeValueBox()) {
            {
                between(0, 2);
                value = 0;
            }

            @Override
            public boolean mayInteract(Player player) {
                return player.mayBuild() && !player.isSpectator();
            }

            @Override
            public ValueSettingsBoard createBoard(Player player, BlockHitResult hitResult) {
                return createLightModeBoard();
            }

            @Override
            public ValueSettingsBehaviour.ValueSettings getValueSettings() {
                return new ValueSettingsBehaviour.ValueSettings(0, swapFirstTwoModes(getValue()) * LIGHT_MODE_DRAG_STEP);
            }

            @Override
            public void setValueSettings(Player player, ValueSettingsBehaviour.ValueSettings settings, boolean ctrlDown) {
                if (applyAdditionalLightSetting(player, settings)) {
                    return;
                }
                int mode = swapFirstTwoModes(modeFromDragValue(settings.value()));
                if (mode == getValue()) {
                    return;
                }
                setValue(mode);
                playFeedbackSound(this);
            }
        };
        behaviours.add(lightMode);
    }

    protected ValueSettingsBoard createLightModeBoard() {
        return new ValueSettingsBoard(
                Component.translatable("gui.hexie.semaphore.light_mode"),
                LIGHT_MODE_DRAG_STEP * 2,
                LIGHT_MODE_DRAG_STEP,
                List.of(Component.translatable("gui.hexie.semaphore.light_mode.options")),
                new ValueSettingsFormatter(settings -> Component.translatable(
                        "gui.hexie.semaphore.light_mode.option." + (modeFromDragValue(settings.value()) + 1))));
    }

    protected boolean applyAdditionalLightSetting(Player player, ValueSettingsBehaviour.ValueSettings settings) {
        return false;
    }

    public int getLightMode() {
        return lightMode == null ? 0 : lightMode.getValue();
    }

    protected static int modeFromDragValue(int dragValue) {
        return Mth.clamp(Math.round(dragValue / (float) LIGHT_MODE_DRAG_STEP), 0, 2);
    }

    private static int swapFirstTwoModes(int mode) {
        return mode == 0 ? 1 : mode == 1 ? 0 : 2;
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null || level.isClientSide) {
            return;
        }
        SignalBoundary boundary = getSignal();
        if (boundary == null) {
            enterState(SignalState.INVALID);
            setOverlay(OverlayState.RENDER);
            return;
        }

        BlockState blockState = getBlockState();
        blockState.getOptionalValue(SignalBlock.POWERED).ifPresent(powered -> {
            if (lastReportedPower == powered) {
                return;
            }
            lastReportedPower = powered;
            boundary.updateBlockEntityPower(this);
            notifyUpdate();
        });

        blockState.getOptionalValue(SignalBlock.TYPE).ifPresent(stateType -> {
            SignalBlock.SignalType targetType = boundary.getTypeFor(worldPosition);
            if (stateType != targetType) {
                level.setBlock(worldPosition, blockState.setValue(SignalBlock.TYPE, targetType), 3);
                refreshBlockState();
            }
        });

        enterState(boundary.getStateFor(worldPosition));
        setOverlay(boundary.getOverlayFor(worldPosition));
    }

    @Override
    public boolean getReportedPower() {
        return lastReportedPower;
    }

    @Override
    public SignalState getState() {
        return CreateSignalAspects.visibleState(this, state);
    }

    @Override
    public OverlayState getOverlay() {
        return overlay;
    }

    @Override
    public void setOverlay(OverlayState state) {
        if (this.overlay == state) {
            return;
        }
        this.overlay = state;
        notifyUpdate();
    }

    @Override
    public void enterState(SignalState state) {
        if (switchToRedAfterTrainEntered > 0) {
            switchToRedAfterTrainEntered--;
        }
        if (this.state == state) {
            return;
        }
        if (state == SignalState.RED && switchToRedAfterTrainEntered > 0) {
            return;
        }
        this.state = state;
        switchToRedAfterTrainEntered = state == SignalState.GREEN || state == SignalState.YELLOW ? 15 : 0;
        notifyUpdate();
    }

    @Override
    protected AABB createRenderBoundingBox() {
        return AABB.encapsulatingFullBlocks(worldPosition, edgePoint.getGlobalPosition()).inflate(2);
    }

    @Override
    public void transform(BlockEntity blockEntity, StructureTransform transform) {
        edgePoint.transform(blockEntity, transform);
    }

    private static final class LightModeValueBox extends ValueBoxTransform.Sided {
        @Override
        protected Vec3 getSouthLocation() {
            return new Vec3(0.5, 0.5, 15 / 16.0);
        }

        @Override
        protected boolean isSideActive(BlockState state, Direction direction) {
            return direction.getAxis().isHorizontal();
        }

        @Override
        public boolean testHit(LevelAccessor level, BlockPos pos, BlockState state, Vec3 localHit) {
            if (!isSideActive(state, getSide())) {
                return false;
            }
            return localHit.x >= 0 && localHit.x <= 1
                    && localHit.y >= 0 && localHit.y <= 1
                    && localHit.z >= 0 && localHit.z <= 1;
        }
    }
}
