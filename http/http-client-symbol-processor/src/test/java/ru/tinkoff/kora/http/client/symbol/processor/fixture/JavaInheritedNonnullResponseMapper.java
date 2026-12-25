package ru.tinkoff.kora.http.client.symbol.processor.fixture;

import ru.tinkoff.kora.http.client.common.response.HttpClientResponse;

public final class JavaInheritedNonnullResponseMapper extends JavaNonnullBaseResponseMapper {
    @Override
    public String apply(HttpClientResponse response) {
        return "java-inherited-mapper";
    }
}
