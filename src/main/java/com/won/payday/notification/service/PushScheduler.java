package com.won.payday.notification.service;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 기존 금융 실행 복구 스케줄러와 별도 스레드. 외부 통신은 DB 트랜잭션 밖에서만. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="app.admin.reset-maintenance",havingValue="false",matchIfMissing=true)
public final class PushScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(PushScheduler.class);
    private final PushService service;
    private final PushTransport transport;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r,"payday-web-push");
        thread.setDaemon(true);
        return thread;
    });

    public PushScheduler(PushService service, PushTransport transport) {
        this.service=service;
        this.transport=transport;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (service.deliveryEnabled()) worker.scheduleWithFixedDelay(this::tick,2,2,TimeUnit.SECONDS);
    }

    void tick() {
        try {
            service.sweep();
            // 네트워크 시간/배치 크기를 제한하여 알림 외 기존 업무를 방해하지 않는다.
            for (int i=0;i<10 && !Thread.currentThread().isInterrupted();i++) {
                PushService.ClaimAttempt attempt = service.claimNext();
                if (attempt.retry()) continue; // 잠금 뒤 상태 변경: 다른 후보 탐색
                PushService.Claim claim = attempt.claim();
                if (claim == null) break; // 후보 없음: 불필요한 DB 폴링 방지
                if (!service.beginSend(claim)) continue;
                var device = claim.device();
                var outcome = transport.send(device.owner(),device.ref(),device.sealed(),claim.publicId());
                service.finish(claim,outcome);
            }
        } catch (RuntimeException failure) {
            // 주소·키·응답·SQL·예외 메시지 등 민감 정보 금지.
            LOG.warn("PAYDAY_PUSH_SWEEP_FAILED");
        }
    }

    @PreDestroy
    public void stop() { worker.shutdownNow(); }
}
