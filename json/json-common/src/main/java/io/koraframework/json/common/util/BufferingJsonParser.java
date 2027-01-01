package io.koraframework.json.common.util;

import io.koraframework.json.common.JsonModule;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.*;
import tools.jackson.core.io.ContentReference;
import tools.jackson.core.io.IOContext;
import tools.jackson.core.json.JsonParserBase;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;

public class BufferingJsonParser extends JsonParserBase {
    private final ArrayList<JsonSegment> tokens = new ArrayList<>();
    private final JsonParser delegate;

    public BufferingJsonParser(JsonParser delegate) {
        super(
            delegate.objectReadContext(),
            new IOContext(
                delegate.streamReadConstraints(),
                StreamWriteConstraints.defaults(),
                ErrorReportConfiguration.defaults(),
                JsonModule.JSON_FACTORY._getBufferRecycler(),
                ContentReference.rawReference(delegate),
                false,
                JsonEncoding.UTF8
            ),
            delegate.streamReadFeatures(),
            delegate.objectReadContext().getFormatReadFeatures(0)
        );
        this.delegate = delegate;
        this._currToken = delegate.currentToken();
        if (this._currToken != null) {
            this.tokens.add(this.data(this._currToken, this.delegate));
        }
    }

    public JsonSegmentJsonParser reset() {
        return new JsonSegmentJsonParser(this._objectReadContext, this._ioContext, this._streamReadFeatures, this._formatReadFeatures, new ArrayList<>(this.tokens));
    }

    @Override
    protected void _closeInput() {

    }

    private JsonSegment data(JsonToken token, JsonParser parser) {
        var textCharacters = parser.getStringCharacters();
        var textOffset = parser.getStringOffset();
        var textLength = parser.getStringLength();
        final boolean isNegative;
        if (!token.isNumeric()) {
            isNegative = false;
        } else {
            isNegative = isCurrentNumberNegative(parser);
        }
        return new JsonSegment(token, Arrays.copyOfRange(textCharacters, textOffset, textOffset + textLength), isNegative);
    }

    private boolean isCurrentNumberNegative(JsonParser parser) {
        return switch (parser.getNumberType()) {
            case INT -> parser.getIntValue() < 0;
            case LONG -> parser.getLongValue() < 0;
            case BIG_INTEGER -> ((BigInteger) parser.getNumberValue()).signum() < 0;
            case FLOAT -> parser.getFloatValue() < 0;
            case DOUBLE -> parser.getDoubleValue() < 0;
            case BIG_DECIMAL -> ((BigDecimal) parser.getNumberValue()).signum() < 0;
        };
    }

    @Override
    public TokenStreamLocation currentTokenLocation() {
        return TokenStreamLocation.NA;
    }

    @Override
    public TokenStreamLocation currentLocation() {
        return TokenStreamLocation.NA;
    }

    @Override
    public Object streamReadInputSource() {
        return null;
    }

    @Override
    public JsonToken nextToken() {
        var nextToken = this.delegate.nextToken();
        if (nextToken == null) {
            return null;
        }
        var data = this.data(nextToken, this.delegate);
        this.tokens.add(data);
        if (nextToken == JsonToken.PROPERTY_NAME) {
            this._streamReadContext.setCurrentName(new String(data.data()));
        }
        this._textBuffer.resetWithShared(data.data(), 0, data.data().length);
        this._currToken = nextToken;
        return nextToken;
    }

    @Nullable
    public JsonSegment currentData() {
        return this.tokens.isEmpty() ? null : this.tokens.getLast();
    }

    @Override
    public String getString() throws JacksonException {
        var currentData = this.currentData();
        if (currentData == null) {
            return delegate.getString();
        }
        return new String(currentData.data());
    }

    @Override
    public char[] getStringCharacters() throws JacksonException {
        var currentData = this.currentData();
        if (currentData == null) {
            return delegate.getStringCharacters();
        }
        return currentData.data();
    }

    @Override
    public int getStringLength() throws JacksonException {
        var currentData = this.currentData();
        if (currentData == null) {
            return delegate.getStringLength();
        }
        return currentData.data().length;
    }

    @Override
    public int getStringOffset() throws JacksonException {
        var currentData = this.currentData();
        if (currentData == null) {
            return delegate.getStringOffset();
        }
        return 0;
    }

}
