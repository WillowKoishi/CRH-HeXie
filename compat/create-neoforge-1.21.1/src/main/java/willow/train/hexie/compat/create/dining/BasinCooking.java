package willow.train.hexie.compat.create.dining;

import com.simibubi.create.AllBlockEntityTypes;
import com.simibubi.create.api.event.BlockEntityBehaviourEvent;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel;
import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.dining.SteamerBlock.Contents;
import willow.train.hexie.mc.neoforge1211.station.DiningItems;

/** Passive cooking on Create basins, independent of the mechanical mixer's recipe search. */
public final class BasinCooking extends BlockEntityBehaviour {
    private static final BehaviourType<BasinCooking> TYPE = new BehaviourType<>("hexie_basin_cooking");
    private static final int WATER_MB = 250;
    private static final int BOIL_TICKS = 200;
    private static final int STEAM_TICKS = 300;
    private static final long SEVEN_DAYS = 7L * 24000;
    private static final String CURE_KEY = "HexieCuringSince";

    private final BasinBlockEntity basin;
    private long curingSince = -1;
    private long boilingSince;
    private long steamingSince;
    private EggRecipe boiling = EggRecipe.NONE;
    private Contents steaming = Contents.EMPTY;

    public static void register() {
        HexieCreateCompatBootstrap.registrate().block("steamer", SteamerBlock::new)
                .properties(p -> p.mapColor(MapColor.WOOD).strength(1.0f).sound(SoundType.BAMBOO_WOOD).noOcclusion())
                .simpleItem().register();
        NeoForge.EVENT_BUS.addListener(BasinCooking::attach);
    }

    private static void attach(BlockEntityBehaviourEvent event) {
        event.forType(AllBlockEntityTypes.BASIN.get(), basin -> event.attach(new BasinCooking(basin)));
    }

    private BasinCooking(BasinBlockEntity basin) {
        super(basin);
        this.basin = basin;
    }

    @Override
    public BehaviourType<?> getType() {
        return TYPE;
    }

    @Override
    public void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        curingSince = tag.contains(CURE_KEY) ? tag.getLong(CURE_KEY) : -1;
    }

    @Override
    public void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        if (curingSince >= 0) {
            tag.putLong(CURE_KEY, curingSince);
        }
    }

    @Override
    public void lazyTick() {
        if (!(getWorld() instanceof ServerLevel level)) {
            return;
        }
        EggRecipe eggs = matchEggs();
        tickCuring(eggs, level.getDayTime());
        BlockState above = level.getBlockState(getPos().above());
        Contents tray = above.getOptionalValue(SteamerBlock.CONTENTS).orElse(Contents.EMPTY);
        boolean steam = tray == Contents.DOUGH || tray == Contents.RAW_BAOZI;
        boolean boil = eggs == EggRecipe.PLAIN || eggs == EggRecipe.SPICED;
        if ((!steam && !boil) || !hotWater(level)) {
            steaming = Contents.EMPTY;
            boiling = EggRecipe.NONE;
            return;
        }

        long now = level.getGameTime();
        if (boil && boiling != eggs) {
            boilingSince = now;
        }
        boiling = boil ? eggs : EggRecipe.NONE;
        if (boil && now - boilingSince >= BOIL_TICKS && finishEgg(eggs)) {
            boiling = EggRecipe.NONE;
            if (!hotWater(level)) {
                steaming = Contents.EMPTY;
                return;
            }
        }
        if (steam && tray != steaming) {
            steamingSince = now;
        }
        steaming = steam ? tray : Contents.EMPTY;
        double y = getPos().getY() + (steam ? 1.4 : 1.0);
        level.sendParticles(ParticleTypes.CLOUD, getPos().getX() + 0.5, y, getPos().getZ() + 0.5,
                1, 0.15, 0.04, 0.15, 0.01);
        if (steam && now - steamingSince >= STEAM_TICKS) {
            Contents cooked = tray == Contents.DOUGH ? Contents.MANTOU : Contents.BAOZI;
            if (level.setBlockAndUpdate(getPos().above(), above.setValue(SteamerBlock.CONTENTS, cooked))) {
                drainWater(FluidAction.EXECUTE);
                steaming = Contents.EMPTY;
            }
        }
    }

    private void tickCuring(EggRecipe eggs, long dayTime) {
        if (eggs == EggRecipe.CURE) {
            if (curingSince < 0 || dayTime < curingSince) {
                curingSince = dayTime;
                basin.setChanged();
            } else if (dayTime - curingSince >= SEVEN_DAYS && finishEgg(eggs)) {
                curingSince = -1;
            }
        } else if (curingSince >= 0) {
            curingSince = -1;
            basin.setChanged();
        }
    }

    private boolean hotWater(ServerLevel level) {
        return BasinBlockEntity.getHeatLevelOf(level.getBlockState(getPos().below())) != HeatLevel.NONE
                && drainWater(FluidAction.SIMULATE) == WATER_MB;
    }

    private int drainWater(FluidAction action) {
        return basin.inputTank.getCapability().drain(new FluidStack(Fluids.WATER, WATER_MB), action).getAmount();
    }

    private enum EggRecipe { NONE, PLAIN, SPICED, CURE }

    // Match whole ingredient sets so a partly filled curing basin cannot accidentally boil an egg.
    private EggRecipe matchEggs() {
        int occupied = 0;
        boolean egg = false, salt = false, msg = false, kelp = false, charcoal = false, bottle = false;
        for (int i = 0; i < basin.inputInventory.getSlots(); i++) {
            ItemStack stack = basin.inputInventory.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            occupied++;
            if (stack.is(Items.EGG)) egg = true;
            else if (stack.is(DiningItems.SALT.get())) salt = true;
            else if (stack.is(DiningItems.MSG.get())) msg = true;
            else if (stack.is(Items.DRIED_KELP)) kelp = true;
            else if (stack.is(Items.CHARCOAL)) charcoal = true;
            else if (stack.is(Items.POTION)
                    && stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.WATER)) {
                bottle = true;
            } else return EggRecipe.NONE;
        }
        if (!egg) return EggRecipe.NONE;
        if (occupied == 1) return EggRecipe.PLAIN;
        if (occupied != 4 || !salt) return EggRecipe.NONE;
        if (charcoal && bottle) return EggRecipe.CURE;
        if (msg && kelp) return EggRecipe.SPICED;
        return EggRecipe.NONE;
    }

    private boolean finishEgg(EggRecipe recipe) {
        ItemStack result = switch (recipe) {
            case PLAIN -> DiningItems.BOILED_EGG.toStack();
            case SPICED -> DiningItems.SPICED_EGG.toStack();
            case CURE -> DiningItems.CENTURY_EGG.toStack();
            case NONE -> throw new IllegalArgumentException("No egg recipe");
        };
        if (!basin.canContinueProcessing() || !basin.acceptOutputs(List.of(result), List.of(), true)) {
            return false;
        }
        // Only exact, distinct ingredient sets reach this point, even in packager mode.
        for (int i = 0; i < basin.inputInventory.getSlots(); i++) {
            if (!basin.inputInventory.getStackInSlot(i).isEmpty()) {
                basin.inputInventory.extractItem(i, 1, false);
            }
        }
        if (recipe != EggRecipe.CURE) {
            drainWater(FluidAction.EXECUTE);
        }
        basin.acceptOutputs(List.of(result), List.of(), false);
        basin.notifyUpdate();
        return true;
    }
}
