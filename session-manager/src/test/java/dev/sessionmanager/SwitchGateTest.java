package dev.sessionmanager;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SwitchGateTest {
    @Test void laterRequestsAndEditsInvalidateEarlierResults() {
        var gate = new SwitchGate();
        int startup = gate.snapshot();
        int first = gate.begin();
        assertFalse(gate.isCurrent(startup));
        assertTrue(gate.isCurrent(first));
        int second = gate.begin();
        assertFalse(gate.isCurrent(first));
        assertTrue(gate.isCurrent(second));
        gate.invalidate();
        assertFalse(gate.isCurrent(second));
    }
}
