package io.koraframework.database.annotation.processor.jdbc.type;

import com.palantir.javapoet.ClassName;

public class JdbcTypes {
    public static final ClassName CONNECTION = ClassName.get("java.sql", "Connection");
    public static final ClassName CONNECTION_FACTORY = ClassName.get("io.koraframework.database.jdbc", "JdbcExecutor");
    public static final ClassName JDBC_REPOSITORY = ClassName.get("io.koraframework.database.jdbc", "JdbcRepository");

    public static final String RESULT_PACKAGE = "io.koraframework.database.jdbc.mapper.result";
    public static final ClassName JDBC_DATABASE = ClassName.get("io.koraframework.database.jdbc", "JdbcDataSource");
    public static final ClassName RESULT_SET_MAPPER = ClassName.get(RESULT_PACKAGE, "JdbcResultSetMapper");
    public static final ClassName ROW_MAPPER = ClassName.get(RESULT_PACKAGE, "JdbcRowMapper");
    public static final ClassName RESULT_COLUMN_MAPPER = ClassName.get(RESULT_PACKAGE, "JdbcResultColumnMapper");

    public static final String PARAMETER_PACKAGE = "io.koraframework.database.jdbc.mapper.parameter";
    public static final ClassName PARAMETER_COLUMN_MAPPER = ClassName.get(PARAMETER_PACKAGE, "JdbcParameterColumnMapper");

    public static final ClassName JDBC_ENTITY = ClassName.get("io.koraframework.database.jdbc.annotation", "EntityJdbc");
}
