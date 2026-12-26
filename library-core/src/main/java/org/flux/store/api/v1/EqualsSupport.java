package org.flux.store.api.v1;

final class EqualsSupport {

    private EqualsSupport() {
    }

    private static final ClassValue<Boolean> OVERRIDES_EQUALS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("equals", Object.class).getDeclaringClass() != Object.class;
            } catch (NoSuchMethodException e) {
                return false;
            }
        }
    };

    static boolean overridesEquals(Class<?> type) {
        return OVERRIDES_EQUALS.get(type);
    }
}
