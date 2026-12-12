package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.station.facilities.StationFacilities;

/** Station / level-crossing megaphone BlockEntity driven by {@link StationFacilities.MegaphoneController}. */
public class MegaphoneBlockEntity extends BlockEntity {
    private final StationFacilities.MegaphoneController controller = new StationFacilities.MegaphoneController();
    /** Transient runtime state (intentionally not persisted to NBT) for the WillowTracker DF11G easter egg. */
    private boolean easterEggPlaying;

    public MegaphoneBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeStationRegistries.MEGAPHONE_BE.get(), pos, state);
    }

    public boolean isEasterEggPlaying() {
        return easterEggPlaying;
    }

    public void setEasterEggPlaying(boolean playing) {
        this.easterEggPlaying = playing;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, MegaphoneBlockEntity entity) {
        if (!level.isClientSide()
                && !entity.easterEggPlaying
                && entity.controller.tickRedstone(state.getValue(MegaphoneBlock.POWERED))) {
            level.playSound(null, pos, HexieSounds.CROSSING_RINGING.get(), SoundSource.BLOCKS,
                    StationFacilities.MegaphoneController.RING_SOUND_VOLUME,
                    StationFacilities.MegaphoneController.RING_SOUND_PITCH);
        }
    }
}
