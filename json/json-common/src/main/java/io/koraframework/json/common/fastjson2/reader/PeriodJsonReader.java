package io.koraframework.json.common.fastjson2.reader;

import com.alibaba.fastjson2.*;
import io.koraframework.json.common.*;
import org.jspecify.annotations.*;

import java.time.*;

public class PeriodJsonReader implements JsonReader<Period> {

    @Override
    public @Nullable Period read(JSONReader reader) {
        if (reader.nextIfNull()) {
            return null;
        }
        String str = reader.readString();
        if (str == null || str.isEmpty() || "null".equals(str)) {
            return null;
        }
        Period fast = IsoDateTimeParser.tryParsePeriod(str);
        if (fast != null) {
            return fast;
        }
        return Period.parse(str);
    }
}
