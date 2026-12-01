package com.won.payday.global.domain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

/** 참고 DDL을 먼저 실행하지 않고 Hibernate가 직접 생성한 PostgreSQL을 확인한다. */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=update",
    "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error=true",
    "spring.sql.init.mode=never",
    "spring.ai.model.chat=none"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_JPA_CREATE_TEST", matches = "true")
class HibernateSchemaCreationTest {
    @DynamicPropertySource
    static void emptyLocalDatabase(DynamicPropertyRegistry registry) throws Exception {
        String url = System.getenv("PAYDAY_JPA_TEST_DB_URL");
        if (!"jdbc:postgresql://localhost:5432/payday_seed_review".equals(url)
                && !"jdbc:postgresql://127.0.0.1:5432/payday_seed_review".equals(url)) {
            throw new IllegalStateException("격리된 로컬 payday_seed_review만 허용");
        }
        String user = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if (user == null || password == null) throw new IllegalStateException("검증 DB 계정 필요");
        // Hibernate 기동 전, 이미 사용 중인 DB는 거부한다.
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT current_database(), (SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE')")) {
            if (!rs.next() || !"payday_seed_review".equals(rs.getString(1)) || rs.getLong(2) != 0) {
                throw new IllegalStateException("빈 격리 검증 DB만 허용");
            }
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
    }

    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("Hibernate update가 빈 PostgreSQL에 39개 테이블·641개 컬럼 및 DB 기본값을 생성한다")
    void createsReferenceColumnsAndDefaults() throws Exception {
        String ddl = Files.readString(Path.of("docs/erd/v2.1/schema.sql"));
        Map<String, Map<String,Object>> actual = new HashMap<>();
        for (var row : jdbc.queryForList("""
            SELECT table_name, column_name, data_type, is_nullable, column_default,
                   character_maximum_length, numeric_precision, numeric_scale, is_identity
            FROM information_schema.columns WHERE table_schema='public'
            """)) {
            actual.put(row.get("table_name") + "." + row.get("column_name"), row);
        }
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+) \\(([\\s\\S]*?)\\n\\);").matcher(ddl);
        Set<String> keys = new HashSet<>();
        Set<String> tableNames = new HashSet<>();
        int defaults = 0;
        while (tables.find()) {
            String table = tables.group(1);
            tableNames.add(table);
            for (String line : tables.group(2).strip().split("\\R")) {
                String[] parts = line.strip().replaceFirst(",$", "").split(" ", 2);
                String key = table + "." + parts[0], definition = parts[1];
                assertTrue(keys.add(key), key);
                var row = actual.get(key);
                assertNotNull(row, key);
                boolean required = definition.contains("NOT NULL") || definition.contains("PRIMARY KEY");
                assertEquals(required ? "NO" : "YES", row.get("is_nullable"), key);
                String type = definition.split("[ (]", 2)[0];
                assertEquals(switch (type) {
                    case "BIGINT" -> "bigint";
                    case "INTEGER" -> "integer";
                    case "SMALLINT" -> "smallint";
                    case "BOOLEAN" -> "boolean";
                    case "NUMERIC" -> "numeric";
                    case "DATE" -> "date";
                    case "TIMESTAMPTZ" -> "timestamp with time zone";
                    case "VARCHAR" -> "character varying";
                    case "CHAR" -> "character";
                    case "UUID" -> "uuid";
                    case "JSONB" -> "jsonb";
                    case "TEXT" -> "text";
                    default -> throw new IllegalArgumentException("미지원 타입: " + type);
                }, row.get("data_type"), key);
                Matcher width = Pattern.compile("^(?:VARCHAR|CHAR)\\((\\d+)\\)").matcher(definition);
                if (width.find()) assertEquals(Integer.parseInt(width.group(1)), row.get("character_maximum_length"), key);
                Matcher numeric = Pattern.compile("^NUMERIC\\((\\d+),(\\d+)\\)").matcher(definition);
                if (numeric.find()) {
                    assertEquals(Integer.parseInt(numeric.group(1)), row.get("numeric_precision"), key);
                    assertEquals(Integer.parseInt(numeric.group(2)), row.get("numeric_scale"), key);
                }
                if (definition.contains("IDENTITY")) assertEquals("YES", row.get("is_identity"), key);
                else if (definition.contains(" DEFAULT ")) {
                    String expected = definition.substring(definition.indexOf(" DEFAULT ") + 9);
                    String value = Objects.toString(row.get("column_default"), "");
                    if ("'OUT'".equals(expected)) assertTrue(value.startsWith("'OUT'::") || value.equals("'OUT'"), key);
                    else if ("CURRENT_TIMESTAMP".equals(expected)) assertTrue(value.equalsIgnoreCase(expected) || value.equalsIgnoreCase("now()"), key);
                    else assertEquals(expected, value.replaceAll("::(?:bigint|integer|smallint)", ""), key);
                    defaults++;
                }
            }
        }
        assertEquals(39, tableNames.size());
        assertEquals(641, keys.size());
        assertEquals(keys, actual.keySet());
        assertEquals(8, defaults);
        // PK와 단일 FK 매핑은 실제 생성 결과로도 점검한다.
        assertEquals(39L, jdbc.queryForObject("""
            SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid
            JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='public' AND c.contype='p'
            """, Long.class));
        assertEquals(114L, jdbc.queryForObject("""
            SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid
            JOIN pg_namespace n ON n.oid=t.relnamespace
            WHERE n.nspname='public' AND c.contype='f' AND cardinality(c.conkey)=1 AND c.convalidated
            """, Long.class));
    }
}
