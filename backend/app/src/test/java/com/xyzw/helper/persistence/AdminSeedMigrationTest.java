package com.xyzw.helper.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 在全新 PostgreSQL 上验证默认管理员迁移及手工重复导入，不连接开发数据库。 */
@Testcontainers
class AdminSeedMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void freshMigrationSeedsAdminAndRepeatedImportPreservesAccountChanges() {
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(dataSource).load();
        assertEquals(7, flyway.migrate().migrationsExecuted);

        var jdbc = new JdbcTemplate(dataSource);
        var encoder = new BCryptPasswordEncoder(10);
        UUID userId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", UUID.class);
        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM users WHERE username = 'admin'", String.class);
        assertNotNull(userId);
        assertNotEquals("Admin123456", passwordHash);
        assertTrue(encoder.matches("Admin123456", passwordHash));
        assertFalse(encoder.matches("incorrect-password", passwordHash));
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM users WHERE id = ?", String.class, userId));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT auth_version FROM users WHERE id = ?", Long.class, userId));
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), jdbc.queryForList("""
                SELECT r.name FROM user_user_roles ur JOIN user_roles r ON r.id = ur.role_id
                WHERE ur.user_id = ? ORDER BY r.name
                """, String.class, userId));
        assertEquals(0, flyway.migrate().migrationsExecuted);

        var importer = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V3__seed_admin.sql"));
        importer.execute(dataSource);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM user_user_roles", Integer.class));
        assertEquals(userId, jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", UUID.class));

        String changedHash = encoder.encode("changed-password-456");
        jdbc.update("""
                UPDATE users SET password_hash = ?, display_name = 'custom admin',
                    status = 'DISABLED', auth_version = 7 WHERE id = ?
                """, changedHash, userId);
        importer.execute(dataSource);
        assertEquals(changedHash, jdbc.queryForObject(
                "SELECT password_hash FROM users WHERE id = ?", String.class, userId));
        assertEquals("custom admin", jdbc.queryForObject(
                "SELECT display_name FROM users WHERE id = ?", String.class, userId));
        assertEquals("DISABLED", jdbc.queryForObject(
                "SELECT status FROM users WHERE id = ?", String.class, userId));
        assertEquals(7L, jdbc.queryForObject(
                "SELECT auth_version FROM users WHERE id = ?", Long.class, userId));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM user_user_roles", Integer.class));
    }
}
