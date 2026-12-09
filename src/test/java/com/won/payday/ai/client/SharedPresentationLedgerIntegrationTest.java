package com.won.payday.ai.client;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.JudgeAccessService;
import com.won.payday.support.ReviewDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "PAYDAY_SHARED_LEDGER_TEST", matches = "true")
class SharedPresentationLedgerIntegrationTest {
    @TempDir Path directory;

    @Test
    void twoIndependentConnectionsShareBudgetAndFailClosed() throws Exception {
        String url = ReviewDatabase.url();
        var ds1 = new DriverManagerDataSource(url, System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),
                System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        var ds2 = new DriverManagerDataSource(url, System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),
                System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        var jdbc = new JdbcTemplate(ds1);
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        UUID event = UUID.randomUUID();
        var judges = mock(JudgeAccessService.class);
        when(judges.ownsEvent(event)).thenReturn(true);
        when(judges.activeOwner(1L, event)).thenReturn(true);
        when(judges.activeOwner(2L, event)).thenReturn(true);
        String policy = """
                event=%s
                enabled=true
                expiresAt=%s
                provider=gemini
                model=gemini-test
                owners=
                userRequests=3
                totalRequests=3
                userCalls=3
                totalCalls=3
                userTokens=4500
                totalTokens=4500
                userMicros=300
                totalMicros=300
                userConcurrent=1
                totalConcurrent=1
                outputTokens=100
                maxPromptBytes=1000
                reserveTokens=1500
                reserveMicros=100
                """.formatted(event, Instant.now().plusSeconds(3600));
        Path p1 = Files.createDirectory(directory.resolve("a"));
        Path p2 = Files.createDirectory(directory.resolve("b"));
        Files.writeString(p1.resolve("policy.properties"), policy);
        Files.writeString(p2.resolve("policy.properties"), policy);
        var a = new PresentationAiBudget("presentation", p1.toString(), "gemini", "gemini-test", 100,
                judges, new SharedPresentationLedger(jdbc, new DataSourceTransactionManager(ds1)));
        var b = new PresentationAiBudget("presentation", p2.toString(), "gemini", "gemini-test", 100,
                judges, new SharedPresentationLedger(new JdbcTemplate(ds2), new DataSourceTransactionManager(ds2)));
        denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> a.reserve(1, "s", "u"));
        jdbc.update("INSERT INTO public.presentation_ai_ledger(event_id, records) VALUES (?,?)", event, a.approvedSharedHeader());
        try {
            denied(ErrorCode.AI_ACCESS_DENIED, () -> a.reserve(3, "s", "u"));
            a.admitRequest(1); b.admitRequest(2); a.admitRequest(1);
            denied(ErrorCode.AI_BUDGET_EXHAUSTED, () -> b.admitRequest(2));
            var gate = new CountDownLatch(1);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(() -> reserve(a, 1, gate));
                var second = pool.submit(() -> reserve(b, 2, gate));
                gate.countDown();
                var x = first.get(5, TimeUnit.SECONDS);
                var y = second.get(5, TimeUnit.SECONDS);
                assertTrue((x == null) != (y == null));
                b.complete(x != null ? x : y, new LlmResult("{}", 20, 10, 30, 1));
            }
            Files.writeString(p2.resolve("policy.properties"), policy.replace("totalMicros=300", "totalMicros=301"));
            denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> b.reserve(2, "s", "u"));
            Files.writeString(p2.resolve("policy.properties"), policy);
            var next = a.reserve(1, "s", "u");
            denied(ErrorCode.AI_BUDGET_UNAVAILABLE, () -> a.complete(next, new LlmResult("{}", null, null, null, 1)));
            denied(ErrorCode.AI_DISABLED, () -> b.reserve(2, "s", "u"));
            assertTrue(jdbc.queryForObject("SELECT records FROM public.presentation_ai_ledger WHERE event_id=?", String.class, event).endsWith("S\n"));
        } finally {
            jdbc.update("DELETE FROM public.presentation_ai_ledger WHERE event_id=?", event);
        }
    }

    private static PresentationAiBudget.Attempt reserve(PresentationAiBudget budget, long owner, CountDownLatch gate) throws Exception {
        gate.await();
        try { return budget.reserve(owner, "s", "u"); }
        catch (BusinessException e) {
            assertEquals(ErrorCode.AI_BUDGET_EXHAUSTED, e.getErrorCode());
            return null;
        }
    }

    private static void denied(ErrorCode code, org.junit.jupiter.api.function.Executable action) {
        assertEquals(code, assertThrows(BusinessException.class, action).getErrorCode());
    }
}
