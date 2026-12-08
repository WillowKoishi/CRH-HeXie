package willow.train.hexie.traincontrol.cab;

/** Receives the complete demand for a cab. Supply the authoritative vehicle speed (m/s) at the time of operation. */
@FunctionalInterface
public interface CabTrainInput {
    void submit(CabTrainRequest request, double speed);
}
