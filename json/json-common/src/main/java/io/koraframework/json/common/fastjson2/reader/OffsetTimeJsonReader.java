package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class OffsetTimeJsonReader implements JsonReader<OffsetTime> {

    @Override
    public @Nullable OffsetTime read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readOffsetTime();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        OffsetTime fast = IsoDateTimeParser.tryParseOffsetTime(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return OffsetTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId);
        }
        try {
            return OffsetTime.parse(str);
        } catch (DateTimeParseException ignored) {
            return ZonedDateTime.parse(str).toOffsetDateTime().toOffsetTime();
        }
    }
}
