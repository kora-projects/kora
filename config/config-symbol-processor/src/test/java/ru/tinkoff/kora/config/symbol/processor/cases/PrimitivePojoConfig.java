package ru.tinkoff.kora.config.symbol.processor.cases;

import jakarta.annotation.Nullable;

import java.util.Objects;

public class PrimitivePojoConfig {
    @Nullable
    private int value = 5;

    @Nullable
    public int getValue() {
        return value;
    }

    public void setValue(int value) {
        this.value = value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PrimitivePojoConfig that = (PrimitivePojoConfig) o;
        return value == that.value;
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }
}
