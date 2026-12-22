package ru.tinkoff.kora.http.client.symbol.processor.fixture;

import jakarta.annotation.Nonnull;
import ru.tinkoff.kora.http.client.common.response.HttpClientResponse;
import ru.tinkoff.kora.http.client.common.response.HttpClientResponseMapper;

public class JavaNonnullBaseResponseMapper implements HttpClientResponseMapper<String> {
    @Nonnull
    @Override
    public String apply(HttpClientResponse response) {
        return "java-base-mapper";
    }
}
