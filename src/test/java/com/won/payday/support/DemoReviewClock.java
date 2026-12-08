package com.won.payday.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 격리 HTTP 테스트에서 DB 관측·JPA 감사·서버 인증/알림 시각을 같은 합성 업무일로 맞춘다. */
public final class DemoReviewClock extends Clock {
    private volatile Instant now=Instant.now();

    public void set(Instant value) { now=value; }
    @Override public ZoneId getZone(){return ZoneOffset.UTC;}
    @Override public Clock withZone(ZoneId zone){return Clock.fixed(now,zone);}
    @Override public Instant instant(){return now;}

    @TestConfiguration(proxyBeanMethods=false)
    public static class Config {
        @Bean @Primary DemoReviewClock demoReviewClock(){return new DemoReviewClock();}
    }
}
