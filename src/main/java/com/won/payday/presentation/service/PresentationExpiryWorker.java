package com.won.payday.presentation.service;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 종료된 행사 한 행만 만료 처리. 기능 OFF 후에도 만료는 연장하지 않는다. */
@Component
public final class PresentationExpiryWorker {
    private final PresentationBroadcastService service;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{
        Thread t=new Thread(r,"payday-presentation-expiry");t.setDaemon(true);return t;
    });
    public PresentationExpiryWorker(PresentationBroadcastService service){this.service=service;}
    @EventListener(ApplicationReadyEvent.class)
    public void start(){worker.scheduleWithFixedDelay(service::purgeExpired,60,60,TimeUnit.SECONDS);}
    @PreDestroy public void stop(){worker.shutdownNow();}
}
