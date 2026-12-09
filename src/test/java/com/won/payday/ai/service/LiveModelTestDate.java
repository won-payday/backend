package com.won.payday.ai.service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Set;

/** 실제 모델 하네스의 날짜 선택. 운영 코드·설정으로 노출하지 않는다. */
record LiveModelTestDate(OffsetDateTime source, boolean historical) {
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private static final String ORIGINAL="2026-11-25";
    private static final Set<String> DEMO_DATES=Set.of("2026-12-06","2026-12-07","2026-12-08","2026-12-09","2026-12-10");

    static LiveModelTestDate require(String day,OffsetDateTime actualNow) {
        if(day==null || (!ORIGINAL.equals(day) && !DEMO_DATES.contains(day)))
            throw new IllegalArgumentException("11/25 원본 또는 승인된 시연 날짜 필요");
        Objects.requireNonNull(actualNow,"실제 DB 시각 필요");
        boolean historical=ORIGINAL.equals(day);
        var source=OffsetDateTime.parse(day+(historical?"T12:00:00+09:00":"T06:00:00+09:00"));
        if(actualNow.isBefore(source)) throw new IllegalArgumentException("미래 원천 사용 금지");
        var actualDay=actualNow.atZoneSameInstant(SEOUL).toLocalDate();
        if(historical ? !actualDay.isAfter(source.toLocalDate()) : !actualDay.equals(source.toLocalDate()))
            throw new IllegalArgumentException("11/25 원본 재현 또는 실제 당일 검증만 허용");
        return new LiveModelTestDate(source,historical);
    }

    OffsetDateTime replayNow(long elapsedNanos) {
        if(!historical || elapsedNanos<0)
            throw new IllegalStateException("과거 원본 재현에서만 경과 시계 사용");
        // PostgreSQL timestamptz의 실제 조회 정밀도(마이크로초)와 맞춘다.
        var now=source.plusNanos(elapsedNanos).truncatedTo(ChronoUnit.MICROS);
        if(!now.toLocalDate().equals(source.toLocalDate()))
            throw new IllegalStateException("과거 원본 재현 날짜를 넘길 수 없음");
        return now;
    }
}
