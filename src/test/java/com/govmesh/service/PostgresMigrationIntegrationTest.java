package com.govmesh.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgresMigrationIntegrationTest {
    @Test
    @EnabledIfEnvironmentVariable(named="GOVMESH_POSTGRES_TEST_URL",matches=".+")
    void allMigrationsApplyToAnIsolatedPostgresSchema() throws Exception {
        String url=System.getenv("GOVMESH_POSTGRES_TEST_URL");
        String user=System.getenv("GOVMESH_POSTGRES_TEST_USER");
        String password=System.getenv("GOVMESH_POSTGRES_TEST_PASSWORD");
        String schema="govmesh_it_"+UUID.randomUUID().toString().replace("-","");

        try {
            Flyway.configure()
                    .dataSource(url,user,password)
                    .schemas(schema)
                    .defaultSchema(schema)
                    .cleanDisabled(true)
                    .load()
                    .migrate();

            try(var connection=DriverManager.getConnection(url,user,password);
                var statement=connection.prepareStatement("select version from \""+schema+"\".flyway_schema_history where success=true order by installed_rank desc limit 1")){
                try(var result=statement.executeQuery()){
                    assertTrue(result.next(),"Flyway must record a successful migration");
                    assertEquals("6",result.getString(1),"Latest PostgreSQL migration should be V6");
                }
            }
        } finally {
            try(var connection=DriverManager.getConnection(url,user,password);
                var statement=connection.createStatement()){
                statement.execute("DROP SCHEMA IF EXISTS \""+schema+"\" CASCADE");
            }
        }
    }
}
