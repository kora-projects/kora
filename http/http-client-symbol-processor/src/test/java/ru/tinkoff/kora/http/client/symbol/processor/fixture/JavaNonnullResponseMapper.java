package ru.tinkoff.kora.http.client.symbol.processor.fixture;

import jakarta.annotation.Nonnull;
import ru.tinkoff.kora.http.client.common.response.HttpClientResponse;
import ru.tinkoff.kora.http.client.common.response.HttpClientResponseMapper;

public final class JavaNonnullResponseMapper implements HttpClientResponseMapper<String> {
    @Nonnull
    @Override
    public String apply(HttpClientResponse response) {
        return "java-mapper";
    }
}
