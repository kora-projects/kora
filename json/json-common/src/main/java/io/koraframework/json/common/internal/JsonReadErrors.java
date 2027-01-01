package io.koraframework.json.common.internal;

import tools.jackson.core.JsonParser;
import tools.jackson.core.exc.StreamReadException;

public final class JsonReadErrors {

    private JsonReadErrors() { }

    public static StreamReadException unexpectedValue(JsonParser parser, String target, String expected) {
        return new StreamReadException(parser, "Failed to read " + target + ": expected " + expected + ", but got " + actualValue(parser) + " (at " + jsonPath(parser) + ")");
    }

    public static String jsonPath(JsonParser parser) {
        var pointer = parser.streamReadContext().pathAsPointer().toString();
        return pointer.isEmpty() ? "<root>" : pointer;
    }

    private static String actualValue(JsonParser parser) {
        var token = parser.currentToken();
        if (token == null) {
            return "nothing (end of input)";
        }
        var value = parser.getValueAsString();
        if (value != null && value.length() > 128) {
            value = value.substring(0, 128) + "...(truncated)";
        }
        return switch (token) {
            case VALUE_NULL -> "null";
            case START_OBJECT -> "an object";
            case START_ARRAY -> "an array";
            case VALUE_STRING -> "a string \"" + value + "\"";
            case VALUE_NUMBER_INT -> "a number " + value;
            case VALUE_NUMBER_FLOAT -> "a fractional number " + value;
            case VALUE_TRUE, VALUE_FALSE -> "a boolean " + value;
            default -> "token " + token;
        };
    }
}
