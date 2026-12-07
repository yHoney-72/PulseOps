package com.pulseops.brainservice.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.boot.context.event.ApplicationReadyEvent;

@Component
public class PostgresTextColumnMigration {

    private static final Logger log = LoggerFactory.getLogger(PostgresTextColumnMigration.class);
    private static final String COLUMNS_QUERY = """
            SELECT table_schema, table_name, column_name
            FROM information_schema.columns
            WHERE table_schema = current_schema()
              AND data_type = 'character varying'
              AND (
                    character_maximum_length = 4000
                    OR (table_name, column_name) IN (
                        ('registered_services', 'health_url'),
                        ('registered_services', 'logs_url'),
                        ('registered_services', 'restart_command'),
                        ('registered_services', 'restart_webhook_url'),
                        ('registered_services', 'working_dir'),
                        ('registered_services', 'launch_command'),
                        ('registered_service_instances', 'health_url'),
                        ('registered_service_instances', 'logs_url'),
                        ('registered_service_instances', 'restart_command'),
                        ('registered_service_instances', 'restart_webhook_url'),
                        ('registered_service_instances', 'working_dir'),
                        ('registered_service_instances', 'launch_command')
                    )
                  )
            """;

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public PostgresTextColumnMigration(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void upgradeLegacyTextColumns() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            if (!"PostgreSQL".equalsIgnoreCase(metadata.getDatabaseProductName())) {
                return;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not inspect database before text-column migration",
                    exception);
        }

        List<Column> columns = jdbcTemplate.query(COLUMNS_QUERY, (resultSet, rowNumber) ->
                new Column(resultSet.getString("table_schema"),
                        resultSet.getString("table_name"),
                        resultSet.getString("column_name")));
        List<String> altered = new ArrayList<>();
        for (Column column : columns) {
            String statement = "ALTER TABLE " + quoteIdentifier(column.schema())
                    + "." + quoteIdentifier(column.table())
                    + " ALTER COLUMN " + quoteIdentifier(column.name()) + " TYPE TEXT";
            jdbcTemplate.execute(statement);
            altered.add(column.table() + "." + column.name());
        }
        if (!altered.isEmpty()) {
            log.info("Upgraded legacy PostgreSQL text columns: {}", String.join(", ", altered));
        }
    }

    private String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private record Column(String schema, String table, String name) {
    }
}
