package io.koraframework.json.common.util;

import io.koraframework.json.common.RawJson;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.SerializableString;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.exc.StreamWriteException;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class JsonObjectCodec {

    private JsonObjectCodec() {}

    public static Object parse(JsonParser parser) {
        var token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token == null) {
            throw new StreamReadException(parser, "Failed to read json: expected a value, but got nothing (end of input)");
        }
        if (token.isScalarValue()) {
            if (token == JsonToken.VALUE_TRUE) {
                return true;
            }
            if (token == JsonToken.VALUE_FALSE) {
                return false;
            }
            if (token == JsonToken.VALUE_STRING) {
                return parser.getString();
            }
            if (token == JsonToken.VALUE_NUMBER_INT) {
                return parser.getBigIntegerValue();
            }
            if (token == JsonToken.VALUE_NUMBER_FLOAT) {
                return parser.getDoubleValue();
            }
            throw new StreamReadException(parser, "Expecting {VALUE_TRUE, VALUE_FALSE, VALUE_STRING, VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT} token, got " + token);
        }
        if (token == JsonToken.START_OBJECT) {
            var object = new LinkedHashMap<String, Object>();
            String fieldName;
            while ((fieldName = parser.nextName()) != null) {
                parser.nextToken();
                var value = parse(parser);
                object.put(fieldName, value);
            }
            return object;
        }
        if (token == JsonToken.START_ARRAY) {
            var object = new ArrayList<>();
            while ((token = parser.nextToken()) != JsonToken.END_ARRAY) {
                var value = parse(parser);
                object.add(value);
            }
            return object;
        }
        throw new StreamReadException(parser, "Unexpected token " + token);
    }

    public static void write(JsonGenerator gen, @Nullable Object object) {
        if (object == null) {
            gen.writeNull();
            return;
        }
        if (object instanceof String str) {
            gen.writeString(str);
            return;
        }
        if (object instanceof Integer i) {
            gen.writeNumber(i);
            return;
        }
        if (object instanceof Boolean b) {
            gen.writeBoolean(b);
            return;
        }
        if (object instanceof Short sh) {
            gen.writeNumber(sh);
            return;
        }
        if (object instanceof Byte b) {
            gen.writeNumber(b);
            return;
        }
        if (object instanceof Long l) {
            gen.writeNumber(l);
            return;
        }
        if (object instanceof Double d) {
            gen.writeNumber(d);
            return;
        }
        if (object instanceof Float f) {
            gen.writeNumber(f);
            return;
        }
        if (object instanceof BigDecimal bd) {
            gen.writeNumber(bd);
            return;
        }
        if (object instanceof BigInteger bi) {
            gen.writeNumber(bi);
            return;
        }
        if (object instanceof OffsetDateTime dt) {
            gen.writeString(dt.toString());
            return;
        }
        if (object instanceof LocalDateTime dt) {
            gen.writeString(dt.toString());
            return;
        }
        if (object instanceof LocalDate date) {
            gen.writeString(date.toString());
            return;
        }
        if (object instanceof Enum<?> e) {
            gen.writeString(e.name());
            return;
        }
        if (object instanceof byte[] bytes) {
            gen.writeBinary(bytes);
            return;
        }
        if (object instanceof UUID uuid) {
            gen.writeString(uuid.toString());
            return;
        }
        if (object instanceof RawJson rawJson) {
            gen.writeRawValue(rawJson);
            return;
        }
        if (object instanceof Map<?, ?> map) {
            gen.writeStartObject(map);
            for (var entry : map.entrySet()) {
                var key = entry.getKey();
                if (key instanceof String str) {
                    gen.writeName(str);
                } else if (key instanceof SerializableString str) {
                    gen.writeName(str);
                } else {
                    throw new StreamWriteException(gen, "Maps key should be strings");
                }
                var value = entry.getValue();
                write(gen, value);
            }
            gen.writeEndObject();
            return;
        }
        if (object instanceof Iterable<?> iterable) {
            gen.writeStartArray(iterable);
            for (var o : iterable) {
                write(gen, o);
            }
            gen.writeEndArray();
            return;
        }
        throw new IllegalArgumentException("Unsupported JSON object value type: %s; supported types are String, Integer, Short, Byte, Long, Boolean, Double, Float, BigInteger, BigDecimal, OffsetDateTime, LocalDateTime, LocalDate, Enum, byte[], RawJson, UUID, Map<String, T>, and Iterable<T>".formatted(object.getClass().getName()));
    }
}
