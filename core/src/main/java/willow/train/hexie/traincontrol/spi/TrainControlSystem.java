package willow.train.hexie.traincontrol.spi;

import willow.train.hexie.base.text.TextSpec;

/**
 * API-5 Pluggable Train Control System SPI (on-board signaling / ATP / ATO / DMI logic).
 * Built-in default is CTCS2-200H ({@code hexie:ctcs2_200h}); external addons can plug in
 * LKJ-2000, CTCS-3, CBTC, ETCS, or custom railway control systems.
 */
public interface TrainControlSystem {
    String id();

    TextSpec displayName();

    CabTerminalModule terminalModule();

    TrainControlOutput tick(TrainControlInput input);
}
