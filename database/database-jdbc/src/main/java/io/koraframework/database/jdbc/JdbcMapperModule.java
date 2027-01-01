package io.koraframework.database.jdbc;

import io.koraframework.common.annotation.DefaultComponent;
import io.koraframework.database.common.DatabaseModule;
import io.koraframework.database.jdbc.mapper.parameter.JdbcParameterColumnMapper;
import io.koraframework.database.jdbc.mapper.result.JdbcResultColumnMapper;
import io.koraframework.database.jdbc.mapper.result.JdbcResultSetMapper;
import io.koraframework.database.jdbc.mapper.result.JdbcRowMapper;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.*;
import java.util.Optional;
import java.util.UUID;

public interface JdbcMapperModule extends DatabaseModule {

    @DefaultComponent
    default <T> JdbcResultSetMapper<Optional<T>> optionalResultSetMapper(JdbcRowMapper<T> rowMapper) {
        return JdbcResultSetMapper.optionalResultSetMapper(rowMapper);
    }

    @DefaultComponent
    default JdbcRowMapper<Boolean> booleanJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getBoolean(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Short> shortJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getShort(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Byte> byteJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getByte(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Integer> integerJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getInt(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Long> longJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getLong(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Double> doubleJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getDouble(1));
    }

    @DefaultComponent
    default JdbcRowMapper<Float> floatJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getFloat(1));
    }

    @DefaultComponent
    default JdbcRowMapper<String> stringJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getString(1));
    }

    @DefaultComponent
    default JdbcRowMapper<byte[]> byteArrayJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getBytes(1));
    }

    @DefaultComponent
    default JdbcRowMapper<BigDecimal> bigDecimalJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, BigDecimal.class));
    }

    @DefaultComponent
    default JdbcRowMapper<UUID> uuidJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, UUID.class));
    }

    @DefaultComponent
    default JdbcRowMapper<LocalDate> localDateJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, LocalDate.class));
    }

    @DefaultComponent
    default JdbcRowMapper<LocalTime> localTimeJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, LocalTime.class));
    }

    @DefaultComponent
    default JdbcRowMapper<LocalDateTime> localDateTimeJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, LocalDateTime.class));
    }

    @DefaultComponent
    default JdbcRowMapper<OffsetTime> offsetTimeJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, OffsetTime.class));
    }

    @DefaultComponent
    default JdbcRowMapper<OffsetDateTime> offsetDateTimeJdbcRowMapper() {
        return rs -> nullIfWasNull(rs, rs.getObject(1, OffsetDateTime.class));
    }

    // Parameter Mappers
    @DefaultComponent
    default JdbcParameterColumnMapper<Boolean> booleanJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.BOOLEAN);
            } else {
                stmt.setBoolean(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Short> shortJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.SMALLINT);
            } else {
                stmt.setShort(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Byte> byteJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.TINYINT);
            } else {
                stmt.setByte(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Integer> integerJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.INTEGER);
            } else {
                stmt.setInt(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Long> longJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.BIGINT);
            } else {
                stmt.setLong(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Double> doubleJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.DOUBLE);
            } else {
                stmt.setDouble(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<Float> floatJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.FLOAT);
            } else {
                stmt.setFloat(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<String> stringJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.VARCHAR);
            } else {
                stmt.setString(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<byte[]> byteArrayJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.VARBINARY);
            } else {
                stmt.setBytes(index, o);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<BigDecimal> bigDecimalJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.NUMERIC);
            } else {
                stmt.setObject(index, o, Types.NUMERIC);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<UUID> uuidJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.OTHER);
            } else {
                stmt.setObject(index, o, Types.OTHER);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<LocalDate> localDateJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.DATE);
            } else {
                stmt.setObject(index, o, Types.DATE);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<LocalTime> localTimeJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.TIME);
            } else {
                stmt.setObject(index, o, Types.TIME);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<LocalDateTime> LocalDateTimeJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.TIMESTAMP);
            } else {
                stmt.setObject(index, o, Types.TIMESTAMP);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<OffsetTime> offsetTimeJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.TIME_WITH_TIMEZONE);
            } else {
                stmt.setObject(index, o, Types.TIME_WITH_TIMEZONE);
            }
        };
    }

    @DefaultComponent
    default JdbcParameterColumnMapper<OffsetDateTime> offsetDateTimeJdbcParameterColumnMapper() {
        return (stmt, index, o) -> {
            if (o == null) {
                stmt.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
            } else {
                stmt.setObject(index, o, Types.TIMESTAMP_WITH_TIMEZONE);
            }
        };
    }

    // Result Mappers
    @DefaultComponent
    default JdbcResultColumnMapper<Boolean> booleanJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getBoolean(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Short> shortJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getShort(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Byte> byteJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getByte(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Integer> integerJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getInt(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Long> longJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getLong(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Double> doubleJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getDouble(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<Float> floatJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getFloat(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<String> stringJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getString(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<byte[]> byteArrayJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getBytes(index));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<BigDecimal> bigDecimalJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, BigDecimal.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<UUID> uuidJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, UUID.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<LocalDate> localDateJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, LocalDate.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<LocalTime> localTimeJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, LocalTime.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<LocalDateTime> localDateTimeJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, LocalDateTime.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<OffsetTime> offsetTimeJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, OffsetTime.class));
    }

    @DefaultComponent
    default JdbcResultColumnMapper<OffsetDateTime> offsetDateTimeJdbcResultColumnMapper() {
        return (row, index) -> nullIfWasNull(row, row.getObject(index, OffsetDateTime.class));
    }

    private static <T> @Nullable T nullIfWasNull(ResultSet resultSet, T value) throws SQLException {
        return resultSet.wasNull() ? null : value;
    }
}
