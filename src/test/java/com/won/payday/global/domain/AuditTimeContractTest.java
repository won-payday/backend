package com.won.payday.global.domain;

import java.time.OffsetDateTime;
import com.won.payday.ai.domain.AnalysisSession;
import jakarta.persistence.EntityListeners;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.won.payday.global.config.JpaConfig;
import static org.junit.jupiter.api.Assertions.*;

class AuditTimeContractTest {
    @Test void fieldsMatchReviewDdl() throws Exception {
        assertEquals(OffsetDateTime.class, CreatedTimeEntity.class.getDeclaredField("createdAt").getType());
        assertEquals(OffsetDateTime.class, UpdatedTimeEntity.class.getDeclaredField("updatedAt").getType());
        assertEquals(OffsetDateTime.class, BaseTimeEntity.class.getDeclaredField("updatedAt").getType());
        assertEquals(CreatedTimeEntity.class, BaseTimeEntity.class.getSuperclass());
        assertInstanceOf(OffsetDateTime.class, new JpaConfig().auditDateTimeProvider().getNow().orElseThrow());
    }
    @Test
    @DisplayName("분석 세션의 시간 컬럼은 일반 Auditing 대신 서비스가 직접 관리한다")
    void analysisSessionManagesBusinessTimeExplicitly() throws Exception {
        assertFalse(CreatedTimeEntity.class.isAssignableFrom(AnalysisSession.class));
        assertFalse(UpdatedTimeEntity.class.isAssignableFrom(AnalysisSession.class));
        assertFalse(BaseTimeEntity.class.isAssignableFrom(AnalysisSession.class));
        assertNull(AnalysisSession.class.getAnnotation(EntityListeners.class));
        for (String field : java.util.List.of("createdAt", "updatedAt", "expiresAt", "absoluteExpiresAt", "workExpiresAt")) {
            var time = AnalysisSession.class.getDeclaredField(field);
            assertEquals(OffsetDateTime.class, time.getType(), field);
            assertNull(time.getAnnotation(org.springframework.data.annotation.CreatedDate.class), field);
            assertNull(time.getAnnotation(org.springframework.data.annotation.LastModifiedDate.class), field);
        }
    }
}
