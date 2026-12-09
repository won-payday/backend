package com.won.paydayops;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.member.service.DemoInviteConfig;
import com.won.payday.member.service.DemoInviteCredential.Kind;
import com.won.payday.member.service.DemoInviteLedger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** #196 승인된 운영자 전용. 웹 경로/AI/DDL/DB 쓰기 없음. 원문은 비공개 출력 파일로만 전달. */
public final class DemoInviteCli {
    private static final Pattern URL = Pattern.compile(
            "jdbc:postgresql://(?:127\\.0\\.0\\.1|localhost):([0-9]{1,5})/([a-z][a-z0-9_]{0,62})");

    private DemoInviteCli() {}

    public static void main(String[] args) {
        if (args.length != 0 || !"logback-demo-accounts.xml".equals(System.getProperty("logback.configurationFile"))) {
            System.err.println("DEMO_INVITE_CONFIG_REQUIRED: use manageDemoInvites");
            System.exit(2);
            return;
        }
        try {
            run(System.getenv(), Clock.systemUTC());
            System.out.println("DEMO_INVITE_OPERATION_COMMITTED");
        } catch (BusinessException rejected) {
            System.err.println("DEMO_INVITE_OPERATION_REJECTED code=" + rejected.getErrorCode().name());
            System.exit(1);
        } catch (Exception failed) {
            // 원문/계정/접속정보/예외 메시지/해시를 출력하지 않는다.
            System.err.println("DEMO_INVITE_OPERATION_FAILED: verify state before retry or reissue");
            System.exit(1);
        }
    }

    static void run(Map<String, String> env, Clock clock) throws Exception {
        var config = DemoInviteConfig.parse(required(env,"APP_DEMO_INVITE_PATH"), required(env,"APP_DEMO_INVITE_EVENT"),
                required(env,"APP_DEMO_INVITE_KEY"), required(env,"APP_DEMO_INVITE_ORIGIN"),
                required(env,"APP_DEMO_INVITE_STARTS_AT"), required(env,"APP_DEMO_INVITE_ENDS_AT"),
                Integer.parseInt(required(env,"APP_DEMO_INVITE_GLOBAL_LIMIT")),
                Integer.parseInt(required(env,"APP_DEMO_INVITE_PEER_LIMIT")),
                Integer.parseInt(required(env,"APP_DEMO_INVITE_OWNER_LIMIT")),
                required(env,"APP_DEMO_INVITE_ALLOWED_OWNERS"));
        String action = required(env, "PAYDAY_DEMO_INVITE_ACTION");
        confirm(env,"PAYDAY_DEMO_INVITE_CONFIRM", config.path() + "|" + config.event() + "|" + action);
        var ledger = new DemoInviteLedger(config, clock);
        switch (action) {
            case "INIT" -> { requireApproval(env); ledger.initialize(); }
            case "ISSUE" -> { requireApproval(env); issue(env, config, ledger); }
            case "REVOKE" -> {
                long owner = Long.parseLong(required(env, "PAYDAY_DEMO_INVITE_OWNER"));
                String kind = required(env, "PAYDAY_DEMO_INVITE_KIND");
                confirm(env,"PAYDAY_DEMO_INVITE_TARGET_CONFIRM", owner + "|" + kind);
                ledger.revoke(owner, kinds(kind));
            }
            case "REVOKE_ALL" -> ledger.revokeAll();
            default -> throw invalid();
        }
    }

    private static void issue(Map<String, String> env, DemoInviteConfig config, DemoInviteLedger ledger) throws Exception {
        long owner = Long.parseLong(required(env, "PAYDAY_DEMO_INVITE_OWNER"));
        String login = required(env, "PAYDAY_DEMO_INVITE_LOGIN_ID");
        String kind = required(env, "PAYDAY_DEMO_INVITE_KIND");
        long ttl = Long.parseLong(required(env, "PAYDAY_DEMO_INVITE_TTL_SECONDS"));
        Path output = Path.of(required(env, "PAYDAY_DEMO_INVITE_OUTPUT"));
        String url = required(env, "PAYDAY_DEMO_DB_URL");
        String database = required(env, "PAYDAY_DEMO_DB_NAME");
        var matcher = URL.matcher(url);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) < 1
                || Integer.parseInt(matcher.group(1)) > 65535 || !database.equals(matcher.group(2))
                || !config.owners().contains(owner) || !login.matches("D194[A-Z0-9]{5}[1-6]")
                || !output.isAbsolute() || !output.normalize().equals(output)
                || output.getParent() == null || output.startsWith(config.path().getParent())) throw invalid();
        confirm(env, "PAYDAY_DEMO_INVITE_TARGET_CONFIRM",
                url + "|" + owner + "|" + login + "|" + kind + "|" + ttl + "|" + output);
        Set<Kind> requested = kinds(kind);
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url,
                required(env, "PAYDAY_DEMO_DB_USERNAME"), required(env, "PAYDAY_DEMO_DB_PASSWORD")));
        jdbc.setQueryTimeout(5);
        if (!database.equals(jdbc.queryForObject("SELECT current_database()", String.class))
                || !Integer.valueOf(17).equals(jdbc.queryForObject(
                        "SELECT current_setting('server_version_num')::int / 10000", Integer.class))) throw invalid();
        // #194 생성 후 승인된 배정표와 정확히 같은 owner/login + 독립 금융 원천을 대조한다.
        // 예약 ID만으로 생성 provenance를 증명할 수 없으므로 운영자가 배정표를 먼저 검증해야 한다.
        List<String> hashes = jdbc.query("""
                SELECT u.password_hash FROM public.users u
                WHERE u.id=? AND u.login_id=?
                  AND EXISTS (SELECT 1 FROM public.bank_account a WHERE a.user_id=u.id
                              AND a.source_account_key ~ ('^SG' || u.id::text || '-P0[1-5]-B001$'))
                """, (rs,n) -> rs.getString(1), owner, login);
        if (hashes.size() != 1) throw invalid();
        DemoInviteLedger.requirePrivateDirectory(output.getParent());
        // 먼저 비공개 신규 파일을 확보한다. 기존 파일 덮어쓰기나 실제 자격 stdout 출력 금지.
        // 장부 커밋 이후 출력 실패/응답 유실이면 해당 종류를 명시적으로 폐기·재발급한다.
        try (var file = FileChannel.open(output, Set.of(StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
            var issued = ledger.issue(owner, requested, ttl, login, hashes.getFirst());
            var contents = new StringBuilder();
            for (var credential : issued) {
                contents.append(credential.kind().name()).append('=');
                if (credential.kind() == Kind.QR) contents.append(config.origin()).append("/judge#invite=");
                contents.append(credential.credential()).append('\n');
            }
            ByteBuffer bytes = ByteBuffer.wrap(contents.toString().getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) if (file.write(bytes) <= 0) throw invalid();
            file.force(true);
        }
        try (var directory = FileChannel.open(output.getParent(), StandardOpenOption.READ)) { directory.force(true); }
    }

    private static Set<Kind> kinds(String value) {
        return "BOTH".equals(value) ? Set.of(Kind.QR, Kind.PC_CODE) : Set.of(Kind.valueOf(value));
    }

    private static void requireApproval(Map<String, String> env) {
        if (!"true".equals(env.get("APP_DEMO_INVITE_ACCESS_CONTROLS_APPROVED"))) throw invalid();
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }

    private static void confirm(Map<String, String> env, String name, String expected) {
        if (!expected.equals(required(env, name))) throw invalid();
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("초대 운영 확인값 불일치"); }
}
