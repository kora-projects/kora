package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class LocalTimeJsonReader implements JsonReader<LocalTime> {

    @Override
    public @Nullable LocalTime read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readLocalTime();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        LocalTime fast = IsoDateTimeParser.tryParseLocalTime(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId).toLocalTime();
        }
        try {
            return LocalTime.parse(str);
        } catch (DateTimeParseException ignored) {
            return ZonedDateTime.parse(str).toInstant().atZone(zoneId).toLocalTime();
        }
    }
}
