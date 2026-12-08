package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class LocalDateTimeJsonReader implements JsonReader<LocalDateTime> {

    @Override
    public @Nullable LocalDateTime read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readLocalDateTime();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str) || "0000-00-00 00:00:00".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        LocalDateTime fast = IsoDateTimeParser.tryParseLocalDateTime(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId);
        }
        try {
            return LocalDateTime.parse(str);
        } catch (DateTimeParseException ignored) {
            return ZonedDateTime.parse(str).toInstant().atZone(zoneId).toLocalDateTime();
        }
    }
}
