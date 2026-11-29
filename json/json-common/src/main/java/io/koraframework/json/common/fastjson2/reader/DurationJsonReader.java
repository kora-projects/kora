package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;

import static io.koraframework.json.common.fastjson2.reader.IsoDateTimeParser.tryParseDuration;

public class DurationJsonReader implements JsonReader<Duration> {

    @Override
    public @Nullable Duration read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        if (reader.isNumber()) {
            return Duration.ofMillis(reader.readInt64Value());
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        Duration fast = tryParseDuration(str);
        if (fast != null) {
            return fast;
        }
        return Duration.parse(str);
    }
}
