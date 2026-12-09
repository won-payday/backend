package com.won.payday.ai.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class V5ReferencesTest {
    @Test
    @DisplayName("같은 세션은 버전이 변경되어도 가명을 유지하고 다른 세션을 차단한다")
    void sameSessionRetainsReferencesAcrossVersions() {
        var run=UUID.randomUUID();
        var at=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var first=new V5References(1,run,1,at);
        String bank=first.register("bank",7L);
        var saved=first.serverMapping();
        var next=new V5References(1,run,2,at.plusMinutes(1));
        next.restoreMapping(saved);
        assertEquals(bank,next.register("bank",7L));
        assertNotEquals(bank,next.register("transaction",7L));
        assertThrows(IllegalStateException.class,()->new V5References(2,run,2,at).restoreMapping(saved));
        assertThrows(IllegalStateException.class,()->new V5References(1,UUID.randomUUID(),2,at).restoreMapping(saved));
        assertThrows(IllegalStateException.class,()->first.requireScope(1,run,1,at.plusMinutes(1)));
    }

    @Test
    @DisplayName("견적 유효기간은 내부 세션에만 기록하고 새 검산에서 다시 확인한다")
    void quoteDeadlinePersistenceAndRevalidation() {
        var run=UUID.randomUUID();
        var at=OffsetDateTime.parse("2026-12-07T06:00:00+09:00");
        var refs=new V5References(1,run,1,at);
        String quote=refs.register("quote",7L);
        var expires=at.plusHours(17);
        refs.liveQuote(quote,expires);
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var saved=json.readValue(json.writeValueAsString(refs.save()),V5References.Saved.class);
        assertTrue(expires.isEqual(saved.liveQuoteDeadlines().get(quote)));
        assertEquals(refs.save().liveQuoteDeadlines(),refs.fork().save().liveQuoteDeadlines());
        var restored=new V5References(1,run,1,at);
        restored.restore(saved);
        assertEquals(quote,restored.ref("quote",7L));
        assertTrue(restored.save().liveQuoteDeadlines().isEmpty());
        assertThrows(IllegalStateException.class,()->refs.liveQuote(quote,expires.plusSeconds(1)));
    }
}
