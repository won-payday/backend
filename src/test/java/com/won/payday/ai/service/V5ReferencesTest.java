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
}
