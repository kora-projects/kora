package io.koraframework.json.common.util;

import io.koraframework.json.common.internal.JsonReadErrors;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.core.io.SerializedString;

public final class DiscriminatorHelper {

    private DiscriminatorHelper() { }

    @Nullable
    public static String readStringDiscriminator(BufferingJsonParser parser, String fieldName) {
        var token = parser.currentToken();
        var name = new SerializedString(fieldName);
        if (token != JsonToken.START_OBJECT) {
            throw JsonReadErrors.unexpectedValue(parser, "json", "an object to read discriminator field \"" + fieldName + "\"");
        }
        while (!parser.nextName(name)) {
            if (parser.currentToken() == JsonToken.END_OBJECT) {
                return null;
            }
            parser.skipChildren();
        }
        if (parser.nextToken() != JsonToken.VALUE_STRING) {
            throw JsonReadErrors.unexpectedValue(parser, "json", "a string discriminator value for field \"" + fieldName + "\"");
        }
        return parser.getValueAsString();
    }
}
