package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;

public class ZonedDateTimeJsonReader implements JsonReader<ZonedDateTime> {

    @Override
    public @Nullable ZonedDateTime read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (!reader.isString()) {
            return reader.readZonedDateTime();
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        var ctx = reader.getContext();
        ZoneId zoneId = ctx.getZoneId();
        ZonedDateTime fast = IsoDateTimeParser.tryParseZonedDateTime(str, zoneId);
        if (fast != null) {
            return fast;
        }
        Long epochMillis = IsoDateTimeParser.tryParseEpochMillis(str, ctx.isFormatUnixTime());
        if (epochMillis != null) {
            return Instant.ofEpochMilli(epochMillis).atZone(zoneId);
        }
        return ZonedDateTime.parse(str);
    }
}
