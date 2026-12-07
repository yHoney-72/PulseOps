package com.pulseops.brainservice.config;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PostgresTextColumnMigrationTest {

    @Test
    void altersLegacyFourThousandCharacterColumnsOnlyForPostgres() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");

        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(1);
            ResultSet resultSet = mock(ResultSet.class);
            when(resultSet.getString("table_schema")).thenReturn("public");
            when(resultSet.getString("table_name")).thenReturn("registered_services");
            when(resultSet.getString("column_name")).thenReturn("launch_command");
            return java.util.List.of(mapper.mapRow(resultSet, 0));
        });

        new PostgresTextColumnMigration(dataSource, jdbcTemplate).upgradeLegacyTextColumns();

        verify(jdbcTemplate).execute(
                "ALTER TABLE \"public\".\"registered_services\" "
                        + "ALTER COLUMN \"launch_command\" TYPE TEXT");
    }

    @Test
    void doesNotRunPostgresMigrationAgainstOtherDatabases() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("H2");

        new PostgresTextColumnMigration(dataSource, jdbcTemplate).upgradeLegacyTextColumns();

        verify(jdbcTemplate, org.mockito.Mockito.never()).query(
                anyString(), any(RowMapper.class));
        verify(jdbcTemplate, org.mockito.Mockito.never()).execute(anyString());
    }
}
