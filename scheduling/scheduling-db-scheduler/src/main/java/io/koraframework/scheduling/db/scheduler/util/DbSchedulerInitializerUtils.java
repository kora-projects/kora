package io.koraframework.scheduling.db.scheduler.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class DbSchedulerInitializerUtils {

    private static final Logger logger = LoggerFactory.getLogger(DbSchedulerInitializerUtils.class);
    private static final String DEFAULT_TABLE_NAME = "kora_scheduling_db_scheduler_jobs";
    private static final String SCHEMA_LOCATION = "db/kora/scheduling-db-scheduler/schema/";

    private DbSchedulerInitializerUtils() {}

    public static void initializeTable(DataSource dataSource, String tableName) throws SQLException, IOException {
        try (var connection = dataSource.getConnection()) {
            if (tableExists(connection, tableName)) {
                logger.debug("DbScheduler table '{}' already exists", tableName);
                return;
            }

            var database = database(connection);
            var sql = schema(database)
                .replace(DEFAULT_TABLE_NAME + "_", objectNamePrefix(tableName))
                .replace(DEFAULT_TABLE_NAME, tableName);
            logger.info("DbScheduler initializing table '{}' for {}", tableName, database);
            var statements = statements(sql);
            if (!createTable(connection, tableName, statements.getFirst())) {
                logger.debug("DbScheduler table '{}' was created by another instance", tableName);
                return;
            }
            for (var statement : statements.subList(1, statements.size())) {
                execute(connection, statement);
            }
        }
    }

    private static String objectNamePrefix(String tableName) {
        return tableName.substring(tableName.lastIndexOf('.') + 1).replace("\"", "") + "_";
    }

    private static boolean tableExists(Connection connection, String tableName) throws SQLException {
        var autoCommit = connection.getAutoCommit();
        try (var statement = connection.createStatement()) {
            statement.execute("select 1 from " + tableName + " where 1 = 0");
            return true;
        } catch (SQLException e) {
            if (!autoCommit) {
                connection.rollback();
            }
            return false;
        }
    }

    private static String database(Connection connection) throws SQLException {
        var productName = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        var driverName = connection.getMetaData().getDriverName().toLowerCase(Locale.ROOT);
        var name = productName + " " + driverName;
        if (name.contains("postgresql")) {
            return "postgresql";
        }
        if (name.contains("mariadb")) {
            return "mariadb";
        }
        if (name.contains("mysql")) {
            return "mysql";
        }
        if (name.contains("microsoft sql server") || name.contains("sqlserver")) {
            return "mssql";
        }
        if (name.contains("oracle")) {
            return "oracle";
        }
        if (name.contains("hsql")) {
            return "hsql";
        }
        throw new IllegalStateException("Unsupported database for DbScheduler table initialization: " + connection.getMetaData().getDatabaseProductName());
    }

    private static String schema(String database) throws IOException {
        var resource = SCHEMA_LOCATION + database + ".sql";
        try (var is = DbSchedulerInitializerUtils.class.getClassLoader().getResourceAsStream(resource)) {
            if (is == null) {
                throw new IllegalStateException("DbScheduler table initialization schema not found: " + resource);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<String> statements(String sql) {
        return Arrays.stream(sql.split(";"))
            .map(String::strip)
            .filter(statement -> !statement.isEmpty())
            .toList();
    }

    /**
     * @return {@code false} when another instance has created the table since it was checked
     */
    private static boolean createTable(Connection connection, String tableName, String sql) throws SQLException {
        try {
            execute(connection, sql);
            return true;
        } catch (SQLException e) {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
            if (tableExists(connection, tableName)) {
                return false;
            }
            throw e;
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
