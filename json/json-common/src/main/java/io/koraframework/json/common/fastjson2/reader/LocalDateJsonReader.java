package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;
import java.time.format.*;

public class LocalDateJsonReader implements JsonReader<LocalDate> {

    @Override
    public @Nullable LocalDate read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readLocalDate();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str) || "0000-00-00".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        LocalDate fast = IsoDateTimeParser.tryParseLocalDate(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return LocalDate.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId);
        }
        try {
            return LocalDate.parse(str);
        } catch (DateTimeParseException ignored) {
            return ZonedDateTime.parse(str).toInstant().atZone(zoneId).toLocalDate();
        }
    }
}
