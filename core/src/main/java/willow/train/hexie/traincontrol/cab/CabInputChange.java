package willow.train.hexie.traincontrol.cab;

import java.util.Set;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleTarget;

/** Stages a command and its held keys together. Only a validated change reaches the live desk. */
final class CabInputChange implements CabControlLayouts.InputSink {
    final ConsoleTarget target;
    final CabState before;
    private final CabControlHost host;
    private final BlockStateData block;
    private final boolean occupied;

    CabState state;
    Set<CabTrainControl.Demand> demands = Set.of();
    TextSpec notice;
    boolean physical;
    boolean shuntingBlocked;
    boolean keyboardUpdated;
    int mask;

    CabInputChange(ConsoleTarget target, CabState before, boolean occupied) {
        this.target = target;
        this.before = before;
        this.state = before;
        this.occupied = occupied;
        this.host = CabServerSessionManager.hostFor(target.kind());
        this.block = target.blockState();
    }

    boolean apply(ControlInput normalized) {
        if (!CabControlLayouts.operateInput(host, block, before, occupied, normalized, this)
                || (target.derailed() && !physical)) {
            return false;
        }
        if (!occupied || before.automatic() != state.automatic()) {
            mask = 0;
            keyboardUpdated = true;
            if (before.automatic() != state.automatic()) {
                state = state.withApproach(false);
            }
        } else if (before.simple() != state.simple()) {
            mask &= SimpleCabControls.APPROACH;
        }
        CabState afterHeld = CabDeskControls.applyHeldUpdate(host, block, state, normalized.held(), target.speedMps());
        if (afterHeld != null && !afterHeld.equals(state)) {
            state = afterHeld;
            physical = true;
        }
        return true;
    }

    /** Legacy direct handle packets preserve held keys unless the control changes mode. */
    boolean applyDirect(String id, int value) {
        BlockControl control = host.control(block, id);
        if (control == null || !control.accepts(value)
                || (control instanceof BlockControl.Handle handle && !handle.validNotches().contains(value))
                || operateControl(control, value) == null) {
            return false;
        }
        if (before.automatic() != state.automatic() || before.simple() != state.simple()) {
            state = state.withApproach(false);
            keyboardUpdated = true;
            mask = 0;
        }
        return true;
    }

    @Override
    public CabState operateControl(BlockControl control, int value) {
        if (target.derailed() && !host.operatesWhenDerailed(block, control.id())) return null;
        CabState next = CabDeskControls.operateControls(host, block, control.id(), value, state, target.speedMps());
        if (next == null) return null;

        demands = CabDeskControls.operatedDemands(host, block, control.id());
        physical = true;
        state = occupied ? next : next.withApproach(false);
        return state;
    }

    @Override
    public void updateKeyboard(boolean toggleSimple, int keyboardMask) {
        if (target.derailed()) return;
        if (!occupied) {
            if (target.key().inCarriage()) {
                state = state.withApproach(false);
            } else {
                CabState next = SimpleCabControls.applyBindings(host, block, state, false, 0, 0.0);
                if (next != null) state = next;
            }
            mask = 0;
            keyboardUpdated = true;
            return;
        }

        CabState next = SimpleCabControls.applyBindings(host, block, state, toggleSimple, keyboardMask,
                target.speedMps(), this::blocked);
        if (next == null) return;
        mask = keyboardMask;
        if (state.simple() != next.simple()) {
            notice = CabModeNotifications.modeChangeNotice(state.simple(), next.simple()).orElse(null);
            mask &= SimpleCabControls.APPROACH;
        }
        state = next;
        keyboardUpdated = true;
    }

    private void blocked(SimpleCabControls.ShuntingReadiness readiness) {
        shuntingBlocked = true;
        notice = CabModeNotifications.shuntingBlockedNotice(readiness);
    }
}
