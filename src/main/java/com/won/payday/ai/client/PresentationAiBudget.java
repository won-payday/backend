package com.won.payday.ai.client;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.TreeSet;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;

/**
 * 발표 운영 장부. 금융 DB 복원 및 고객 재로그인과 독립적으로 보존한다.
 * 동일 호스트의 모든 WAS가 같은 영속 파일과 OS 잠금을 공유하는 환경만 지원한다.
 * 승인 파일/장부를 앱에서 생성하거나 초기화하지 않는다.
 */
@Slf4j
final class PresentationAiBudget {
    private static final ReentrantLock JVM_LOCK = new ReentrantLock(true);
    private static final long LOCK_WAIT_MILLIS = 1000;
    private static final long LOCK_POLL_MILLIS = 25;
    private static final long MAX_LEDGER_BYTES = 2_000_000;
    private static final String HEADER = "PAYDAY-AI-BUDGET-V1 ";
    private final boolean presentation;
    private final Path directory;
    private final String provider;
    private final String model;
    private final int outputCap;
    private final com.won.payday.member.service.JudgeAccessService judges;
    private final SharedPresentationLedger shared;

    PresentationAiBudget(String mode, String directory, String provider, String model, int outputCap) {
        this(mode, directory, provider, model, outputCap, null, null);
    }

    PresentationAiBudget(String mode, String directory, String provider, String model, int outputCap,
                         com.won.payday.member.service.JudgeAccessService judges, SharedPresentationLedger shared) {
        this.judges = judges;
        this.shared = shared;
        if (!Set.of("off", "presentation").contains(mode))
            throw new IllegalArgumentException("AI 접근 모드 설정 오류");
        this.presentation = "presentation".equals(mode);
        this.directory = directory.isBlank() ? null : Path.of(directory);
        this.provider = provider;
        this.model = model;
        this.outputCap = outputCap;
        if (presentation && (this.directory == null || !this.directory.isAbsolute() || outputCap <= 0))
            throw new IllegalArgumentException("발표 AI 장부 경로 및 출력 상한 설정 필요");
    }

    void admitRequest(long owner) {
        requireMode();
        withLedger((ledger, p) -> {
            State s = ledger.read(p.event);
            authorize(owner, p, s);
            Counts u = s.customer(owner);
            if (!fits(u.requests, 1, p.userRequests) || !fits(s.total.requests, 1, p.totalRequests))
                throw error(ErrorCode.AI_BUDGET_EXHAUSTED);
            ledger.append("R " + owner);
            return null;
        });
    }

    record Attempt(UUID event, long owner, UUID id, long reservedTokens, int outputCap) {}

