package org.flux.store.tests.v1;

import org.flux.store.api.v1.State;
import org.flux.store.tests.domain.CounterState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class StateChangeDetectionTest {

    static class PlainState implements State {
        private String value;

        PlainState(String value) {
            this.value = value;
        }

        String getValue() {
            return value;
        }

        void setValue(String value) {
            this.value = value;
        }

        @Override
        public PlainState clone() {
            try {
                return (PlainState) super.clone();
            } catch (CloneNotSupportedException e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Test
    public void usesEqualsWhenStateOverridesIt() {
        CounterState one = new CounterState(1);
        CounterState same = new CounterState(1);
        CounterState different = new CounterState(2);

        assertFalse(one.hasChanged(same));
        assertTrue(one.hasChanged(different));
        assertFalse(one.hasChanged(one));
        assertTrue(one.hasChanged(null));
    }

    @Test
    public void fallsBackToReflectionDiffWhenEqualsIsNotOverridden() {
        PlainState one = new PlainState("a");
        PlainState same = new PlainState("a");
        PlainState different = new PlainState("b");

        assertFalse(one.hasChanged(same));
        assertTrue(one.hasChanged(different));
        assertFalse(one.hasChanged(one));
        assertTrue(one.hasChanged(null));
    }
}
