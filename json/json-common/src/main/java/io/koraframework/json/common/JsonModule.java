package io.koraframework.json.common;

import io.koraframework.common.annotation.DefaultComponent;
import io.koraframework.json.common.internal.JsonReadErrors;
import io.koraframework.json.common.reader.ListJsonReader;
import io.koraframework.json.common.reader.MapJsonReader;
import io.koraframework.json.common.reader.SetJsonReader;
import io.koraframework.json.common.reader.SortedSetJsonReader;
import io.koraframework.json.common.util.JsonObjectCodec;
import io.koraframework.json.common.writer.ListJsonWriter;
import io.koraframework.json.common.writer.MapJsonWriter;
import io.koraframework.json.common.writer.RawJsonWriter;
import io.koraframework.json.common.writer.SetJsonWriter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonFactoryBuilder;
import tools.jackson.core.util.JsonRecyclerPools;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public interface JsonModule {

    JsonFactory JSON_FACTORY = new JsonFactoryBuilder()
        .recyclerPool(JsonRecyclerPools.threadLocalPool())
        .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
        .build();

    @DefaultComponent
    default JsonWriter<Object> objectJsonWriter() {
        return JsonObjectCodec::write;
    }

    @DefaultComponent
    default JsonReader<Object> objectJsonReader() {
        return JsonObjectCodec::parse;
    }

    @DefaultComponent
    default <T> JsonWriter<List<T>> listJsonWriter(JsonWriter<T> writer) {
        return new ListJsonWriter<>(writer);
    }

    @DefaultComponent
    default <T> JsonReader<List<T>> listJsonReader(JsonReader<T> reader) {
        return new ListJsonReader<>(reader);
    }

    @DefaultComponent
    default <T> JsonWriter<Map<String, T>> mapJsonWriter(JsonWriter<T> writer) {
        return new MapJsonWriter<>(writer);
    }

    @DefaultComponent
    default <T> JsonReader<Map<String, T>> mapJsonReader(JsonReader<T> reader) {
        return new MapJsonReader<>(reader);
    }

    @DefaultComponent
    default <T> JsonWriter<Set<T>> setJsonWriter(JsonWriter<T> writer) {
        return new SetJsonWriter<>(writer);
    }

    @DefaultComponent
    default <T> JsonReader<Set<T>> setJsonReader(JsonReader<T> reader) {
        return new SetJsonReader<>(reader);
    }

    @DefaultComponent
    default <T extends Comparable<T>> JsonReader<SortedSet<T>> sortedSetJsonReader(JsonReader<T> reader) {
        return new SortedSetJsonReader<>(reader);
    }

    @DefaultComponent
    default JsonWriter<Short> shortJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Short> shortJsonReader() {
        return parser -> hasInteger(parser) ? parser.getShortValue() : null;
    }

    @DefaultComponent
    default JsonWriter<Integer> integerJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Integer> integerJsonReader() {
        return parser -> hasInteger(parser) ? parser.getIntValue() : null;
    }

    @DefaultComponent
    default JsonWriter<Long> longJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Long> longJsonReader() {
        return parser -> hasInteger(parser) ? parser.getLongValue() : null;
    }

    @DefaultComponent
    default JsonWriter<Double> doubleJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Double> doubleJsonReader() {
        return parser -> hasNumber(parser) ? parser.getDoubleValue() : null;
    }

    @DefaultComponent
    default JsonWriter<Float> floatJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Float> floatJsonReader() {
        return parser -> hasNumber(parser) ? parser.getFloatValue() : null;
    }

    @DefaultComponent
    default JsonWriter<String> stringJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<String> stringJsonReader() {
        return parser -> hasString(parser) ? parser.getString() : null;
    }

    @DefaultComponent
    default JsonWriter<Boolean> booleanJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeBoolean(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<Boolean> booleanJsonReader() {
        return parser -> switch (parser.currentToken()) {
            case VALUE_NULL -> null;
            case VALUE_TRUE -> true;
            case VALUE_FALSE -> false;
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a boolean");
        };
    }

    @DefaultComponent
    default JsonWriter<BigDecimal> bigDecimalJsonWriter() {
        return (gen, bigDecimal) -> {
            if (bigDecimal == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(bigDecimal);
            }
        };
    }

    @DefaultComponent
    default JsonReader<BigDecimal> bigDecimalJsonReader() {
        return parser -> hasNumber(parser) ? parser.getDecimalValue() : null;
    }


    @DefaultComponent
    default JsonWriter<BigInteger> bigIntegerJsonWriter() {
        return (gen, bigDecimal) -> {
            if (bigDecimal == null) {
                gen.writeNull();
            } else {
                gen.writeNumber(bigDecimal);
            }
        };
    }

    @DefaultComponent
    default JsonReader<BigInteger> bigIntegerJsonReader() {
        return parser -> hasInteger(parser) ? parser.getBigIntegerValue() : null;
    }

    @DefaultComponent
    default JsonWriter<byte[]> byteArrayJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeBinary(object);
            }
        };
    }

    @DefaultComponent
    default JsonReader<byte[]> byteArrayJsonReader() {
        return parser -> switch (parser.currentToken()) {
            case VALUE_NULL -> null;
            case VALUE_STRING -> parser.getBinaryValue();
            default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a base64 string");
        };
    }

    @DefaultComponent
    default JsonWriter<RawJson> rawJsonWriter() {
        return new RawJsonWriter();
    }

    @DefaultComponent
    default JsonReader<UUID> uuidJsonReader() {
        return new UuidJsonCodec();
    }

    @DefaultComponent
    default JsonWriter<UUID> uuidJsonWriter() {
        return new UuidJsonCodec();
    }

    /**
     * {@link DateTimeFormatter#ISO_DATE} is used intentionally for OffsetID formatting
     *
     * @return writer
     */
    @DefaultComponent
    default JsonWriter<LocalDate> localDateJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(DateTimeFormatter.ISO_DATE));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_DATE} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<LocalDate> localDateJsonReader() {
        return parser -> hasString(parser) ? LocalDate.parse(parser.getValueAsString(), DateTimeFormatter.ISO_DATE) : null;
    }

    @DefaultComponent
    default JsonWriter<LocalTime> localTimeJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_LOCAL_TIME));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_LOCAL_TIME} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<LocalTime> localTimeJsonReader() {
        return parser -> hasString(parser) ? LocalTime.parse(parser.getValueAsString(), DateTimeFormatter.ISO_LOCAL_TIME) : null;
    }

    @DefaultComponent
    default JsonWriter<LocalDateTime> localDateTimeJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_LOCAL_DATE_TIME));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_LOCAL_DATE_TIME} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<LocalDateTime> localDateTimeJsonReader() {
        return parser -> hasString(parser) ? LocalDateTime.parse(parser.getValueAsString(), DateTimeFormatter.ISO_LOCAL_DATE_TIME) : null;
    }

    @DefaultComponent
    default JsonWriter<OffsetTime> offsetTimeJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_OFFSET_TIME));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_OFFSET_TIME} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<OffsetTime> offsetTimeJsonReader() {
        return parser -> hasString(parser) ? OffsetTime.parse(parser.getValueAsString(), DateTimeFormatter.ISO_OFFSET_TIME) : null;
    }

    @DefaultComponent
    default JsonWriter<OffsetDateTime> offsetDateTimeJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_OFFSET_DATE_TIME));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_OFFSET_DATE_TIME} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<OffsetDateTime> offsetDateTimeJsonReader() {
        return parser -> hasString(parser) ? OffsetDateTime.parse(parser.getValueAsString(), DateTimeFormatter.ISO_OFFSET_DATE_TIME) : null;
    }

    @DefaultComponent
    default JsonWriter<ZonedDateTime> zonedDateTimeJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_ZONED_DATE_TIME));
            }
        };
    }

    /**
     * {@link DateTimeFormatter#ISO_ZONED_DATE_TIME} is used intentionally for flexible nanos precision parsing
     *
     * @return reader
     */
    @DefaultComponent
    default JsonReader<ZonedDateTime> zonedDateTimeJsonReader() {
        return parser -> hasString(parser) ? ZonedDateTime.parse(parser.getValueAsString(), DateTimeFormatter.ISO_ZONED_DATE_TIME) : null;
    }

    @DefaultComponent
    default JsonWriter<Instant> instantJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(DateTimeFormatter.ISO_INSTANT.format(object));
            }
        };
    }

    @DefaultComponent
    default JsonReader<Instant> instantJsonReader() {
        return parser -> hasString(parser) ? DateTimeFormatter.ISO_INSTANT.parse(parser.getValueAsString()).query(Instant::from) : null;
    }

    @DefaultComponent
    default JsonWriter<Year> yearJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_YEAR));
            }
        };
    }

    @DefaultComponent
    default JsonReader<Year> yearJsonReader() {
        return parser -> hasString(parser) ? Year.parse(parser.getValueAsString(), KoraDateTimeFormatters.ISO_YEAR) : null;
    }

    @DefaultComponent
    default JsonWriter<YearMonth> yearMonthJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_YEAR_MONTH));
            }
        };
    }

    @DefaultComponent
    default JsonReader<YearMonth> yearMonthJsonReader() {
        return parser -> hasString(parser) ? YearMonth.parse(parser.getValueAsString(), KoraDateTimeFormatters.ISO_YEAR_MONTH) : null;
    }

    @DefaultComponent
    default JsonWriter<MonthDay> monthDayJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.format(KoraDateTimeFormatters.ISO_MONTH_DAY));
            }
        };
    }

    @DefaultComponent
    default JsonReader<MonthDay> monthDayJsonReader() {
        return parser -> hasString(parser) ? MonthDay.parse(parser.getValueAsString(), KoraDateTimeFormatters.ISO_MONTH_DAY) : null;

    }

    @DefaultComponent
    default JsonWriter<Month> monthJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.name());
            }
        };
    }

    @DefaultComponent
    default JsonReader<Month> monthJsonReader() {
        return parser -> switch (parser.currentToken()) {
            case VALUE_NULL -> null;
            case VALUE_STRING -> {
                final String valueAsString = parser.getValueAsString();
                for (Month month : KoraDateTimeFormatters.MONTHS) {
                    if (month.name().equalsIgnoreCase(valueAsString)) {
                        yield month;
                    }
                }

                yield Month.of(Integer.parseInt(valueAsString));
            }
            case VALUE_NUMBER_INT -> Month.of(parser.getValueAsInt());
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a string or integer number");
        };
    }

    @DefaultComponent
    default JsonWriter<DayOfWeek> dayOfWeekJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.name());
            }
        };
    }

    @DefaultComponent
    default JsonReader<DayOfWeek> dayOfWeekJsonReader() {
        return parser -> switch (parser.currentToken()) {
            case VALUE_NULL -> null;
            case VALUE_STRING -> {
                final String valueAsString = parser.getValueAsString();
                for (DayOfWeek dayOfWeek : KoraDateTimeFormatters.DAY_OF_WEEKS) {
                    if (dayOfWeek.name().equalsIgnoreCase(valueAsString)) {
                        yield dayOfWeek;
                    }
                }

                yield DayOfWeek.of(Integer.parseInt(valueAsString));
            }
            case VALUE_NUMBER_INT -> DayOfWeek.of(parser.getValueAsInt());
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a string or integer number");
        };
    }

    @DefaultComponent
    default JsonWriter<ZoneId> zoneIdJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.getId());
            }
        };
    }

    @DefaultComponent
    default JsonReader<ZoneId> zoneIdJsonReader() {
        return parser -> hasString(parser) ? ZoneId.of(parser.getValueAsString()) : null;
    }

    @DefaultComponent
    default JsonWriter<Duration> durationJsonWriter() {
        return (gen, object) -> {
            if (object == null) {
                gen.writeNull();
            } else {
                gen.writeString(object.toString());
            }
        };
    }

    @DefaultComponent
    default JsonReader<Duration> durationJsonReader() {
        return parser -> hasString(parser) ? Duration.parse(parser.getValueAsString()) : null;
    }

    private static boolean hasInteger(JsonParser parser) {
        return switch (parser.currentToken()) {
            case VALUE_NULL -> false;
            case VALUE_NUMBER_INT -> true;
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "an integer number");
        };
    }

    private static boolean hasNumber(JsonParser parser) {
        return switch (parser.currentToken()) {
            case VALUE_NULL -> false;
            case VALUE_NUMBER_FLOAT, VALUE_NUMBER_INT -> true;
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a number");
        };
    }

    private static boolean hasString(JsonParser parser) {
        return switch (parser.currentToken()) {
            case VALUE_NULL -> false;
            case VALUE_STRING -> true;
            case null, default -> throw JsonReadErrors.unexpectedValue(parser, "json", "a string");
        };
    }
}
