package io.koraframework.json.common.fastjson2.reader;

import org.jspecify.annotations.*;

import java.time.*;
import java.util.*;

final class IsoDateTimeParser {

    private static final int[] NANO_MULTIPLIERS = {
        100_000_000,
        10_000_000,
        1_000_000,
        100_000,
        10_000,
        1_000,
        100,
        10,
        1
    };
    private static volatile @Nullable String cachedZoneName;
    private static volatile @Nullable ZoneId cachedZoneId;

    private IsoDateTimeParser() {}

    static @Nullable Duration tryParseDuration(String s) {
        int len = s.length();
        if (len < 3) {
            return null;
        }
        int pos = 0;
        boolean negateAll = false;
        char first = s.charAt(0);
        if (first == '-') {
            negateAll = true;
            pos = 1;
        } else if (first == '+') {
            pos = 1;
        }
        if (pos >= len || (s.charAt(pos) != 'P' && s.charAt(pos) != 'p')) {
            return null;
        }
        pos++;
        if (pos >= len) {
            return null;
        }

        long totalSeconds = 0L;
        int totalNanos = 0;
        boolean seenTime = false;
        boolean parsedAnyUnit = false;
        int lastOrder = 0; // 1=D, 2=H, 3=M, 4=S

        while (pos < len) {
            char c = s.charAt(pos);
            if (c == 'T' || c == 't') {
                if (seenTime || pos + 1 >= len) {
                    return null;
                }
                seenTime = true;
                pos++;
                continue;
            }

            boolean negUnit = false;
            if (c == '-') {
                negUnit = true;
                pos++;
            } else if (c == '+') {
                pos++;
            }
            if (pos >= len) {
                return null;
            }

            int numStart = pos;
            long val = 0L;
            while (pos < len) {
                char d = s.charAt(pos);
                if (d < '0' || d > '9') {
                    break;
                }
                if (val > (Long.MAX_VALUE - 9) / 10) {
                    return null;
                }
                val = val * 10 + (d - '0');
                pos++;
            }
            if (pos == numStart || pos >= len) {
                return null;
            }
            if (negUnit) {
                val = -val;
            }

            char unit = s.charAt(pos);
            if (!seenTime) {
                if ((unit == 'D' || unit == 'd') && lastOrder < 1) {
                    try {
                        totalSeconds = Math.addExact(totalSeconds, Math.multiplyExact(val, 86_400L));
                    } catch (ArithmeticException e) {
                        return null;
                    }
                    lastOrder = 1;
                    parsedAnyUnit = true;
                    pos++;
                } else {
                    return null;
                }
            } else {
                if ((unit == 'H' || unit == 'h') && lastOrder < 2) {
                    try {
                        totalSeconds = Math.addExact(totalSeconds, Math.multiplyExact(val, 3_600L));
                    } catch (ArithmeticException e) {
                        return null;
                    }
                    lastOrder = 2;
                    parsedAnyUnit = true;
                    pos++;
                } else if ((unit == 'M' || unit == 'm') && lastOrder < 3) {
                    try {
                        totalSeconds = Math.addExact(totalSeconds, Math.multiplyExact(val, 60L));
                    } catch (ArithmeticException e) {
                        return null;
                    }
                    lastOrder = 3;
                    parsedAnyUnit = true;
                    pos++;
                } else if ((unit == 'S' || unit == 's') && lastOrder < 4) {
                    try {
                        totalSeconds = Math.addExact(totalSeconds, val);
                    } catch (ArithmeticException e) {
                        return null;
                    }
                    lastOrder = 4;
                    parsedAnyUnit = true;
                    pos++;
                } else if ((unit == '.' || unit == ',') && lastOrder < 4) {
                    pos++;
                    int fracStart = pos;
                    int fracDigits = 0;
                    int nanos = 0;
                    while (pos < len) {
                        char d = s.charAt(pos);
                        if (d < '0' || d > '9') {
                            break;
                        }
                        if (fracDigits < 9) {
                            nanos += (d - '0') * NANO_MULTIPLIERS[fracDigits];
                        }
                        fracDigits++;
                        pos++;
                    }
                    if (fracStart == pos || pos >= len) {
                        return null;
                    }
                    char secUnit = s.charAt(pos);
                    if (secUnit != 'S' && secUnit != 's') {
                        return null;
                    }
                    if (negUnit) {
                        nanos = -nanos;
                    }
                    try {
                        totalSeconds = Math.addExact(totalSeconds, val);
                    } catch (ArithmeticException e) {
                        return null;
                    }
                    totalNanos = nanos;
                    lastOrder = 4;
                    parsedAnyUnit = true;
                    pos++;
                } else {
                    return null;
                }
            }
        }

        if (!parsedAnyUnit) {
            return null;
        }
        Duration d = Duration.ofSeconds(totalSeconds, totalNanos);
        return negateAll ? d.negated() : d;
    }

