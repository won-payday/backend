package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.DemoInviteCredential.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class DemoInviteLedgerTest {
    private static final Instant NOW = Instant.parse("2026-12-08T05:00:00Z");
    private static final String HASH = "$2a$12$" + "a".repeat(53);
    private static final String LOGIN = "D194TESTA1";
    private static final String PEER = "127.0.0.1";
    @TempDir Path temp;

    private DemoInviteConfig config(int total, int peer, int owner) throws Exception {
        Path dir = Files.createDirectory(temp.resolve(UUID.randomUUID().toString()),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toRealPath();
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return new DemoInviteConfig(dir.resolve("invite.ledger"), UUID.randomUUID(),
                Base64.getUrlEncoder().withoutPadding().encodeToString(key), "https://demo.example.invalid",
                NOW.minusSeconds(10).getEpochSecond(), NOW.plusSeconds(7200).getEpochSecond(),
                total, peer, owner, Set.of(1L,2L,3L,4L));
    }

    private LoginData login(DemoInviteLedger.Entry entry) {
        return new LoginData("synthetic-" + entry.id(), "Bearer", 3600,
                new LoginData.User("user_" + entry.owner(), "테스트"));
    }

    private static UUID session(LoginData login) { return UUID.fromString(login.accessToken().substring(10)); }
    private static void code(ErrorCode expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(BusinessException.class, action).getErrorCode());
    }

    @Test
    void independentCredentialsRestartReissueAndEventClosure() throws Exception {
        var config = config(100, 100, 20);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var ledger = new DemoInviteLedger(config, clock);
        ledger.initialize();
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, ledger::initialize);
        var issued = ledger.issue(1, Set.of(Kind.QR, Kind.PC_CODE), 120, LOGIN, HASH);
        String qr = issued.get(0).credential(), pc = issued.get(1).credential();
        String persisted = Files.readString(config.path());
        String payload = new String(Base64.getDecoder().decode(persisted.substring(65)), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(payload.contains(qr));
        assertFalse(payload.contains(pc.replace("-", "")));
        assertFalse(payload.contains(HASH));
        assertFalse(issued.toString().contains(qr));
        var qrSession = session(ledger.exchange(Kind.QR, qr, PEER, this::login));
        var restarted = new DemoInviteLedger(config, clock);
        assertTrue(restarted.sessionActive(1, qrSession));
        assertFalse(restarted.sessionActive(2, qrSession));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> restarted.exchange(Kind.QR, qr, PEER, this::login));
        var pcSession = session(restarted.exchange(Kind.PC_CODE, pc.toLowerCase().replace("-", " "), PEER, this::login));
        assertNotEquals(qrSession, pcSession);
        assertTrue(restarted.sessionActive(1, pcSession));
        var next = restarted.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH).getFirst().credential();
        assertFalse(restarted.sessionActive(1, qrSession));
        assertTrue(restarted.sessionActive(1, pcSession));
        var nextSession = session(restarted.exchange(Kind.QR, next, PEER, this::login));
        restarted.revoke(1, Set.of(Kind.PC_CODE));
        assertFalse(restarted.sessionActive(1, pcSession));
        assertTrue(restarted.sessionActive(1, nextSession));
        restarted.revokeAll();
        assertFalse(restarted.sessionActive(1, nextSession));
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> restarted.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH));
    }

    @Test
    void expiredCredentialRateLimitsAndCorruptionFailClosed() throws Exception {
        var config = config(6, 4, 2);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var ledger = new DemoInviteLedger(config, clock);
        ledger.initialize();
        var qr = ledger.issue(1, Set.of(Kind.QR), 2, LOGIN, HASH).getFirst().credential();
        code(ErrorCode.DEMO_INVITE_INVALID, () -> ledger.exchange(Kind.PC_CODE, qr, PEER, this::login));
        var expired = new DemoInviteLedger(config, Clock.fixed(NOW.plusSeconds(2), ZoneOffset.UTC));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> expired.exchange(Kind.QR, qr, PEER, this::login));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> expired.exchange(Kind.QR, qr, PEER, this::login));
        code(ErrorCode.DEMO_INVITE_RATE_LIMIT, () -> expired.exchange(Kind.QR, qr, "127.0.0.2", this::login));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> expired.exchange(Kind.PC_CODE, "bad", PEER, this::login));
        code(ErrorCode.DEMO_INVITE_RATE_LIMIT, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> expired.exchange(Kind.PC_CODE, "bad", "127.0.0.3", this::login));
        code(ErrorCode.DEMO_INVITE_RATE_LIMIT, () -> expired.exchange(Kind.PC_CODE, "bad", "127.0.0.4", this::login));
        Files.writeString(config.path(), "corrupt");
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> ledger.sessionActive(1, UUID.randomUUID()));
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
    }

    @Test
    void simultaneousExchangeOnlyOneSucceeds() throws Exception {
        var config = config(100, 100, 20);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var first = new DemoInviteLedger(config, clock);
        first.initialize();
        String qr = first.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH).getFirst().credential();
        var gate = new CountDownLatch(1);
        Callable<Boolean> call = () -> {
            gate.await();
            try {
                new DemoInviteLedger(config, clock).exchange(Kind.QR, qr, PEER, this::login);
                return true;
            } catch (BusinessException rejected) {
                assertEquals(ErrorCode.DEMO_INVITE_INVALID, rejected.getErrorCode());
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(call); var b = pool.submit(call); gate.countDown();
            assertNotEquals(a.get(), b.get());
        }
        var closed = new DemoInviteLedger(config, Clock.fixed(NOW.plusSeconds(7200), ZoneOffset.UTC));
        assertFalse(closed.sessionActive(1, UUID.randomUUID()));
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> closed.exchange(Kind.QR, qr, PEER, this::login));
    }

    @Test
    void independentJvmLockWaitAndTimeoutDoNotConsumeCredential() throws Exception {
        var config = config(100, 100, 20);
        var ledger = new DemoInviteLedger(config, Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.initialize();
        String qr = ledger.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH).getFirst().credential();
        byte[] before = Files.readAllBytes(config.path());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Process peer = startPeer(DemoInviteLedger.lockPath(config.path()));
            try {
                assertEquals("LOCKED", pool.submit(() -> peer.inputReader().readLine()).get(10, TimeUnit.SECONDS));
                code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
                assertTrue(java.security.MessageDigest.isEqual(before, Files.readAllBytes(config.path())));
                var entered = new CountDownLatch(1);
                var pending = pool.submit(() -> {
                    entered.countDown();
                    return ledger.exchange(Kind.QR, qr, PEER, this::login);
                });
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                Thread.sleep(100);
                assertFalse(pending.isDone());
                peer.getOutputStream().close();
                assertTrue(peer.waitFor(5, TimeUnit.SECONDS));
                assertEquals(0, peer.exitValue());
                assertTrue(ledger.sessionActive(1, session(pending.get(5, TimeUnit.SECONDS))));
                code(ErrorCode.DEMO_INVITE_INVALID, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
            } finally {
                peer.destroyForcibly();
                peer.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static Process startPeer(Path path) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(DemoInviteLockPeer.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI()).toString();
        return new ProcessBuilder(java, "-cp", classes, DemoInviteLockPeer.class.getName(), path.toString())
                .redirectErrorStream(true).start();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("스냅샷 교체 직전 실패는 이전 정상 장부와 기존 세션을 보존한다")
    void failedPublishBeforeMovePreservesAcknowledgedState() throws Exception {
        var config = config(100, 100, 20);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var ledger = new DemoInviteLedger(config, clock);
        ledger.initialize();
        var issued = ledger.issue(1, Set.of(Kind.QR, Kind.PC_CODE), 120, LOGIN, HASH);
        String qr = issued.get(0).credential(), pc = issued.get(1).credential();
        UUID mobile = session(ledger.exchange(Kind.QR, qr, PEER, this::login));
        Path lockFile = DemoInviteLedger.lockPath(config.path());
        Object lockIdentity = Files.readAttributes(lockFile, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        byte[] before = Files.readAllBytes(config.path());
        var failing = new DemoInviteLedger(config, clock, phase -> {
            if (phase == DemoInviteLedger.WritePhase.BEFORE_MOVE) throw new java.io.IOException("synthetic failure");
        });
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> failing.revoke(1, Set.of(Kind.QR)));
        assertTrue(java.security.MessageDigest.isEqual(before, Files.readAllBytes(config.path())));
        var restarted = new DemoInviteLedger(config, clock);
        assertTrue(restarted.sessionActive(1, mobile));
        code(ErrorCode.DEMO_INVITE_INVALID, () -> restarted.exchange(Kind.QR, qr, PEER, this::login));
        assertTrue(restarted.sessionActive(1, session(restarted.exchange(Kind.PC_CODE, pc, PEER, this::login))));
        assertNotNull(lockIdentity);
        assertEquals(lockIdentity, Files.readAttributes(lockFile, java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(config.path()));
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(lockFile));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("소비 스냅샷 교체 뒤 디렉터리 동기화 실패는 로그인 반환을 금지한다")
    void unknownPublishDoesNotReturnLoginOrReenableUsedCredential() throws Exception {
        var config = config(100, 100, 20);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var ledger = new DemoInviteLedger(config, clock);
        ledger.initialize();
        String qr = ledger.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH).getFirst().credential();
        var publications = new java.util.concurrent.atomic.AtomicInteger();
        var failing = new DemoInviteLedger(config, clock, phase -> {
            if (phase == DemoInviteLedger.WritePhase.AFTER_MOVE && publications.incrementAndGet() == 2)
                throw new java.io.IOException("synthetic directory sync failure");
        });
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> failing.exchange(Kind.QR, qr, PEER, this::login));
        assertEquals(2, publications.get());
        // 프로세스 재생성 시 현재 보이는 완전한 snapshot을 디렉터리 fsync 후 검증.
        // 실제 전원 장애에서 어느 미확정 상태가 남을지는 이 테스트가 보증하지 않는다.
        var restarted = new DemoInviteLedger(config, clock);
        code(ErrorCode.DEMO_INVITE_INVALID, () -> restarted.exchange(Kind.QR, qr, PEER, this::login));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("잠금 파일 손상·소실 및 구형 단일 파일 장부의 자동 승계를 차단한다")
    void missingOrInvalidLockFailsClosedWithoutInitializing() throws Exception {
        var config = config(100, 100, 20);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var ledger = new DemoInviteLedger(config, clock);
        ledger.initialize();
        String qr = ledger.issue(1, Set.of(Kind.QR), 120, LOGIN, HASH).getFirst().credential();
        Path lockFile = DemoInviteLedger.lockPath(config.path());
        Files.writeString(lockFile, "corrupt");
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
        Files.delete(lockFile); // 격리 합성 파일만 삭제하여 소실을 재현한다.
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, () -> ledger.exchange(Kind.QR, qr, PEER, this::login));
        code(ErrorCode.TEMPORARILY_UNAVAILABLE, ledger::initialize);
        assertFalse(Files.exists(lockFile));
    }
}
