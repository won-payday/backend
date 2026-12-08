package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.DemoInviteCredential.Kind;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import com.won.payday.global.security.PasswordVerifier;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한 호스트의 영속 디렉터리·고정 잠금 inode·POSIX 권한/OS 잠금/원자 교체/fsync 전제.
 * 데이터 스냅샷만 교체한다. 잠금 파일 교체·자동 초기화/복구 없음. 손상/소실/잠금 실패는 fail-closed.
 * 금융 DB와 별개이며 기존 회원가입·로그인·ERD를 변경하지 않는다.
 */
public final class DemoInviteLedger {
    private static final ReentrantLock JVM_LOCK = new ReentrantLock(true);
    private static final long LOCK_WAIT_MILLIS = 1000;
    private static final long LOCK_POLL_MILLIS = 25;
    private static final int MAX_BYTES = 256 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DemoInviteConfig config;
    private final Clock clock;
    private final SnapshotCheckpoint checkpoint;

    public DemoInviteLedger(DemoInviteConfig config, Clock clock) {
        this(config, clock, phase -> {});
    }

    // 합성 장애 검증용 package-private 경계. 운영 구성/HTTP에서는 주입하지 않는다.
    enum WritePhase { BEFORE_MOVE, AFTER_MOVE }
    @FunctionalInterface
    interface SnapshotCheckpoint { void reached(WritePhase phase) throws IOException; }

    DemoInviteLedger(DemoInviteConfig config, Clock clock, SnapshotCheckpoint checkpoint) {
        this.config = java.util.Objects.requireNonNull(config);
        this.clock = java.util.Objects.requireNonNull(clock);
        this.checkpoint = java.util.Objects.requireNonNull(checkpoint);
    }

    static Path lockPath(Path snapshot) {
        return snapshot.resolveSibling(snapshot.getFileName().toString() + ".lock");
    }