    static @Nullable Period tryParsePeriod(String s) {
        int len = s.length();
        if (len < 3) {
            return null;
        }
        int pos = 0;
        int sign = 1;
        char first = s.charAt(0);
        if (first == '-') {
            sign = -1;
            pos = 1;
        } else if (first == '+') {
            pos = 1;
        }
        if (pos >= len || (s.charAt(pos) != 'P' && s.charAt(pos) != 'p')) {
            return null;
        }
        pos++;
        if (pos >= len) {
            return null;
        }

        int years = 0;
        int months = 0;
        int days = 0;
        boolean parsedAnyUnit = false;
        int lastOrder = 0; // 1=Y, 2=M, 3=W, 4=D

        while (pos < len) {
            char c = s.charAt(pos);
            boolean negUnit = false;
            if (c == '-') {
                negUnit = true;
                pos++;
            } else if (c == '+') {
                pos++;
            }
            if (pos >= len) {
                return null;
            }

            int numStart = pos;
            long val = 0L;
            while (pos < len) {
                char d = s.charAt(pos);
                if (d < '0' || d > '9') {
                    break;
                }
                val = val * 10 + (d - '0');
                if (val > 2_147_483_648L) {
                    return null;
                }
                pos++;
            }
            if (pos == numStart || pos >= len) {
                return null;
            }
            if (negUnit) {
                val = -val;
            }
            long signedVal = val * sign;
            if (signedVal < Integer.MIN_VALUE || signedVal > Integer.MAX_VALUE) {
                return null;
            }
            int intVal = (int) signedVal;

            char unit = s.charAt(pos);
            if ((unit == 'Y' || unit == 'y') && lastOrder < 1) {
                years = intVal;
                lastOrder = 1;
            } else if ((unit == 'M' || unit == 'm') && lastOrder < 2) {
                months = intVal;
                lastOrder = 2;
            } else if ((unit == 'W' || unit == 'w') && lastOrder < 3) {
                try {
                    days = Math.addExact(days, Math.multiplyExact(intVal, 7));
                } catch (ArithmeticException e) {
                    return null;
                }
                lastOrder = 3;
            } else if ((unit == 'D' || unit == 'd') && lastOrder < 4) {
                try {
                    days = Math.addExact(days, intVal);
                } catch (ArithmeticException e) {
                    return null;
                }
                lastOrder = 4;
            } else {
                return null;
            }
            parsedAnyUnit = true;
            pos++;
        }

        if (!parsedAnyUnit) {
            return null;
        }
        return Period.of(years, months, days);
    }

    private static ZoneId resolveBracketZone(String s, int from, int to) {
        int len = to - from;
        String lastName = cachedZoneName;
        if (lastName != null && lastName.length() == len && s.regionMatches(from, lastName, 0, len)) {
            return Objects.requireNonNull(cachedZoneId);
        }
        String name = s.substring(from, to);
        ZoneId zone = ZoneId.of(name);
        cachedZoneName = name;
        cachedZoneId = zone;
        return zone;
    }

