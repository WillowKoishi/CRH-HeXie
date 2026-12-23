package willow.train.hexie.compat.create.blocks;

import willow.train.hexie.compat.create.signal.CreateSignalCode;

/** Client-visible CTCS aspect synced onto Create's {@code SignalBlockEntity}. */
public interface CreateSignalAspect {
    CreateSignalCode hexie$ctcsCode();
}
