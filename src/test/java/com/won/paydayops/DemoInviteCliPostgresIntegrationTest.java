package com.won.paydayops;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.DemoInviteConfig;
import com.won.payday.member.service.DemoInviteCredential.Kind;
import com.won.payday.member.service.DemoInviteLedger;
import com.won.payday.support.ReviewDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** #194 합성 계정 + 실제 CLI 로직. 승인된 격리 PG17만 읽고 운영 자격은 만들지 않는다. */
@EnabledOnOs(OS.LINUX)
@EnabledIfEnvironmentVariable(named = "PAYDAY_DEMO_INVITE_INTEGRATION_TEST", matches = "true")
class DemoInviteCliPostgresIntegrationTest {
    @TempDir Path temp;

    @Test
    void approvedCliIssueReissueRevokeAndRejectUnsafeTargets() throws Exception {
        String url = ReviewDatabase.url();
        String username = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, username, password));
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        var owners = jdbc.queryForList("SELECT id FROM public.users WHERE login_id ~ '^D194TESTA[1-6]$' ORDER BY login_id", Long.class);
        assertEquals(6, owners.size());
        long owner = owners.getFirst();
        long before = jdbc.queryForObject("SELECT count(*) FROM public.users", Long.class);
        long connections = jdbc.queryForObject("SELECT count(*) FROM public.finance_connection", Long.class);
        var privateMode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
        Path ledgerDir = Files.createDirectory(temp.resolve("ledger"), privateMode).toRealPath();
        Path outputDir = Files.createDirectory(temp.resolve("output"), privateMode).toRealPath();
        var path = ledgerDir.resolve("invite.ledger");
        Instant now = Instant.now();
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        byte[] key = new byte[32]; new SecureRandom().nextBytes(key);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(key);
        String event = UUID.randomUUID().toString();
        String origin = "https://demo.example.invalid";
        var env = new HashMap<String,String>();
        env.put("APP_DEMO_INVITE_PATH", path.toString());
        env.put("APP_DEMO_INVITE_EVENT", event);
        env.put("APP_DEMO_INVITE_KEY", secret);
        env.put("APP_DEMO_INVITE_ORIGIN", origin);
        env.put("APP_DEMO_INVITE_STARTS_AT", now.minusSeconds(30).toString());
        env.put("APP_DEMO_INVITE_ENDS_AT", now.plusSeconds(3600).toString());
        env.put("APP_DEMO_INVITE_GLOBAL_LIMIT", "100");
        env.put("APP_DEMO_INVITE_PEER_LIMIT", "100");
        env.put("APP_DEMO_INVITE_OWNER_LIMIT", "20");
        env.put("APP_DEMO_INVITE_ALLOWED_OWNERS", owners.stream().map(String::valueOf).collect(Collectors.joining(",")));
        action(env, path, event, "INIT");
        assertThrows(IllegalArgumentException.class, () -> DemoInviteCli.run(env, clock));
        assertFalse(Files.exists(path));
        env.put("APP_DEMO_INVITE_ACCESS_CONTROLS_APPROVED", "true");
        DemoInviteCli.run(env, clock);
        assertThrows(BusinessException.class, () -> DemoInviteCli.run(env, clock));

        var config = DemoInviteConfig.parse(path.toString(), event, secret, origin,
                now.minusSeconds(30).toString(), now.plusSeconds(3600).toString(),
                100, 100, 20, env.get("APP_DEMO_INVITE_ALLOWED_OWNERS"));
        var ledger = new DemoInviteLedger(config, clock);
        env.put("PAYDAY_DEMO_DB_URL", url);
        env.put("PAYDAY_DEMO_DB_NAME", "payday_seed_review");
        env.put("PAYDAY_DEMO_DB_USERNAME", username);
        env.put("PAYDAY_DEMO_DB_PASSWORD", password);
        env.put("PAYDAY_DEMO_INVITE_OWNER", Long.toString(owner));
        env.put("PAYDAY_DEMO_INVITE_LOGIN_ID", "D194TESTA1");
        env.put("PAYDAY_DEMO_INVITE_TTL_SECONDS", "300");
        action(env, path, event, "ISSUE");
        Path output = outputDir.resolve("first.txt");
        target(env, url, owner, "D194TESTA1", "BOTH", output);
        env.put("PAYDAY_DEMO_INVITE_TARGET_CONFIRM", "incorrect");
        assertThrows(IllegalArgumentException.class, () -> DemoInviteCli.run(env, clock));
        assertFalse(Files.exists(output));
        target(env, url, owner, "D194TESTA2", "BOTH", output);
        assertThrows(IllegalArgumentException.class, () -> DemoInviteCli.run(env, clock));
        assertFalse(Files.exists(output));
        target(env, url, owner, "D194TESTA1", "BOTH", output);
        DemoInviteCli.run(env, clock);
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(output));
        var lines = Files.readAllLines(output);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith("QR=" + origin + "/judge#invite="));
        assertTrue(lines.get(1).startsWith("PC_CODE="));
        String qr = lines.get(0).substring(("QR=" + origin + "/judge#invite=").length());
        String pc = lines.get(1).substring("PC_CODE=".length());
        byte[] unchanged = Files.readAllBytes(path);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> DemoInviteCli.run(env, clock));
        assertTrue(java.security.MessageDigest.isEqual(unchanged, Files.readAllBytes(path)));
        UUID mobile = session(ledger, Kind.QR, qr);
        UUID desktop = session(ledger, Kind.PC_CODE, pc);
        assertTrue(ledger.sessionActive(owner, mobile));
        assertTrue(ledger.sessionActive(owner, desktop));

        Path next = outputDir.resolve("next.txt");
        target(env, url, owner, "D194TESTA1", "QR", next);
        DemoInviteCli.run(env, clock);
        assertFalse(ledger.sessionActive(owner, mobile));
        assertTrue(ledger.sessionActive(owner, desktop));
        String nextQr = Files.readString(next).strip().substring(("QR=" + origin + "/judge#invite=").length());
        UUID renewed = session(ledger, Kind.QR, nextQr);
        action(env, path, event, "REVOKE");
        env.put("PAYDAY_DEMO_INVITE_KIND", "PC_CODE");
        env.put("PAYDAY_DEMO_INVITE_TARGET_CONFIRM", owner + "|PC_CODE");
        DemoInviteCli.run(env, clock);
        assertFalse(ledger.sessionActive(owner, desktop));
        assertTrue(ledger.sessionActive(owner, renewed));
        action(env, path, event, "REVOKE_ALL");
        DemoInviteCli.run(env, clock);
        assertFalse(ledger.sessionActive(owner, renewed));
        action(env, path, event, "ISSUE");
        Path closedOutput = outputDir.resolve("closed.txt");
        target(env, url, owner, "D194TESTA1", "QR", closedOutput);
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class, () -> DemoInviteCli.run(env, clock)).getErrorCode());
        // 실패 후 원문 출력 유실/부분 쓰기와 구분할 수 없으므로 기존 출력 경로를 자동 재사용하지 않는다.
        assertTrue(Files.isRegularFile(closedOutput));
        assertEquals(0L, Files.size(closedOutput));
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> DemoInviteCli.run(env, clock));
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM public.users", Long.class));
        assertEquals(connections, jdbc.queryForObject("SELECT count(*) FROM public.finance_connection", Long.class));
    }

    private static UUID session(DemoInviteLedger ledger, Kind kind, String raw) {
        var login = ledger.exchange(kind, raw, "127.0.0.1", entry ->
                new LoginData(entry.id().toString(), "Bearer", 3600, new LoginData.User("user_" + entry.owner(), "synthetic")));
        return UUID.fromString(login.accessToken());
    }

    private static void action(Map<String,String> env, Path path, String event, String action) {
        env.put("PAYDAY_DEMO_INVITE_ACTION", action);
        env.put("PAYDAY_DEMO_INVITE_CONFIRM", path + "|" + event + "|" + action);
    }

    private static void target(Map<String,String> env, String url, long owner, String login, String kind, Path output) {
        env.put("PAYDAY_DEMO_INVITE_LOGIN_ID", login);
        env.put("PAYDAY_DEMO_INVITE_KIND", kind);
        env.put("PAYDAY_DEMO_INVITE_OUTPUT", output.toString());
        env.put("PAYDAY_DEMO_INVITE_TARGET_CONFIRM", url + "|" + owner + "|" + login + "|" + kind + "|300|" + output);
    }
}