    static @Nullable Long tryParseEpochMillis(String s, boolean formatUnixTime) {
        int len = s.length();
        if (len == 0) {
            return null;
        }
        int i = 0;
        boolean negative = false;
        char first = s.charAt(0);
        if (first == '-') {
            if (len == 1) {
                return null;
            }
            negative = true;
            i = 1;
        } else if (first == '+') {
            if (len == 1) {
                return null;
            }
            i = 1;
        }
        long limit = negative ? Long.MIN_VALUE : -Long.MAX_VALUE;
        long multmin = limit / 10;
        long result = 0;
        for (; i < len; i++) {
            int digit = s.charAt(i) - '0';
            if (digit < 0 || digit > 9 || result < multmin) {
                return null;
            }
            result *= 10;
            if (result < limit + digit) {
                return null;
            }
            result -= digit;
        }
        long millis = negative ? result : -result;
        return formatUnixTime ? millis * 1000L : millis;
    }

    static @Nullable Instant tryParseInstant(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 16) {
            return null;
        }
        if (s.charAt(4) != '-' || s.charAt(7) != '-'
            || (s.charAt(10) != 'T' && s.charAt(10) != 't' && s.charAt(10) != ' ')
            || s.charAt(13) != ':') {
            return null;
        }

        int year = parse4Digits(s, 0);
        int month = parse2Digits(s, 5);
        int day = parse2Digits(s, 8);
        int hour = parse2Digits(s, 11);
        int minute = parse2Digits(s, 14);

        if ((year | month | day | hour | minute) < 0) {
            return null;
        }
        if (month < 1 || month > 12 || day < 1 || day > maxDayOfMonth(year, month)
            || hour > 23 || minute > 59) {
            return null;
        }

