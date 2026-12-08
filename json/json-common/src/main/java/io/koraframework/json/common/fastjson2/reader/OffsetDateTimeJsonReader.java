package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class OffsetDateTimeJsonReader implements JsonReader<OffsetDateTime> {

    @Override
    public @Nullable OffsetDateTime read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readOffsetDateTime();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        OffsetDateTime fast = IsoDateTimeParser.tryParseOffsetDateTime(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId);
        }
        try {
            return OffsetDateTime.parse(str);
        } catch (DateTimeParseException ignored) {
            return ZonedDateTime.parse(str).toOffsetDateTime();
        }
    }
}
