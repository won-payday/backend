package com.won.payday.ai.client;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class PresentationAiBudgetTest {
    @TempDir Path directory;
    private final UUID event = UUID.randomUUID();

    private PresentationAiBudget budget() {
        return new PresentationAiBudget("presentation", directory.toString(), "gemini", "gemini-test", 100);
    }

    private void init() throws Exception {
        Files.writeString(directory.resolve("usage.log"), "PAYDAY-AI-BUDGET-V1 " + event + "\n");
        policy("1,2", true);
    }

    private void policy(String owners, boolean enabled) throws Exception {
        Files.writeString(directory.resolve("policy.properties"), """
                event=%s
                enabled=%s
                expiresAt=%s
                provider=gemini
                model=gemini-test
                owners=%s
                userRequests=2
                totalRequests=3
                userCalls=2
                totalCalls=3
                userTokens=3000
                totalTokens=4500
                userMicros=200
                totalMicros=300
                userConcurrent=1
                totalConcurrent=2
                outputTokens=100
                maxPromptBytes=1000
                reserveTokens=1500
                reserveMicros=100
                """.formatted(event, enabled, Instant.now().plusSeconds(3600), owners));
    }

    private void denied(ErrorCode code, org.junit.jupiter.api.function.Executable action) {
        assertEquals(code, assertThrows(BusinessException.class, action).getErrorCode());
    }

    private LlmResult normal() { return new LlmResult("{}", 20, 10, 30, 1); }

    @Test @DisplayName("기본 OFF·미승인 고객·고객 없는 전송은 차단한다")
    void authorization() throws Exception {
        var off = new PresentationAiBudget("off", "", "gemini", "gemini-test", 0);
        denied(ErrorCode.AI_DISABLED, () -> off.reserve(1, "s", "u"));
        init();
        var b = budget();
        denied(ErrorCode.AI_ACCESS_DENIED, () -> b.admitRequest(3));
        denied(ErrorCode.AI_ACCESS_DENIED, () -> b.reserve(0, "s", "u"));
        denied(ErrorCode.AI_ACCESS_DENIED, () -> b.reserve(3, "s", "u"));
        assertEquals(1, Files.readAllLines(directory.resolve("usage.log")).size());
    }

    @Test @DisplayName("같은 고객의 재기동 및 두 기기 요청은 누적하며 전체 한도도 적용한다")
    void persistentLimits() throws Exception {
        init();
        var a = budget(); var b = budget();
        a.admitRequest(1); b.admitRequest(1); b.admitRequest(2);
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.admitRequest(1));
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.admitRequest(2));
        a.complete(a.reserve(1, "s", "u"), normal());
        b.complete(b.reserve(1, "s", "u"), normal());
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.reserve(1, "s", "u"));
        b.complete(b.reserve(2, "s", "u"), normal());
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> a.reserve(2, "s", "u"));
    }

    @Test @DisplayName("권한 철회와 미확인 슬롯은 재기동으로 초기화되지 않는다")
    void revocationAndUnknown() throws Exception {
        init();
        var b = budget();
        b.reserve(1, "s", "u");
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> budget().reserve(1, "s", "u"));
        policy("2", true);
        denied(ErrorCode.AI_ACCESS_DENIED, () -> budget().reserve(1, "s", "u"));
        policy("1,2", false);
        denied(ErrorCode.AI_DISABLED, () -> budget().reserve(2, "s", "u"));
    }

    @Test @DisplayName("사용량 누락은 전체 STOP으로 보존하고 장부 손상은 차단한다")
    void failClosed() throws Exception {
        denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> budget().reserve(1, "s", "u"));
        init();
        var b = budget();
        var a = b.reserve(1, "s", "u");
        denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> b.complete(a, new LlmResult("{}", null, null, null, 1)));
        denied(ErrorCode.AI_DISABLED, () -> budget().reserve(2, "s", "u"));
        Files.writeString(directory.resolve("usage.log"), "corrupt");
        denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> budget().reserve(2, "s", "u"));
    }

    @Test @DisplayName("같은 고객의 동시 전송 두 건 중 한 건만 예약한다")
    void race() throws Exception {
        init();
        var gate = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                gate.await();
                try { budget().reserve(1, "s", "u"); return true; }
                catch (BusinessException rejected) {
                    assertEquals(ErrorCode.AI_BUDGET_EXHAUSTED, rejected.getErrorCode());
                    return false;
                }
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            gate.countDown();
            assertNotEquals(first.get(), second.get());
        }
    }

    @Test @DisplayName("신규 접수만 차감하고 실제 전송 없는 작업은 토큰·비용·동시 슬롯을 예약하지 않는다")
    void requestAccountingIndependentOfProviderAttempts() throws Exception {
        init();
        var b = budget();
        b.admitRequest(1);
        b.admitRequest(1);
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.admitRequest(1));
        assertEquals(3, Files.readAllLines(directory.resolve("usage.log")).size());
        b.complete(b.reserve(1, "s", "u"), normal());
        b.complete(b.reserve(1, "s", "u"), normal());
        denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.reserve(1, "s", "u"));
    }

    @Test @DisplayName("잠금의 짧은 경합이 해소되면 정상 예약을 이어간다")
    void waitsForContendedFile() throws Exception {
        init();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
             var channel = FileChannel.open(directory.resolve("usage.log"), StandardOpenOption.WRITE)) {
            var entered = new CountDownLatch(1);
            java.util.concurrent.Future<PresentationAiBudget.Attempt> future;
            try (var ignored = channel.lock()) {
                future = executor.submit(() -> { entered.countDown(); return budget().reserve(1, "s", "u"); });
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                Thread.sleep(100);
                assertFalse(future.isDone(), "잠금 보유 중 전송 예약 금지");
            }
            budget().complete(future.get(3, TimeUnit.SECONDS), normal());
        }
    }

    @Test @DisplayName("장기 잠금 경합은 503으로 차단하고 장부 차감도 하지 않는다")
    void refusesAfterLockDeadline() throws Exception {
        init();
        try (var channel = FileChannel.open(directory.resolve("usage.log"), StandardOpenOption.WRITE);
             var ignored = channel.lock()) {
            denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> budget().reserve(1, "s", "u"));
            assertEquals(1, Files.readAllLines(directory.resolve("usage.log")).size());
        }
    }

    @Test @DisplayName("예약 출력 토큰 초과는 전역 중단을 영속화한다")
    void stopsOnCompletionTokenOverrun() throws Exception {
        init();
        var b = budget();
        var attempt = b.reserve(1, "s", "u");
        denied(ErrorCode.AI_BUDGET_UNAVAILABLE,
                () -> b.complete(attempt, new LlmResult("{}", 10, 101, 111, 1)));
        denied(ErrorCode.AI_DISABLED, () -> budget().reserve(2, "s", "u"));
    }
}