        int pos = 16;
        int second = 0;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == ':') {
            if (len < 19) {
                return null;
            }
            second = parse2Digits(s, 17);
            if (second < 0 || second > 59) {
                return null;
            }
            pos = 19;
            if (pos < len && s.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                int fracDigits = 0;
                while (pos < len) {
                    char c = s.charAt(pos);
                    if (c < '0' || c > '9') {
                        break;
                    }
                    if (fracDigits < 9) {
                        nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                    }
                    fracDigits++;
                    pos++;
                }
                if (fracStart == pos) {
                    return null;
                }
            }
        }

        if (pos == len) {
            if (defaultZone == ZoneOffset.UTC) {
                long epochDay = toEpochDay(year, month, day);
                return Instant.ofEpochSecond(epochDay * 86_400L + hour * 3_600L + minute * 60L + second, nanos);
            }
            if (defaultZone instanceof ZoneOffset zo) {
                long epochDay = toEpochDay(year, month, day);
                return Instant.ofEpochSecond(epochDay * 86_400L + hour * 3_600L + minute * 60L + second - zo.getTotalSeconds(), nanos);
            }
            return LocalDateTime.of(year, month, day, hour, minute, second, nanos).atZone(defaultZone).toInstant();
        }

        int offsetEnd = len;
        if (s.charAt(len - 1) == ']') {
            int bracketOpen = s.indexOf('[', pos);
            if (bracketOpen <= pos || bracketOpen + 1 >= len - 1) {
                return null;
            }
            offsetEnd = bracketOpen;
        }
        if (pos < offsetEnd && s.charAt(pos) == ' ') {
            pos++;
        }

        int offsetSeconds = parseOffsetSeconds(s, pos, offsetEnd);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }

        long epochDay = toEpochDay(year, month, day);
        long epochSecond = epochDay * 86_400L + hour * 3_600L + minute * 60L + second - offsetSeconds;
        return Instant.ofEpochSecond(epochSecond, nanos);
    }

    static @Nullable LocalTime tryParseLocalTime(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 5) {
            return null;
        }
        if (len >= 16 && s.charAt(4) == '-' && s.charAt(7) == '-') {
            LocalDateTime ldt = tryParseLocalDateTime(s, defaultZone);
            return ldt != null ? ldt.toLocalTime() : null;
        }
        if (s.charAt(2) != ':') {
            return null;
        }
        int hour = parse2Digits(s, 0);
        int minute = parse2Digits(s, 3);
        if ((hour | minute) < 0 || hour > 23 || minute > 59) {
            return null;
        }
        if (len == 5) {
            return LocalTime.of(hour, minute);
        }
        if (len < 8 || s.charAt(5) != ':') {
            return null;
        }
        int second = parse2Digits(s, 6);
        if (second < 0 || second > 59) {
            return null;
        }

        int pos = 8;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == '.') {
            pos++;
            int fracStart = pos;
            int fracDigits = 0;
            while (pos < len) {
                char c = s.charAt(pos);
                if (c < '0' || c > '9') {
                    break;
                }
                if (fracDigits < 9) {
                    nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                }
                fracDigits++;
                pos++;
            }
            if (fracStart == pos) {
                return null;
            }
        }

        if (pos == len) {
            return LocalTime.of(hour, minute, second, nanos);
        }

        int offsetSeconds = parseOffsetSeconds(s, pos, len);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }

        int targetOffsetSeconds = defaultZone == ZoneOffset.UTC
            ? 0
            : (defaultZone instanceof ZoneOffset zo ? zo.getTotalSeconds() : defaultZone.getRules().getOffset(Instant.now()).getTotalSeconds());
        int totalSeconds = Math.floorMod(hour * 3_600 + minute * 60 + second - offsetSeconds + targetOffsetSeconds, 86_400);
        return LocalTime.ofNanoOfDay(totalSeconds * 1_000_000_000L + nanos);
    }

    static @Nullable LocalDate tryParseLocalDate(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 10) {
            return null;
        }
        if (len > 10) {
            LocalDateTime ldt = tryParseLocalDateTime(s, defaultZone);
            return ldt != null ? ldt.toLocalDate() : null;
        }
        if (s.charAt(4) != '-' || s.charAt(7) != '-') {
            return null;
        }

        int year = parse4Digits(s, 0);
        int month = parse2Digits(s, 5);
        int day = parse2Digits(s, 8);

        if ((year | month | day) < 0) {
            return null;
        }
        if (month < 1 || month > 12 || day < 1 || day > maxDayOfMonth(year, month)) {
            return null;
        }
        return LocalDate.of(year, month, day);
    }

    static @Nullable LocalDateTime tryParseLocalDateTime(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 16) {
            return null;
        }
        if (s.charAt(4) != '-' || s.charAt(7) != '-'
            || (s.charAt(10) != 'T' && s.charAt(10) != 't' && s.charAt(10) != ' ')
            || s.charAt(13) != ':') {
            return null;
        }

        int year = parse4Digits(s, 0);
        int month = parse2Digits(s, 5);
        int day = parse2Digits(s, 8);
        int hour = parse2Digits(s, 11);
        int minute = parse2Digits(s, 14);

        if ((year | month | day | hour | minute) < 0) {
            return null;
        }
        if (month < 1 || month > 12 || day < 1 || day > maxDayOfMonth(year, month)
            || hour > 23 || minute > 59) {
            return null;
        }

        int pos = 16;
        int second = 0;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == ':') {
            if (len < 19) {
                return null;
            }
            second = parse2Digits(s, 17);
            if (second < 0 || second > 59) {
                return null;
            }
            pos = 19;
            if (pos < len && s.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                int fracDigits = 0;
                while (pos < len) {
                    char c = s.charAt(pos);
                    if (c < '0' || c > '9') {
                        break;
                    }
                    if (fracDigits < 9) {
                        nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                    }
                    fracDigits++;
                    pos++;
                }
                if (fracStart == pos) {
                    return null;
                }
            }
        }

        if (pos == len) {
            return LocalDateTime.of(year, month, day, hour, minute, second, nanos);
        }

        int offsetEnd = len;
        if (s.charAt(len - 1) == ']') {
            int bracketOpen = s.indexOf('[', pos);
            if (bracketOpen <= pos || bracketOpen + 1 >= len - 1) {
                return null;
            }
            offsetEnd = bracketOpen;
        }
        if (pos < offsetEnd && s.charAt(pos) == ' ') {
            pos++;
        }

        int offsetSeconds = parseOffsetSeconds(s, pos, offsetEnd);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }

        long epochDay = toEpochDay(year, month, day);
        long epochSecond = epochDay * 86_400L + hour * 3_600L + minute * 60L + second - offsetSeconds;
        if (defaultZone == ZoneOffset.UTC) {
            return LocalDateTime.ofEpochSecond(epochSecond, nanos, ZoneOffset.UTC);
        }
        if (defaultZone instanceof ZoneOffset zo) {
            return LocalDateTime.ofEpochSecond(epochSecond, nanos, zo);
        }
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSecond, nanos), defaultZone);
    }

    static @Nullable ZonedDateTime tryParseZonedDateTime(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 16) {
            return null;
        }
        if (s.charAt(4) != '-' || s.charAt(7) != '-'
            || (s.charAt(10) != 'T' && s.charAt(10) != 't' && s.charAt(10) != ' ')
            || s.charAt(13) != ':') {
            return null;
        }

        int year = parse4Digits(s, 0);
        int month = parse2Digits(s, 5);
        int day = parse2Digits(s, 8);
        int hour = parse2Digits(s, 11);
        int minute = parse2Digits(s, 14);

        if ((year | month | day | hour | minute) < 0) {
            return null;
        }
        if (month < 1 || month > 12 || day < 1 || day > maxDayOfMonth(year, month)
            || hour > 23 || minute > 59) {
            return null;
        }

        int pos = 16;
        int second = 0;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == ':') {
            if (len < 19) {
                return null;
            }
            second = parse2Digits(s, 17);
            if (second < 0 || second > 59) {
                return null;
            }
            pos = 19;
            if (pos < len && s.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                int fracDigits = 0;
                while (pos < len) {
                    char c = s.charAt(pos);
                    if (c < '0' || c > '9') {
                        break;
                    }
                    if (fracDigits < 9) {
                        nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                    }
                    fracDigits++;
                    pos++;
                }
                if (fracStart == pos) {
                    return null;
                }
            }
        }

        if (pos == len) {
            return LocalDateTime.of(year, month, day, hour, minute, second, nanos).atZone(defaultZone);
        }

        int offsetEnd = len;
        ZoneId explicitZone = null;
        if (s.charAt(len - 1) == ']') {
            int bracketOpen = s.indexOf('[', pos);
            if (bracketOpen <= pos || bracketOpen + 1 >= len - 1) {
                return null;
            }
            explicitZone = resolveBracketZone(s, bracketOpen + 1, len - 1);
            offsetEnd = bracketOpen;
        }
        if (pos < offsetEnd && s.charAt(pos) == ' ') {
            pos++;
        }

        int offsetSeconds = parseOffsetSeconds(s, pos, offsetEnd);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }

        ZoneOffset offset = offsetSeconds == 0 ? ZoneOffset.UTC : ZoneOffset.ofTotalSeconds(offsetSeconds);
        if (explicitZone == null || explicitZone.equals(offset)) {
            return ZonedDateTime.of(year, month, day, hour, minute, second, nanos, offset);
        }
        return ZonedDateTime.ofLocal(
            LocalDateTime.of(year, month, day, hour, minute, second, nanos),
            explicitZone,
            offset
        );
    }

    static @Nullable OffsetTime tryParseOffsetTime(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 5) {
            return null;
        }
        // Если пришла полная дата-время ("2026-11-29T08:27:00+03:00")
        if (len >= 16 && s.charAt(4) == '-' && s.charAt(7) == '-') {
            OffsetDateTime odt = tryParseOffsetDateTime(s, defaultZone);
            return odt != null ? odt.toOffsetTime() : null;
        }
        if (s.charAt(2) != ':') {
            return null;
        }
        int hour = parse2Digits(s, 0);
        int minute = parse2Digits(s, 3);
        if ((hour | minute) < 0 || hour > 23 || minute > 59) {
            return null;
        }
        if (len == 5) {
            ZoneOffset offset = defaultZone == ZoneOffset.UTC
                ? ZoneOffset.UTC
                : (defaultZone instanceof ZoneOffset zo ? zo : defaultZone.getRules().getOffset(Instant.now()));
            return OffsetTime.of(hour, minute, 0, 0, offset);
        }
        if (len < 8 || s.charAt(5) != ':') {
            return null;
        }
        int second = parse2Digits(s, 6);
        if (second < 0 || second > 59) {
            return null;
        }

        int pos = 8;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == '.') {
            pos++;
            int fracStart = pos;
            int fracDigits = 0;
            while (pos < len) {
                char c = s.charAt(pos);
                if (c < '0' || c > '9') {
                    break;
                }
                if (fracDigits < 9) {
                    nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                }
                fracDigits++;
                pos++;
            }
            if (fracStart == pos) {
                return null;
            }
        }

        if (pos == len) {
            ZoneOffset offset = defaultZone == ZoneOffset.UTC
                ? ZoneOffset.UTC
                : (defaultZone instanceof ZoneOffset zo ? zo : defaultZone.getRules().getOffset(Instant.now()));
            return OffsetTime.of(hour, minute, second, nanos, offset);
        }

        int offsetSeconds = parseOffsetSeconds(s, pos, len);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }

        ZoneOffset offset = offsetSeconds == 0 ? ZoneOffset.UTC : ZoneOffset.ofTotalSeconds(offsetSeconds);
        return OffsetTime.of(hour, minute, second, nanos, offset);
    }

    static @Nullable OffsetDateTime tryParseOffsetDateTime(String s, ZoneId defaultZone) {
        int len = s.length();
        if (len < 16) {
            return null;
        }
        if (s.charAt(4) != '-' || s.charAt(7) != '-'
            || (s.charAt(10) != 'T' && s.charAt(10) != 't' && s.charAt(10) != ' ')
            || s.charAt(13) != ':') {
            return null;
        }
        int year = parse4Digits(s, 0);
        int month = parse2Digits(s, 5);
        int day = parse2Digits(s, 8);
        int hour = parse2Digits(s, 11);
        int minute = parse2Digits(s, 14);
        if ((year | month | day | hour | minute) < 0) {
            return null;
        }
        if (month < 1 || month > 12 || day < 1 || day > maxDayOfMonth(year, month)
            || hour > 23 || minute > 59) {
            return null;
        }
        int pos = 16;
        int second = 0;
        int nanos = 0;
        if (pos < len && s.charAt(pos) == ':') {
            if (len < 19) {
                return null;
            }
            second = parse2Digits(s, 17);
            if (second < 0 || second > 59) {
                return null;
            }
            pos = 19;
            if (pos < len && s.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                int fracDigits = 0;
                while (pos < len) {
                    char c = s.charAt(pos);
                    if (c < '0' || c > '9') {
                        break;
                    }
                    if (fracDigits < 9) {
                        nanos += (c - '0') * NANO_MULTIPLIERS[fracDigits];
                    }
                    fracDigits++;
                    pos++;
                }
                if (fracStart == pos) {
                    return null;
                }
            }
        }
        if (pos == len) {
            if (defaultZone == ZoneOffset.UTC) {
                return OffsetDateTime.of(year, month, day, hour, minute, second, nanos, ZoneOffset.UTC);
            }
            if (defaultZone instanceof ZoneOffset zo) {
                return OffsetDateTime.of(year, month, day, hour, minute, second, nanos, zo);
            }
            LocalDateTime ldt = LocalDateTime.of(year, month, day, hour, minute, second, nanos);
            return OffsetDateTime.of(ldt, defaultZone.getRules().getOffset(ldt));
        }
        int offsetEnd = len;
        if (s.charAt(len - 1) == ']') {
            int bracketOpen = s.indexOf('[', pos);
            if (bracketOpen <= pos || bracketOpen + 1 >= len - 1) {
                return null;
            }
            offsetEnd = bracketOpen;
        }
        if (pos < offsetEnd && s.charAt(pos) == ' ') {
            pos++;
        }
        int offsetSeconds = parseOffsetSeconds(s, pos, offsetEnd);
        if (offsetSeconds == Integer.MIN_VALUE) {
            return null;
        }
        ZoneOffset offset = offsetSeconds == 0 ? ZoneOffset.UTC : ZoneOffset.ofTotalSeconds(offsetSeconds);
        return OffsetDateTime.of(year, month, day, hour, minute, second, nanos, offset);
    }

    private static int parseOffsetSeconds(String s, int pos, int len) {
        char tzChar = s.charAt(pos);
        if (tzChar == 'Z' || tzChar == 'z') {
            return pos + 1 == len ? 0 : Integer.MIN_VALUE;
        }
        if (tzChar != '+' && tzChar != '-') {
            return Integer.MIN_VALUE;
        }
        int sign = tzChar == '+' ? 1 : -1;
        int rem = len - pos - 1;
        int offHour;
        int offMin = 0;
        int offSec = 0;
        if (rem == 2) {
            offHour = parse2Digits(s, pos + 1);
        } else if (rem == 4) {
            offHour = parse2Digits(s, pos + 1);
            offMin = parse2Digits(s, pos + 3);
        } else if (rem == 5 && s.charAt(pos + 3) == ':') {
            offHour = parse2Digits(s, pos + 1);
            offMin = parse2Digits(s, pos + 4);
        } else if (rem == 6) {
            offHour = parse2Digits(s, pos + 1);
            offMin = parse2Digits(s, pos + 3);
            offSec = parse2Digits(s, pos + 5);
        } else if (rem == 8 && s.charAt(pos + 3) == ':' && s.charAt(pos + 6) == ':') {
            offHour = parse2Digits(s, pos + 1);
            offMin = parse2Digits(s, pos + 4);
            offSec = parse2Digits(s, pos + 7);
        } else {
            return Integer.MIN_VALUE;
        }
        if ((offHour | offMin | offSec) < 0 || offHour > 18 || offMin > 59 || offSec > 59) {
            return Integer.MIN_VALUE;
        }
        return sign * (offHour * 3600 + offMin * 60 + offSec);
    }

    private static int parse2Digits(String s, int off) {
        int d0 = s.charAt(off) - '0';
        int d1 = s.charAt(off + 1) - '0';
        if ((d0 | d1) < 0 || d0 > 9 || d1 > 9) {
            return -1;
        }
        return d0 * 10 + d1;
    }

    private static int parse4Digits(String s, int off) {
        int d0 = s.charAt(off) - '0';
        int d1 = s.charAt(off + 1) - '0';
        int d2 = s.charAt(off + 2) - '0';
        int d3 = s.charAt(off + 3) - '0';
        if ((d0 | d1 | d2 | d3) < 0 || d0 > 9 || d1 > 9 || d2 > 9 || d3 > 9) {
            return -1;
        }
        return d0 * 1000 + d1 * 100 + d2 * 10 + d3;
    }

    private static int maxDayOfMonth(int year, int month) {
        return switch (month) {
            case 2 -> ((year & 3) == 0 && (year % 100 != 0 || year % 400 == 0)) ? 29 : 28;
            case 4, 6, 9, 11 -> 30;
            default -> 31;
        };
    }

    private static long toEpochDay(int year, int month, int day) {
        long y = year;
        long m = month;
        if (m <= 2) {
            y--;
        }
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + day - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146_097L + doe - 719_468L;
    }
}
