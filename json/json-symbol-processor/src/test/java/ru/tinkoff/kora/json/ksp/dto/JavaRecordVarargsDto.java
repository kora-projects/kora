package ru.tinkoff.kora.json.ksp.dto;

import ru.tinkoff.kora.json.common.annotation.JsonWriter;

@JsonWriter
public record JavaRecordVarargsDto(String name, String... tags) {
}
