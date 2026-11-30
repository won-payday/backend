package com.won.payday.global.domain;

import java.time.OffsetDateTime;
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
}
