package com.won.payday.admin.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 별도 검토 운영 스키마. 기본 OFF, 한 번 사용한 배포에서는 JWT 세대 조회를 끄면 안 된다. */
@Component
public class AdminResetRegistry {
    private final JdbcTemplate jdbc;
    private final boolean active;

    public AdminResetRegistry(JdbcTemplate jdbc,
            @Value("${app.admin.reset-registry-active:false}") boolean active) {
        this.jdbc=jdbc;this.active=active;
    }

    public boolean active(){return active;}

    /** 신규 합성 고객 복제와 같은 트랜잭션. 기존 고객을 임의 캡처하는 HTTP 경로는 없다. */
    public void captureNew(long owner,LocalDate date,String catalogVersion) {
        if(!active)return;
        jdbc.query("SELECT payday_reset.capture_initial(?,?,?)",(rs,n)->Boolean.TRUE,owner,date,catalogVersion);
    }

    public long generation(long owner) {
        if(!active)return 0;
        Long value=jdbc.queryForObject("""
                SELECT coalesce((SELECT CASE WHEN b.login_id=u.login_id AND b.user_created_at=u.created_at
                    THEN b.generation ELSE -1 END
                  FROM payday_reset.baseline b JOIN public.users u ON u.id=b.owner_id
                  WHERE b.owner_id=?),0)
                """,Long.class,owner);
        if(value==null||value<0)throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return value;
    }
}