    Attempt reserve(long owner, String system, String user) {
        requireMode();
        withNonempty(system, user);
        return withLedger((ledger, p) -> {
            State s = ledger.read(p.event);
            authorize(owner, p, s);
            long bytes = (long) system.getBytes(StandardCharsets.UTF_8).length
                    + user.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > p.maxPromptBytes) throw error(ErrorCode.AI_BUDGET_EXHAUSTED);
            Counts u = s.customer(owner), t = s.total;
            if (!fits(u.calls, 1, p.userCalls) || !fits(t.calls, 1, p.totalCalls)
                    || !fits(u.tokens, p.reserveTokens, p.userTokens) || !fits(t.tokens, p.reserveTokens, p.totalTokens)
                    || !fits(u.micros, p.reserveMicros, p.userMicros) || !fits(t.micros, p.reserveMicros, p.totalMicros)
                    || !fits(u.active, 1, p.userConcurrent) || !fits(t.active, 1, p.totalConcurrent))
                throw error(ErrorCode.AI_BUDGET_EXHAUSTED);
            UUID id = UUID.randomUUID();
            // 공급자 전송 전 영속 차감. 실패/취소/재시도에도 절대 환불하지 않는다.
            ledger.append("A " + owner + " " + id + " " + p.reserveTokens + " " + p.reserveMicros);
            log.info("AI_DEMO_ATTEMPT_RESERVED");
            return new Attempt(p.event, owner, id, p.reserveTokens, outputCap);
        });
    }

    void complete(Attempt attempt, LlmResult result) {
        // 정상적으로 반환된 응답만 동시성 슬롯을 해제한다.
        // 예외/시간 초과/프로세스 중단은 공급자 종료를 증명하지 못하므로 슬롯도 보존한다.
        boolean valid = withLedger((ledger, p) -> {
            State s = ledger.read(attempt.event);
            if (!Long.valueOf(attempt.owner).equals(s.active.get(attempt.id)))
                throw new IllegalStateException("호출 장부 불일치");
            boolean usageValid = result != null && result.promptTokens() != null
                    && result.completionTokens() != null && result.totalTokens() != null
                    && result.promptTokens() >= 0 && result.completionTokens() >= 0
                    && result.totalTokens() > 0
                    && (long) result.promptTokens() + result.completionTokens() <= result.totalTokens()
                    && result.totalTokens() <= attempt.reservedTokens
                    && result.completionTokens() <= attempt.outputCap;
            if (!usageValid) {
                ledger.append("S");
                log.warn("AI_DEMO_USAGE_UNVERIFIED_STOP");
                return false;
            }
            ledger.append("D " + attempt.owner + " " + attempt.id);
            log.info("AI_DEMO_ATTEMPT_COMPLETED");
            return true;
        });
        if (!valid) throw error(ErrorCode.AI_BUDGET_UNAVAILABLE);
    }

    private void requireMode() {
        if (!presentation) throw error(ErrorCode.AI_DISABLED);
    }

    private static void withNonempty(String system, String user) {
        if (system == null || system.isBlank() || user == null || user.isBlank())
            throw error(ErrorCode.INVALID_INPUT);
    }

    private void authorize(long owner, Policy p, State s) {
        if (!p.enabled || !Instant.now().isBefore(p.expiresAt) || s.stopped)
            throw error(ErrorCode.AI_DISABLED);
        if (owner <= 0 || !(judges != null && judges.ownsEvent(p.event)
                ? shared != null && judges.activeOwner(owner, p.event)
                : p.owners.contains(owner))) throw error(ErrorCode.AI_ACCESS_DENIED);
    }

    private static boolean fits(long used, long add, long limit) {
        return used >= 0 && add >= 0 && used <= limit && add <= limit - used;
    }

    private static BusinessException error(ErrorCode code) { return new BusinessException(code); }

    private Policy policy() throws IOException {
        Path path = directory.resolve("policy.properties");
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 65_536)
            throw new IOException("승인 파일 없음");
        Properties p = new Properties();
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { p.load(in); }
        String enabled = required(p, "enabled");
        if (!Set.of("true", "false").contains(enabled) || !provider.equals(required(p, "provider"))
                || !model.equals(required(p, "model")) || positive(p, "outputTokens") != outputCap)
            throw new IllegalArgumentException("공급자/승인 설정 불일치");
        Set<Long> owners = new HashSet<>();
        String rawOwners = p.getProperty("owners", "").strip();
        if (!rawOwners.isEmpty()) for (String raw : rawOwners.split(",", -1)) {
            long owner = Long.parseLong(raw.strip());
            if (owner <= 0 || !owners.add(owner)) throw new IllegalArgumentException("승인 계정 설정 오류");
        }
        long reserveTokens = positive(p, "reserveTokens");
        long maxPromptBytes = positive(p, "maxPromptBytes");
        if (reserveTokens <= Math.addExact(maxPromptBytes, outputCap))
            throw new IllegalArgumentException("토큰 예약 상한 설정 오류");
        return new Policy(UUID.fromString(required(p, "event")), Boolean.parseBoolean(enabled),
                Instant.parse(required(p, "expiresAt")), Set.copyOf(owners),
                positive(p, "userRequests"), positive(p, "totalRequests"),
                positive(p, "userCalls"), positive(p, "totalCalls"),
                positive(p, "userTokens"), positive(p, "totalTokens"),
                positive(p, "userMicros"), positive(p, "totalMicros"),
                positive(p, "userConcurrent"), positive(p, "totalConcurrent"),
                reserveTokens, positive(p, "reserveMicros"), maxPromptBytes);
    }

    private record Policy(UUID event, boolean enabled, Instant expiresAt, Set<Long> owners,
                          long userRequests, long totalRequests, long userCalls, long totalCalls,
                          long userTokens, long totalTokens, long userMicros, long totalMicros,
                          long userConcurrent, long totalConcurrent, long reserveTokens,
                          long reserveMicros, long maxPromptBytes) {}

    // Canonical UTF-8 encoding; the database header pins the approved policy across WAS.
    private String fingerprint(Policy p) {
        String canonical = String.join("\n", "PAYDAY-AI-POLICY-V1",
                p.event.toString(), Boolean.toString(p.enabled), p.expiresAt.toString(),
                provider, model, Integer.toString(outputCap), new TreeSet<>(p.owners).toString(),
                Long.toString(p.userRequests), Long.toString(p.totalRequests),
                Long.toString(p.userCalls), Long.toString(p.totalCalls),
                Long.toString(p.userTokens), Long.toString(p.totalTokens),
                Long.toString(p.userMicros), Long.toString(p.totalMicros),
                Long.toString(p.userConcurrent), Long.toString(p.totalConcurrent),
                Long.toString(p.reserveTokens), Long.toString(p.reserveMicros), Long.toString(p.maxPromptBytes));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    String approvedSharedHeader() throws IOException {
        Policy p = policy();
        return HEADER + p.event + " " + fingerprint(p) + "\n";
    }

    private static String required(Properties p, String key) {
        String value = p.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("승인 설정 누락");
        return value.strip();
    }

    private static long positive(Properties p, String key) {
        long value = Long.parseLong(required(p, key));
        if (value <= 0) throw new IllegalArgumentException("승인 상한 오류");
        return value;
    }

    @FunctionalInterface
    private interface Operation<T> { T run(LedgerAccess ledger, Policy policy) throws IOException; }

    private <T> T withLedger(Operation<T> action) {
        if (shared != null) {
            try {
                Policy p = policy();
                return shared.execute(p.event, ledger -> {
                    String expected = HEADER + p.event + " " + fingerprint(p) + "\n";
                    if (!ledger.content().startsWith(expected)) throw error(ErrorCode.AI_BUDGET_UNAVAILABLE);
                    try { return action.run(new LedgerAccess() {
                        public State read(UUID event) throws IOException {
                            if (!p.event.equals(event)) throw new IOException("행사 불일치");
                            return parse(event, HEADER + event + "\n" + ledger.content().substring(expected.length()));
                        }
                        public void append(String record) { ledger.append(record); }
                    }, p); } catch (IOException e) { throw error(ErrorCode.AI_BUDGET_UNAVAILABLE); }
                });
            } catch (BusinessException e) { throw e; }
            catch (IOException | RuntimeException e) { throw error(ErrorCode.AI_BUDGET_UNAVAILABLE); }
        }
        // 같은 JVM 및 다른 WAS 프로세스의 짧은 경합만 대기한다. 장부의 I/O 실패는 재시도하지 않는다.
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOCK_WAIT_MILLIS);
        boolean locked = false;
        try {
            locked = JVM_LOCK.tryLock(LOCK_WAIT_MILLIS, TimeUnit.MILLISECONDS);
            if (!locked) throw new IOException("JVM 장부 잠금 대기 초과");
            Path path = directory.resolve("usage.log");
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("장부 없음");
            try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 FileLock lock = acquireFileLock(channel, deadline)) {
                Policy p = policy();
                if (judges != null && judges.ownsEvent(p.event)) throw error(ErrorCode.AI_BUDGET_UNAVAILABLE);
                return action.run(new Ledger(channel), p);
            }
        } catch (BusinessException expected) {
            throw expected;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("AI_DEMO_LEDGER_LOCK_INTERRUPTED");
            throw error(ErrorCode.AI_BUDGET_UNAVAILABLE);
        } catch (IOException | RuntimeException failed) {
            // 경로, 고객 ID, 설정값, 공급자 원문, 예외 메시지를 남기지 않는다.
            log.warn("AI_DEMO_LEDGER_UNAVAILABLE");
            throw error(ErrorCode.AI_BUDGET_UNAVAILABLE);
        } finally {
            if (locked) JVM_LOCK.unlock();
        }
    }

    private static FileLock acquireFileLock(FileChannel channel, long deadline)
            throws IOException, InterruptedException {
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) return lock;
            } catch (OverlappingFileLockException busy) {
                // 동일 JVM의 다른 채널에 이미 잡힌 잠금도 동일한 대기 한도를 사용한다.
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new IOException("파일 장부 잠금 대기 초과");
            TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(LOCK_POLL_MILLIS)));
        }
    }

    private static final class Counts {
        long requests, calls, tokens, micros, active;
        void reserve(long tokenCount, long cost) {
            calls = Math.incrementExact(calls);
            tokens = Math.addExact(tokens, tokenCount);
            micros = Math.addExact(micros, cost);
            active = Math.incrementExact(active);
        }
    }

    private static final class State {
        final Counts total = new Counts();
        final Map<Long, Counts> customers = new HashMap<>();
        final Map<UUID, Long> active = new HashMap<>();
        final Set<UUID> attempts = new HashSet<>();
        boolean stopped;
        Counts customer(long owner) { return customers.computeIfAbsent(owner, unused -> new Counts()); }

        void accept(String record) {
            if ("S".equals(record)) { stopped = true; return; }
            String[] fields = record.split(" ", -1);
            if (fields.length < 2) throw new IllegalArgumentException("장부 레코드 오류");
            long owner = Long.parseLong(fields[1]);
            if (owner <= 0) throw new IllegalArgumentException("장부 고객 오류");
            Counts c = customer(owner);
            switch (fields[0]) {
                case "R" -> {
                    if (fields.length != 2) throw new IllegalArgumentException("요청 레코드 오류");
                    c.requests = Math.incrementExact(c.requests);
                    total.requests = Math.incrementExact(total.requests);
                }
                case "A" -> {
                    if (fields.length != 5) throw new IllegalArgumentException("전송 레코드 오류");
                    UUID id = UUID.fromString(fields[2]);
                    long tokens = Long.parseLong(fields[3]), micros = Long.parseLong(fields[4]);
                    if (tokens <= 0 || micros <= 0 || !attempts.add(id))
                        throw new IllegalArgumentException("전송 예약 오류");
                    active.put(id, owner);
                    c.reserve(tokens, micros);
                    total.reserve(tokens, micros);
                }
                case "D" -> {
                    if (fields.length != 3 || !Long.valueOf(owner).equals(active.remove(UUID.fromString(fields[2]))))
                        throw new IllegalArgumentException("완료 레코드 오류");
                    c.active--;
                    total.active--;
                }
                default -> throw new IllegalArgumentException("장부 형식 오류");
            }
        }
    }

    private interface LedgerAccess {
        State read(UUID event) throws IOException;
        void append(String record) throws IOException;
    }

    private static State parse(UUID event, String content) throws IOException {
        if (content.length() > MAX_LEDGER_BYTES || !content.endsWith("\n")) throw new IOException("장부 오류");
        String[] lines = content.split("\n", -1);
        if (!lines[0].equals(HEADER + event)) throw new IOException("행사 장부 불일치");
        State state = new State();
        for (int i = 1; i < lines.length - 1; i++) state.accept(lines[i]);
        return state;
    }

    private record Ledger(FileChannel channel) implements LedgerAccess {
        public State read(UUID event) throws IOException {
            long size = channel.size();
            if (size <= 0 || size > MAX_LEDGER_BYTES) throw new IOException("장부 크기 오류");
            ByteBuffer data = ByteBuffer.allocate((int) size);
            channel.position(0);
            while (data.hasRemaining()) {
                if (channel.read(data) <= 0) throw new IOException("장부 읽기 오류");
            }
            String content = new String(data.array(), StandardCharsets.US_ASCII);
            if (!content.endsWith("\n")) throw new IOException("장부 끝 오류");
            String[] lines = content.split("\n", -1);
            if (!lines[0].equals(HEADER + event)) throw new IOException("행사 장부 불일치");
            State state = new State();
            for (int i = 1; i < lines.length - 1; i++) state.accept(lines[i]);
            return state;
        }

        public void append(String record) throws IOException {
            byte[] bytes = (record + "\n").getBytes(StandardCharsets.US_ASCII);
            long size = channel.size();
            if (size + bytes.length > MAX_LEDGER_BYTES) throw new IOException("장부 상한");
            channel.position(size);
            ByteBuffer data = ByteBuffer.wrap(bytes);
            while (data.hasRemaining()) {
                if (channel.write(data) <= 0) throw new IOException("장부 쓰기 오류");
            }
            channel.force(true);
        }
    }
}