    private byte[] lockMarker() {
        return (config.mac("ledger-lock", "atomic-snapshot-v1") + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    public record Entry(UUID id, long owner, Kind kind, String digest, String accountTag, long expiresAt, boolean used) {
        @Override public String toString() { return "DemoInviteEntry[REDACTED]"; }
    }
    public record State(UUID event, long startsAt, long endsAt, boolean closed, long minute, int total,
                        Map<String, Integer> peers, Map<String, Integer> owners, Map<String, Entry> entries) {
        @Override public String toString() { return "DemoInviteState[REDACTED]"; }
    }
    public record Issued(Kind kind, String credential) {
        @Override public String toString() { return "DemoInviteIssued[REDACTED]"; }
    }

    /** 운영자만 명시적으로 새 행사 장부를 만든다. 기존 장부·손상 장부 재초기화 금지. */
    public void initialize() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOCK_WAIT_MILLIS);
        boolean acquired = false;
        try {
            acquired = JVM_LOCK.tryLock(LOCK_WAIT_MILLIS, TimeUnit.MILLISECONDS);
            if (!acquired) throw new IOException("초대 장부 잠금 대기 초과");
            requirePrivateDirectory(config.path().getParent());
            // 기존 snapshot 또는 고정 lock 중 하나라도 있으면 INIT 금지. 구방식 장부도 자동 승계하지 않는다.
            if (!Files.notExists(config.path(), LinkOption.NOFOLLOW_LINKS)) throw new IOException("초대 장부 이미 존재");
            try (var channel = FileChannel.open(lockPath(config.path()),
                    Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,
                            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                 var lock = acquireFileLock(channel, deadline)) {
                if (!Files.notExists(config.path(), LinkOption.NOFOLLOW_LINKS)) throw new IOException("초대 장부 이미 존재");
                writeBytes(channel, lockMarker());
                channel.force(true);
                syncDirectory();
                write(new State(config.event(), config.startsAt(), config.endsAt(), false, -1, 0,
                        Map.of(), Map.of(), Map.of()));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException | SecurityException | UnsupportedOperationException failed) {
            throw unavailable();
        } finally {
            if (acquired) JVM_LOCK.unlock();
        }
    }

    public List<Issued> issue(long owner, Set<Kind> kinds, long ttlSeconds, String loginId, String hash) {
        if (!config.owners().contains(owner) || kinds == null || kinds.isEmpty()
                || kinds.size() > 2 || ttlSeconds < 1 || ttlSeconds > 86400
                || loginId == null || !DemoAccountBatch.isReserved(loginId) || !PasswordVerifier.isActiveHash(hash)) throw invalid();
        return locked(state -> {
            long now = clock.instant().getEpochSecond();
            if (state.closed() || !config.active(now) || ttlSeconds > config.endsAt() - now) throw unavailable();
            var entries = new LinkedHashMap<>(state.entries());
            var issued = new ArrayList<Issued>();
            for (Kind kind : Kind.values()) {
                if (!kinds.contains(kind)) continue;
                String raw = DemoInviteCredential.generate(kind);
                String digest = digest(kind, DemoInviteCredential.normalize(kind, raw));
                if (entries.values().stream().anyMatch(e -> e.digest().equals(digest))) throw unavailable();
                entries.put(slot(owner, kind), new Entry(UUID.randomUUID(), owner, kind, digest,
                        accountTag(owner, loginId, hash), now + ttlSeconds, false));
                issued.add(new Issued(kind, raw));
            }
            write(withEntries(state, entries));
            return List.copyOf(issued);
        });
    }

    /** 개별 자격·그 자격으로 발급된 세션을 함께 무효화한다. 재발급은 새 UUID를 사용한다. */
    public void revoke(long owner, Set<Kind> kinds) {
        if (owner <= 0 || kinds == null || kinds.isEmpty()) throw invalid();
        locked(state -> {
            var entries = new LinkedHashMap<>(state.entries());
            for (Kind kind : kinds) entries.remove(slot(owner, kind));
            write(withEntries(state, entries));
            return Boolean.TRUE;
        });
    }

    public void revokeAll() {
        locked(state -> {
            write(new State(state.event(), state.startsAt(), state.endsAt(), true,
                    state.minute(), state.total(), state.peers(), state.owners(), Map.of()));
            return Boolean.TRUE;
        });
    }

    /**
     * 시도량은 실패도 먼저 영속 차감한다. 검증/발급 callback은 같은 잠금 안에서 실행하며,
     * used=true가 fsync된 이후에만 JWT를 호출자에게 반환한다. 실패/응답 유실 자동 재발급 금지.
     */
    public LoginData exchange(Kind kind, String raw, String peer,
            Function<Entry, LoginData> authenticate) {
        if (peer == null || peer.isBlank() || peer.length() > 128) throw invalid();
        return locked(state -> {
            long now = clock.instant().getEpochSecond();
            if (state.closed() || !config.active(now)) throw unavailable();
            long minute = now / 60;
            if (minute < state.minute()) throw unavailable();
            if (minute != state.minute()) state = new State(state.event(), state.startsAt(), state.endsAt(),
                    false, minute, 0, Map.of(), Map.of(), state.entries());
            var peers = new LinkedHashMap<>(state.peers());
            var owners = new LinkedHashMap<>(state.owners());
            String peerKey = config.mac("peer", peer);
            int peerCount = peers.getOrDefault(peerKey, 0);
            if (state.total() >= config.globalLimit() || peerCount >= config.peerLimit()) throw rate();
            peers.put(peerKey, peerCount + 1);
            String normalized = DemoInviteCredential.normalize(kind, raw);
            Entry match = normalized == null ? null : find(state.entries(), kind, digest(kind, normalized));
            String ownerKey = match == null ? null : Long.toString(match.owner());
            boolean ownerLimited = ownerKey != null && owners.getOrDefault(ownerKey, 0) >= config.ownerLimit();
            if (ownerKey != null && !ownerLimited) owners.merge(ownerKey, 1, Integer::sum);
            var charged = new State(state.event(), state.startsAt(), state.endsAt(), false, minute,
                    state.total() + 1, peers, owners, state.entries());
            write(charged);
            if (ownerLimited) throw rate();
            if (match == null || match.used() || now >= match.expiresAt() || !config.owners().contains(match.owner()))
                throw invalid();
            LoginData login = authenticate.apply(match);
            if (login == null) throw invalid();
            long finished = clock.instant().getEpochSecond();
            if (finished < now || finished >= match.expiresAt() || !config.active(finished)) throw invalid();
            var entries = new LinkedHashMap<>(charged.entries());
            entries.put(slot(match.owner(), match.kind()), new Entry(match.id(), match.owner(), match.kind(),
                    match.digest(), match.accountTag(), match.expiresAt(), true));
            write(withEntries(charged, entries));
            return login;
        });
    }

    /** JWT 자체 유효기간 외에, 행사/자격/고객별 철회 상태를 보호 요청마다 검사한다. */
    public boolean sessionActive(long owner, UUID inviteId) {
        if (inviteId == null || !config.owners().contains(owner) || !config.active(clock.instant().getEpochSecond()))
            return false;
        return locked(state -> !state.closed() && config.active(clock.instant().getEpochSecond())
                && state.entries().values().stream().anyMatch(e -> e.owner() == owner && e.used() && inviteId.equals(e.id())));
    }

    private static State withEntries(State s, Map<String, Entry> entries) {
        return new State(s.event(), s.startsAt(), s.endsAt(), s.closed(), s.minute(), s.total(), s.peers(), s.owners(), entries);
    }

    String accountTag(long owner, String loginId, String hash) {
        return config.mac("account", owner + ":" + loginId + ":" + hash);
    }

    private String digest(Kind kind, String normalized) { return config.mac("credential-" + kind.name(), normalized); }
    private static String slot(long owner, Kind kind) { return owner + ":" + kind.name(); }

    private static Entry find(Map<String, Entry> entries, Kind kind, String digest) {
        Entry match = null;
        for (Entry e : entries.values()) {
            if (e.kind() == kind && MessageDigest.isEqual(e.digest().getBytes(StandardCharsets.US_ASCII),
                    digest.getBytes(StandardCharsets.US_ASCII))) match = e;
        }
        return match;
    }

    @FunctionalInterface
    private interface Action<T> { T apply(State state) throws IOException; }

    private <T> T locked(Action<T> action) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOCK_WAIT_MILLIS);
        boolean acquired = false;
        try {
            acquired = JVM_LOCK.tryLock(LOCK_WAIT_MILLIS, TimeUnit.MILLISECONDS);
            if (!acquired) throw new IOException("초대 장부 잠금 대기 초과");
            requirePrivateDirectory(config.path().getParent());
            Path lockFile = lockPath(config.path());
            requirePrivateFile(lockFile);
            try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.READ,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 FileLock lock = acquireFileLock(channel, deadline)) {
                verifyLockMarker(channel);
                // 직전 교체의 디렉터리 fsync 결과가 불명이라도 동기화 실패 상태를 인증에 사용하지 않는다.
                // 이전/새 완전한 스냅샷만 인정하며 임시 파일을 승격하지 않는다.
                syncDirectory();
                requirePrivateFile(config.path());
                State state;
                try (var snapshot = FileChannel.open(config.path(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                    state = read(snapshot);
                }
                return action.apply(state);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException | SecurityException | UnsupportedOperationException failed) {
            throw unavailable();
        } finally {
            if (acquired) JVM_LOCK.unlock();
        }
    }

    /** 잠금 경합만 짧게 기다린다. 실패한 write/fsync 또는 인증 callback은 절대로 재시도하지 않는다. */
    private static FileLock acquireFileLock(FileChannel channel, long deadline)
            throws IOException, InterruptedException {
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new IOException("초대 장부 잠금 대기 초과");
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) return lock;
            } catch (OverlappingFileLockException busy) {
                // 같은 JVM의 별도 채널 경합도 동일 대기 한도를 적용.
            }
            TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(LOCK_POLL_MILLIS)));
        }
    }

    public static void requirePrivateDirectory(Path dir) throws IOException {
        if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                || !dir.toRealPath().equals(dir)
                || !Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS)
                        .equals(PosixFilePermissions.fromString("rwx------"))) throw new IOException("비공개 디렉터리 필요");
    }

    private static void requirePrivateFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
                        .equals(PosixFilePermissions.fromString("rw-------"))) throw new IOException("초대 장부 파일 불일치");
    }

    private void verifyLockMarker(FileChannel channel) throws IOException {
        byte[] expected = lockMarker();
        if (channel.size() != expected.length) throw new IOException("초대 잠금 파일 불일치");
        ByteBuffer data = ByteBuffer.allocate(expected.length);
        channel.position(0);
        while (data.hasRemaining()) if (channel.read(data) <= 0) throw new IOException("초대 잠금 파일 읽기 실패");
        if (!MessageDigest.isEqual(expected, data.array())) throw new IOException("초대 잠금 파일 불일치");
    }

    private void syncDirectory() throws IOException {
        try (var directory = FileChannel.open(config.path().getParent(), StandardOpenOption.READ)) {
            directory.force(true);
        }
    }

    private State read(FileChannel channel) throws IOException {
        long size = channel.size();
        if (size < 66 || size > MAX_BYTES) throw new IOException("초대 장부 길이 불일치");
        ByteBuffer buffer = ByteBuffer.allocate((int) size);
        channel.position(0);
        while (buffer.hasRemaining()) if (channel.read(buffer) <= 0) throw new IOException("초대 장부 읽기 실패");
        String text = new String(buffer.array(), StandardCharsets.US_ASCII);
        if (text.charAt(64) != '\n') throw new IOException("초대 장부 형식 불일치");
        String data = text.substring(65);
        if (!MessageDigest.isEqual(text.substring(0, 64).getBytes(StandardCharsets.US_ASCII),
                config.mac("ledger", data).getBytes(StandardCharsets.US_ASCII))) throw new IOException("초대 장부 HMAC 불일치");
        try {
            var state = JSON.readValue(Base64.getDecoder().decode(data), State.class);
            validate(state);
            return state;
        } catch (RuntimeException failed) { throw new IOException("초대 장부 형식 불일치"); }
    }

    private void validate(State s) {
        if (s == null || !config.event().equals(s.event()) || s.startsAt() != config.startsAt()
                || s.endsAt() != config.endsAt() || s.minute() < -1 || s.total() < 0 || s.total() > 1000
                || s.peers() == null || s.owners() == null || s.entries() == null
                || s.peers().size() > 1000 || s.owners().size() > 12 || s.entries().size() > 12
                || (s.closed() && !s.entries().isEmpty()))
            throw new IllegalArgumentException("장부 행사 불일치");
        int total = 0;
        for (var p : s.peers().entrySet()) {
            if (!p.getKey().matches("[0-9a-f]{64}") || p.getValue() < 1 || p.getValue() > 1000)
                throw new IllegalArgumentException("장부 시도량 불일치");
            total += p.getValue();
        }
        if (total != s.total() || (s.minute() == -1 && total != 0)) throw new IllegalArgumentException("장부 총량 불일치");
        for (var p : s.owners().entrySet()) {
            if (Long.parseLong(p.getKey()) <= 0 || p.getValue() < 1 || p.getValue() > total)
                throw new IllegalArgumentException("장부 고객 시도량 불일치");
        }
        var ids = new HashSet<UUID>();
        var digests = new HashSet<String>();
        for (var p : s.entries().entrySet()) {
            Entry e = p.getValue();
            if (e.owner() <= 0 || e.kind() == null || e.id() == null || !ids.add(e.id())
                    || e.digest() == null || !e.digest().matches("[0-9a-f]{64}") || !digests.add(e.digest())
                    || e.accountTag() == null || !e.accountTag().matches("[0-9a-f]{64}")
                    || !p.getKey().equals(slot(e.owner(), e.kind()))
                    || e.expiresAt() <= s.startsAt() || e.expiresAt() > s.endsAt())
                throw new IllegalArgumentException("장부 자격 불일치");
        }
    }

    /** 고정 lock을 보유한 동안만 호출. 이전 스냅샷을 truncate하거나 비원자적 move로 대체하지 않는다. */
    private void write(State state) throws IOException {
        validate(state);
        String data = Base64.getEncoder().encodeToString(JSON.writeValueAsBytes(state));
        byte[] bytes = (config.mac("ledger", data) + "\n" + data).getBytes(StandardCharsets.US_ASCII);
        if (bytes.length > MAX_BYTES) throw new IOException("초대 장부 상한 초과");
        Path staged = Files.createTempFile(config.path().getParent(), ".invite-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            try (var output = FileChannel.open(staged, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                writeBytes(output, bytes);
                output.force(true);
            }
            checkpoint.reached(WritePhase.BEFORE_MOVE);
            // ATOMIC_MOVE 미지원/실패는 차단한다. REPLACE_EXISTING 지원은 승인된 Linux 볼륨에서 검증한다.
            Files.move(staged, config.path(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            checkpoint.reached(WritePhase.AFTER_MOVE);
            syncDirectory();
        } finally {
            // 이 호출이 만든 임시 파일만 정리. 기존 snapshot/lock 및 다른 호출의 임시 파일은 건드리지 않는다.
            Files.deleteIfExists(staged);
        }
    }

    private static void writeBytes(FileChannel channel, byte[] bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) if (channel.write(buffer) <= 0) throw new IOException("초대 장부 쓰기 실패");
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.DEMO_INVITE_INVALID); }
    private static BusinessException rate() { return new BusinessException(ErrorCode.DEMO_INVITE_RATE_LIMIT); }
    private static BusinessException unavailable() { return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE); }
}
