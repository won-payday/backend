package com.won.payday.ai.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LiveModelTestDateTest {
    private static OffsetDateTime at(String value) { return OffsetDateTime.parse(value); }

    @Test
    @DisplayName("11/25 원본은 실제 현재보다 과거일 때만 정오 기준으로 재현하고 경과 시간을 보존한다")
    void originalReplay() {
        var date=LiveModelTestDate.require("2026-11-25",at("2026-12-06T20:00:00+09:00"));
        assertTrue(date.historical());
        assertEquals(at("2026-11-25T12:00:00+09:00"),date.source());
        assertEquals(date.source(),date.replayNow(0L));
        assertEquals(date.source().plusNanos(1000L),date.replayNow(1999L));
        assertEquals(at("2026-11-25T12:03:00+09:00"),date.replayNow(TimeUnit.MINUTES.toNanos(3)));
        assertThrows(IllegalStateException.class,()->date.replayNow(-1L));
        assertThrows(IllegalStateException.class,()->date.replayNow(TimeUnit.HOURS.toNanos(12)));
    }

    @Test
    @DisplayName("12/06~10은 실제 KST 당일 06시 이후만 허용하고 시계를 대체하지 않는다")
    void actualDays() {
        for(String day:List.of("2026-12-06","2026-12-07","2026-12-08","2026-12-09","2026-12-10")) {
            var date=LiveModelTestDate.require(day,at(day+"T06:00:00+09:00"));
            assertFalse(date.historical());
            assertFalse(date.syntheticAfterCutoffReplay());
            assertEquals(at(day+"T06:00:00+09:00"),date.source());
            assertThrows(IllegalStateException.class,()->date.replayNow(0L));
            assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require(day,at(day+"T05:59:59+09:00")));
            assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require(day,date.source().plusDays(1)));
        }
        assertFalse(LiveModelTestDate.require("2026-12-07",at("2026-12-06T21:00:00Z")).historical());
    }

    @Test
    @DisplayName("명시된 격리 검증만 12/10 06:10 시각으로 재현하며 날짜·시간 범위를 제한한다")
    void syntheticAfterCutoffReplay() {
        var date=LiveModelTestDate.requireSyntheticAfterCutoffReplay(
                "2026-12-10",at("2026-12-10T03:20:00+09:00"));
        assertFalse(date.historical());
        assertTrue(date.syntheticAfterCutoffReplay());
        assertEquals("SYNTHETIC_AFTER_CUTOFF_REPLAY",date.clockMode());
        assertEquals(at("2026-12-10T06:10:00+09:00"),date.replayNow(0L));
        assertEquals(at("2026-12-10T06:13:00+09:00"),date.replayNow(TimeUnit.MINUTES.toNanos(3)));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.requireSyntheticAfterCutoffReplay(
                "2026-12-09",at("2026-12-09T03:20:00+09:00")));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.requireSyntheticAfterCutoffReplay(
                "2026-12-10",at("2026-12-09T14:00:00Z")));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.requireSyntheticAfterCutoffReplay(
                "2026-12-10",at("2026-12-10T06:00:00+09:00")));
    }

    @Test
    @DisplayName("미지원 날짜와 미래 원천, 11/25 당일의 역사 재현을 거절한다")
    void rejectsInvalidDates() {
        var now=at("2026-12-06T20:00:00+09:00");
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require(null,now));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require("2026-12-05",now));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require("2026-12-07",now));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require("2026-11-25",at("2026-11-25T11:59:59+09:00")));
        assertThrows(IllegalArgumentException.class,()->LiveModelTestDate.require("2026-11-25",at("2026-11-25T13:00:00+09:00")));
    }
}
