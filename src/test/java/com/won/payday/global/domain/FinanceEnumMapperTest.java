package com.won.payday.global.domain;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.won.payday.global.domain.FinanceEnums.*;
import static com.won.payday.global.domain.FinanceEnumMapper.*;

class FinanceEnumMapperTest {
    @Test void v5RoleRoundTrip() {
        assertEquals("wibee", toWireRole(PersonaRole.WIBEE));
        assertEquals("dooji", toWireRole(PersonaRole.DOOJI));
        for (var role : PersonaRole.values()) assertEquals(role, fromWireRole(toWireRole(role)));
        assertThrows(IllegalArgumentException.class, () -> fromWireRole("supervisor"));
        assertThrows(IllegalArgumentException.class, () -> fromWireRole("wibi"));
    }
    @Test void executionAndApprovalStatesAreMappedWithoutChangingMeaning() {
        assertEquals("APPROVED", toRestPlanStatus(PlanStatus.CONFIRMED));
        assertEquals("SUCCEEDED", toRestExecutionStatus(ExecutionStatus.EXECUTED));
        assertEquals("PARTIALLY_SUCCEEDED", toRestExecutionStatus(ExecutionStatus.PARTIALLY_EXECUTED));
        assertEquals("PENDING", toRestExecutionStatus(ExecutionStatus.PENDING));
    }
    @Test void providerCodes() {
        assertEquals(AccumulationType.FIXED, fromFssAccumulation("S"));
        assertEquals(AccumulationType.FLEXIBLE, fromFssAccumulation("F"));
        assertEquals(AccumulationType.UNKNOWN, fromFssAccumulation(null));
    }
}
