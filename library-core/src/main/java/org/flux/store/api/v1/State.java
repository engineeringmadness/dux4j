package org.flux.store.api.v1;

import org.apache.commons.lang3.builder.DiffResult;
import org.apache.commons.lang3.builder.Diffable;
import org.apache.commons.lang3.builder.ReflectionDiffBuilder;
import org.apache.commons.lang3.builder.ToStringStyle;

import java.io.Serializable;
import java.util.Objects;

public interface State extends Diffable<State>, Cloneable, Serializable {

    @Override
    default DiffResult diff(State p) {
        return new ReflectionDiffBuilder<>(this, p, ToStringStyle.SIMPLE_STYLE)
                .build();
    }

    /**
     * Returns whether this state differs from {@code other}.
     *
     * <p>Uses {@link Object#equals(Object)} when the state class overrides it, falling back to
     * the reflection-based {@link #diff(State)} otherwise so states that rely on identity equality
     * keep their existing change-detection behaviour.</p>
     */
    default boolean hasChanged(State other) {
        if (this == other) {
            return false;
        }
        if (other == null) {
            return true;
        }
        if (!EqualsSupport.overridesEquals(getClass()) || !EqualsSupport.overridesEquals(other.getClass())) {
            return diff(other).getNumberOfDiffs() > 0;
        }
        return !Objects.equals(this, other);
    }

    State clone();
}
