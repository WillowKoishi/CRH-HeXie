package willow.train.hexie.traincontrol.spi;

import java.util.List;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.ControlSurface;

/**
 * API-5 Pluggable cab terminal/DMI panel contract (e.g. CTCS2-200H 800x600 DMI,
 * LKJ-2000, CTCS-3, CBTC, ETCS). Mounted onto cab consoles via {@link ControlSurface.Mount}.
 */
public interface CabTerminalModule extends ControlSurface.Module, CabTrainControl {
    String terminalId();

    int screenWidthPx();

    int screenHeightPx();

    default List<String> softKeyLabels() { return List.of(); }
}
