package willow.train.hexie.compat.create.blocks;

import willow.train.hexie.traincontrol.cab.CtcsProfile.Code;

/** Client-visible CTCS aspect synced onto Create's {@code SignalBlockEntity}. */
public interface CreateSignalAspect {
    Code hexie$ctcsCode();
}
