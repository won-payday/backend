package com.won.payday.ai.client;

import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 행사별 단일 행 잠금으로 서로 다른 WAS의 예약과 완료를 직렬화한다. */
@Component
final class SharedPresentationLedger {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    SharedPresentationLedger(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    <T> T execute(UUID event, Function<LockedLedger, T> action) {
        return tx.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '1s'");
            jdbc.execute("SET LOCAL statement_timeout = '5s'");
            String content = jdbc.queryForObject(
                    "SELECT records FROM public.presentation_ai_ledger WHERE event_id=? FOR UPDATE",
                    String.class, event);
            if (content == null) throw new IllegalStateException("행사 장부 없음");
            return action.apply(new LockedLedger(event, content));
        });
    }

    final class LockedLedger {
        private final UUID event;
        private String content;
        LockedLedger(UUID event, String content) { this.event = event; this.content = content; }
        String content() { return content; }
        void append(String record) {
            String next = content + record + "\n";
            if (next.length() > 2_000_000) throw new IllegalStateException("장부 상한");
            if (jdbc.update("UPDATE public.presentation_ai_ledger SET records=? WHERE event_id=?", next, event) != 1)
                throw new IllegalStateException("장부 변경 실패");
            content = next;
        }
    }
}
