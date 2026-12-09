package com.won.payday.ai.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 학생 QR 가입의 제한된 분석 경로. 인증 고객 ID와 소유 모의 원천을 DB에서 확인한다.
 * 예약 ID는 실모델 거절에만 사용하며, 관리자 권한이나 행사 참여 증빙으로 사용하지 않는다.
 * 기존 STU 충돌이 없는지 운영 승인 전에 점검해야 한다.
 */
@Component
public final class StudentAnalysisAccess {
    private final JdbcTemplate jdbc;
    private final boolean fixedEnabled;

    public StudentAnalysisAccess(JdbcTemplate jdbc,
            @Value("${app.ai.student-fixed-enabled:false}") boolean fixedEnabled) {
        this.jdbc = jdbc;
        this.fixedEnabled = fixedEnabled;
    }

    private enum Kind { NORMAL, STUDENT, RESERVED }

    private Kind kind(long owner) {
        if (owner <= 0) throw denied();
        try {
            String value = jdbc.queryForObject("""
                    SELECT CASE WHEN u.login_id LIKE 'STU%' THEN
                        CASE WHEN u.login_id ~ '^STU[A-Z0-9]{1,7}$' AND EXISTS (
                            SELECT 1 FROM bank_account b WHERE b.user_id=u.id
                            AND b.source_account_key=concat('SG',u.id,'-P01-B001')
                        ) THEN 'STUDENT' ELSE 'RESERVED' END
                        ELSE 'NORMAL' END
                    FROM users u WHERE u.id=?
                    """, String.class, owner);
            if (value == null) throw denied();
            return switch (value) {
                case "NORMAL" -> Kind.NORMAL;
                case "STUDENT" -> Kind.STUDENT;
                case "RESERVED" -> Kind.RESERVED;
                default -> throw denied();
            };
        } catch (DataAccessException unavailable) {
            // 고객 분류 실패를 일반 고객으로 간주하지 않는다.
            throw denied();
        }
    }

    /** 일반 고객은 기존 승인 경로, 학생은 명시적 ON일 때만 고정 분석으로 제한한다. */
    public boolean fixedMode(long owner) {
        return switch (kind(owner)) {
            case NORMAL -> false;
            case STUDENT -> {
                if (!fixedEnabled) throw new BusinessException(ErrorCode.AI_DISABLED);
                yield true;
            }
            case RESERVED -> throw denied();
        };
    }

    /** 실제 공급자 전송의 독립적인 제한. 잘못된 승인 목록에도 학생을 허용하지 않는다. */
    public void requirePaidAllowed(long owner) {
        if (kind(owner) != Kind.NORMAL) throw denied();
    }

    private static BusinessException denied() {
        return new BusinessException(ErrorCode.AI_ACCESS_DENIED);
    }
}
