package io.koraframework.config.common;

import org.jspecify.annotations.Nullable;

record SimpleConfigValuePath(@Nullable PathElement last, @Nullable ConfigValuePath prev) implements ConfigValuePath {
    SimpleConfigValuePath {
        if (last == null && prev != null) {
            throw new IllegalArgumentException("Invalid config path: root path cannot have a previous path segment");
        }
        if (last != null && prev == null) {
            throw new IllegalArgumentException("Invalid config path: non-root path segment '%s' must have a previous path".formatted(last));
        }
    }

    @Override
    public String toString() {
        if (last == null || prev == null) {
            return "ROOT";
        }
        return prev + "." + last;
    }
}
