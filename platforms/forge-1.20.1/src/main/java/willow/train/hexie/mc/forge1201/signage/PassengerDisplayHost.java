package willow.train.hexie.mc.forge1201.signage;

import willow.train.hexie.signage.SignDataModels;

/** Block-entity host for electronic passenger destination signage and carriage-number display. */
public interface PassengerDisplayHost {
    void passengerDisplaySource(PassengerDisplaySource source);

    SignDataModels.PassengerDisplayInfo passengerDisplay();

    String carriageNumber();

    void setCarriageNumber(String number);
}
