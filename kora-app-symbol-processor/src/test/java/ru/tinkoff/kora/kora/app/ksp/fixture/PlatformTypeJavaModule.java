package ru.tinkoff.kora.kora.app.ksp.fixture;

import org.jetbrains.annotations.NotNull;

import java.util.List;

public interface PlatformTypeJavaModule {

    default List<@NotNull String> names() {
        return List.of("first");
    }

    default String joined(List<@NotNull String> names) {
        return String.join(",", names);
    }
}
