package io.koraframework.json.common.reader;


import io.koraframework.json.common.JsonReader;
import io.koraframework.json.common.internal.JsonReadErrors;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.StreamReadException;

import java.util.SortedSet;
import java.util.TreeSet;

public class SortedSetJsonReader<T extends Comparable<T>> implements JsonReader<SortedSet<T>> {
    private final JsonReader<T> reader;

    public SortedSetJsonReader(JsonReader<T> reader) {
        this.reader = reader;
    }

    @Override
    public SortedSet<T> read(JsonParser parser) {
        var token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token != JsonToken.START_ARRAY) {
            throw JsonReadErrors.unexpectedValue(parser, "json array", "an array");
        }
        token = parser.nextToken();
        if (token == JsonToken.END_ARRAY) {
            return new TreeSet<>();
        }
        var result = new TreeSet<T>();
        while (token != JsonToken.END_ARRAY) {
            var element = this.reader.read(parser);
            if (element == null) {
                throw new StreamReadException(parser, "Failed to read json sorted set: null elements are not supported (at " + JsonReadErrors.jsonPath(parser) + ")");
            }
            result.add(element);
            token = parser.nextToken();
        }

        return result;
    }
}
