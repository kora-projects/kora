package ru.tinkoff.kora.json.ksp.dto;

import ru.tinkoff.kora.json.common.annotation.JsonInclude;
import ru.tinkoff.kora.json.common.annotation.JsonSkip;
import ru.tinkoff.kora.json.common.annotation.JsonWriter;

@JsonWriter
public record JavaRecordIncludeDto(@JsonInclude(JsonInclude.IncludeType.ALWAYS) String name, @JsonSkip String secret) {
    public JavaRecordIncludeDto(String secret) {
        this(null, secret);
    }
}
