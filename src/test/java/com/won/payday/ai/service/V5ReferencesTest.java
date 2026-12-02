package com.won.payday.ai.service;

import com.won.payday.global.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class V5ReferencesTest {
    @Test void 같은세션은버전이변경되어도가명을유지한다() {
        var run=UUID.randomUUID();
        var at=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var first=new V5References(1,run,1,at);
        String bank=first.register("bank",7L);
        var saved=first.serverMapping();
        var next=new V5References(1,run,2,at.plusMinutes(1));
        next.restoreMapping(saved);
        assertEquals(bank,next.register("bank",7L));
        assertNotEquals(bank,next.register("transaction",7L));
        assertThrows(BusinessException.class,()->new V5References(2,run,2,at).restoreMapping(saved));
        assertThrows(BusinessException.class,()->new V5References(1,UUID.randomUUID(),2,at).restoreMapping(saved));
        assertThrows(BusinessException.class,()->first.requireScope(1,run,1,at.plusMinutes(1)));
    }
}
