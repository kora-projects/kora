package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class InstantJsonReader implements JsonReader<Instant> {

    @Override
    public @Nullable Instant read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readInstant();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        Instant fast = IsoDateTimeParser.tryParseInstant(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return Instant.ofEpochMilli(epochMillis);
        }
        try {
            return Instant.parse(str);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(str).atZone(zoneId).toInstant();
            } catch (DateTimeParseException ignored2) {
                return ZonedDateTime.parse(str).toInstant();
            }
        }
    }
}
