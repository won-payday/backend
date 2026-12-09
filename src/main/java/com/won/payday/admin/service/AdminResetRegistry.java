package com.won.payday.admin.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 고객별 DB fence. 활동 등록/해제는 별도 짧은 트랜잭션이며 요청이나 AI 호출 동안 DB 연결을 점유하지 않는다. */
@Component
public class AdminResetRegistry {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(AdminResetRegistry.class);
    private final JdbcTemplate jdbc;
    private final boolean active;
    private final TransactionTemplate activityTx;

    public AdminResetRegistry(JdbcTemplate jdbc,PlatformTransactionManager manager,
            @Value("${app.admin.reset-registry-active:false}") boolean active) {
        this.jdbc=jdbc;this.active=active;
        activityTx=new TransactionTemplate(manager);
        activityTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        activityTx.setTimeout(5);
    }

    public boolean active(){return active;}

    @FunctionalInterface
    public interface Activity extends AutoCloseable {
        @Override void close();
    }

    /** 외부 I/O/HTTP/대기열까지 포함한 전체 고객 작업의 활동 등록. 실패 시 해당 작업을 시작하지 않는다. */
    public Activity enter(long owner) {
        if(!active)return ()->{};
        UUID token=UUID.randomUUID();
        try {
            activityTx.executeWithoutResult(s->jdbc.query("SELECT payday_reset.begin_activity(?,?)",
                    (rs,n)->Boolean.TRUE,owner,token));
        } catch(RuntimeException blocked) { throw unavailable(); }
        return ()->{
            try {
                activityTx.executeWithoutResult(s->jdbc.query("SELECT payday_reset.end_activity(?,?)",
                        (rs,n)->Boolean.TRUE,owner,token));
            } catch(RuntimeException failed) {
                // 해제 미확인은 해당 고객의 초기화만 fail closed. TTL/자동 삭제 금지.
                LOG.warn("PAYDAY_RESET_ACTIVITY_RELEASE_UNCONFIRMED");
            }
        };
    }

    /** 같은 트랜잭션의 institution/admin 금융 쓰기 시작 전 호출. */
    public void guardTransaction(long owner) {
        if(!active)return;
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw unavailable();
        try { jdbc.query("SELECT payday_reset.guard_writer(?)",(rs,n)->Boolean.TRUE,owner); }
        catch(RuntimeException blocked){throw unavailable();}
    }

    /** 신규 합성 고객 복제와 같은 트랜잭션. 기존 고객의 임의 캡처 HTTP 경로 없음. */
    public void captureNew(long owner,LocalDate date,String catalogVersion) {
        if(!active)return;
        jdbc.query("SELECT payday_reset.capture_initial(?,?,?)",(rs,n)->Boolean.TRUE,owner,date,catalogVersion);
    }

    public long generation(long owner) {
        if(!active)return 0;
        try {
            Long value=jdbc.queryForObject("SELECT payday_reset.current_generation(?)",Long.class,owner);
            if(value==null||value<0)throw unavailable();
            return value;
        }catch(RuntimeException failure){throw unavailable();}
    }

    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
}
