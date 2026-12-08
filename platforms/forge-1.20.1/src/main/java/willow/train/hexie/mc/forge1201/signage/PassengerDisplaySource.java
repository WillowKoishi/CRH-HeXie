package willow.train.hexie.mc.forge1201.signage;

import willow.train.hexie.signage.SignDataModels;

/** Read-only source of live timetable/train text for electronic passenger displays. */
@FunctionalInterface
public interface PassengerDisplaySource {
    SignDataModels.PassengerDisplayInfo read();
}
