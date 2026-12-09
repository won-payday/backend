package com.won.payday.ai.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StudentAnalysisAccessTest {
    @Test
    @DisplayName("학생 고정 분석 ON/OFF 및 예약 ID는 일반 실모델 권한으로 우회하지 않는다")
    void separatesStudentAndPaid() {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(),eq(String.class),eq(1L))).thenReturn("STUDENT");
        when(jdbc.queryForObject(anyString(),eq(String.class),eq(2L))).thenReturn("NORMAL");
        when(jdbc.queryForObject(anyString(),eq(String.class),eq(3L))).thenReturn("RESERVED");
        when(jdbc.queryForObject(anyString(),eq(String.class),eq(4L))).thenThrow(new EmptyResultDataAccessException(1));
        var on=new StudentAnalysisAccess(jdbc,true);
        var off=new StudentAnalysisAccess(jdbc,false);
        assertTrue(on.fixedMode(1L));
        assertEquals(ErrorCode.AI_DISABLED,assertThrows(BusinessException.class,()->off.fixedMode(1L)).getErrorCode());
        assertFalse(on.fixedMode(2L));
        assertDoesNotThrow(()->on.requirePaidAllowed(2L));
        for(long owner : new long[]{1L,3L,4L,0L}) {
            assertEquals(ErrorCode.AI_ACCESS_DENIED,assertThrows(BusinessException.class,()->on.requirePaidAllowed(owner)).getErrorCode());
        }
        for(long owner : new long[]{3L,4L,0L}) {
            assertEquals(ErrorCode.AI_ACCESS_DENIED,assertThrows(BusinessException.class,()->on.fixedMode(owner)).getErrorCode());
        }
    }
}
