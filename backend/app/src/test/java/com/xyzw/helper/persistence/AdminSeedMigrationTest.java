package com.xyzw.helper.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 在全新 PostgreSQL 上验证 Flyway 迁移环境隔离（R1/R4）及默认管理员种子重复导入幂等。 */
@Testcontainers
class AdminSeedMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void defaultMigrationLocationDoesNotSeedAdminForProdSafety() {
        var dataSource = freshSchemaDataSource("prod_only");
        var flyway = Flyway.configure()
                .dataSource(dataSource)
                .schemas("prod_only")
                .locations("classpath:db/migration")
                .load();
        // V1、V2、V4、V5、V6、V7、V8、V9（不含 db/seed-local/V3）
        assertEquals(8, flyway.migrate().migrationsExecuted);

        var jdbc = new JdbcTemplate(dataSource);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM prod_only.users", Integer.class),
                "默认/prod 迁移路径不得自动创建任何管理员账号");
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM prod_only.flyway_schema_history WHERE version = '3'", Integer.class),
                "prod 历史表不得包含本地种子迁移 V3");
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    @Test
    void localAndTestLocationsSeedAdminAndRepeatedImportPreservesAccountChanges() {
        var dataSource = freshSchemaDataSource("local_seed");
        var flyway = Flyway.configure()
                .dataSource(dataSource)
                .schemas("local_seed")
                .locations("classpath:db/migration", "classpath:db/seed-local")
                .load();
        // V1~V9 共 9 个迁移（其中 V3 来自 classpath:db/seed-local）
        assertEquals(9, flyway.migrate().migrationsExecuted);

        var jdbc = new JdbcTemplate(dataSource);
        var encoder = new BCryptPasswordEncoder(10);
        assertEquals(-946188585, jdbc.queryForObject(
                "SELECT checksum FROM local_seed.flyway_schema_history WHERE version = '3'", Integer.class),
                "V3 移出默认路径时内容不得变更，应保留原校验和");
        UUID userId = jdbc.queryForObject("SELECT id FROM local_seed.users WHERE username = 'admin'", UUID.class);
        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM local_seed.users WHERE username = 'admin'", String.class);
        assertNotNull(userId);
        assertNotEquals("Admin123456", passwordHash);
        assertTrue(encoder.matches("Admin123456", passwordHash));
        assertFalse(encoder.matches("incorrect-password", passwordHash));
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM local_seed.users WHERE id = ?", String.class, userId));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT auth_version FROM local_seed.users WHERE id = ?", Long.class, userId));
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), jdbc.queryForList("""
                SELECT r.name FROM local_seed.user_user_roles ur
                JOIN local_seed.user_roles r ON r.id = ur.role_id
                WHERE ur.user_id = ? ORDER BY r.name
                """, String.class, userId));
        assertEquals(0, flyway.migrate().migrationsExecuted);

        var importer = new ResourceDatabasePopulator(new ClassPathResource("db/seed-local/V3__seed_admin.sql"));
        importer.execute(dataSource);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM local_seed.users", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM local_seed.user_user_roles", Integer.class));
        assertEquals(userId, jdbc.queryForObject("SELECT id FROM local_seed.users WHERE username = 'admin'", UUID.class));

        String changedHash = encoder.encode("changed-password-456");
        jdbc.update("""
                UPDATE local_seed.users SET password_hash = ?, display_name = 'custom admin',
                    status = 'DISABLED', auth_version = 7 WHERE id = ?
                """, changedHash, userId);
        importer.execute(dataSource);
        assertEquals(changedHash, jdbc.queryForObject(
                "SELECT password_hash FROM local_seed.users WHERE id = ?", String.class, userId));
        assertEquals("custom admin", jdbc.queryForObject(
                "SELECT display_name FROM local_seed.users WHERE id = ?", String.class, userId));
        assertEquals("DISABLED", jdbc.queryForObject(
                "SELECT status FROM local_seed.users WHERE id = ?", String.class, userId));
        assertEquals(7L, jdbc.queryForObject(
                "SELECT auth_version FROM local_seed.users WHERE id = ?", Long.class, userId));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM local_seed.user_user_roles", Integer.class));
    }

    @Test
    void profileConfigsIsolateSeedLocalFromDefaultAndProd() {
        assertFalse(new ClassPathResource("db/migration/V3__seed_admin.sql").exists(),
                "V3 种子不得留在默认迁移目录 db/migration");
        assertTrue(new ClassPathResource("db/seed-local/V3__seed_admin.sql").exists());

        String defaultLocations = loadYaml("application.yml").getProperty("spring.flyway.locations", "");
        String prodLocations = loadYaml("application-prod.yml").getProperty("spring.flyway.locations", "");
        String localLocations = loadYaml("application-local.yml").getProperty("spring.flyway.locations", "");
        String testLocations = loadYaml("application-test.yml").getProperty("spring.flyway.locations", "");

        assertEquals("classpath:db/migration", defaultLocations);
        assertEquals("classpath:db/migration", prodLocations);
        assertFalse(prodLocations.contains("seed-local"));
        assertTrue(localLocations.contains("classpath:db/seed-local"));
        assertTrue(testLocations.contains("classpath:db/seed-local"));

        Properties prodProps = loadYaml("application-prod.yml");
        assertEquals("${XYZW_PG_PASS:}", prodProps.getProperty("spring.datasource.password"));
        assertEquals("${XYZW_API_DOCS_ENABLED:false}", prodProps.getProperty("springdoc.api-docs.enabled"));
        assertEquals("${XYZW_API_DOCS_ENABLED:false}", prodProps.getProperty("knife4j.enable"));
        assertEquals("true", prodProps.getProperty("knife4j.production"));

        Properties apiProps = loadYaml("application-api.yml");
        assertEquals("false", apiProps.getProperty("xyzw.worker.enabled"));

        Properties workerProps = loadYaml("application-worker.yml");
        assertEquals("false", workerProps.getProperty("spring.flyway.enabled"));
        assertEquals("true", workerProps.getProperty("xyzw.worker.enabled"));
    }

    private static Properties loadYaml(String resource) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(resource));
        Properties props = yaml.getObject();
        assertNotNull(props);
        return props;
    }

    private DriverManagerDataSource freshSchemaDataSource(String schema) {
        var adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(adminDs);
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        jdbc.execute("CREATE SCHEMA " + schema);
        String sep = POSTGRES.getJdbcUrl().contains("?") ? "&" : "?";
        return new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + sep + "currentSchema=" + schema,
                POSTGRES.getUsername(),
                POSTGRES.getPassword());
    }
}
