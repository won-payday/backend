package com.won.payday.member.service;

import com.won.payday.admin.service.AdminRealtimeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 고객 잠금을 획득한 변경 트랜잭션에서만 호출한다. 적용된 영구 계획은 건드리지 않는다. */
@Component
public class SetupMutationService {
    // 직접 생성 테스트/슬라이스에서는 선택 기능을 생략할 수 있다.
    private final ObjectProvider<AdminRealtimeService> adminRealtime;
    private final JdbcTemplate jdbc;
    private final SetupReceipts receipts;

    public SetupMutationService(JdbcTemplate jdbc, SetupReceipts receipts) {
        this(jdbc, receipts, null);
    }

    @Autowired
    public SetupMutationService(JdbcTemplate jdbc, SetupReceipts receipts,
            ObjectProvider<AdminRealtimeService> adminRealtime) {
        this.adminRealtime = adminRealtime;
        this.jdbc = jdbc;
        this.receipts = receipts;
    }

    /** 표시명 저장 전 유효한 구 완료 지문만 보존한다. 미완료 고객의 완료를 새로 만들지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void preserveDisplayOnlyCompletion(long owner,String syncId) {
        var fingerprints=receipts.onboardingFingerprints(owner,syncId);
        receipts.upgradeLegacyCompletion(owner,syncId,fingerprints);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidateAnalysis(long owner) {
        receipts.invalidateCompletion(owner);
        invalidateSessions(owner);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidateSessions(long owner) {
        invalidateSessionsAt(owner,null);
    }

    /** 새 원천 발행에서 검증한 실제 DB 시각을 같은 고객 잠금 안에서 재사용한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidateSessionsAt(long owner,OffsetDateTime observedAt) {
        // #22의 CAS와 동일한 업무 버전/잠금 버전 증가. 이전 작업 토큰과 후보를 폐기한다.
        // 유효기간은 연장하지 않는다. 이미 만료된 세션은 청소 경로의 책임이다.
        int changed=jdbc.update("""
                WITH stamp AS (SELECT COALESCE(CAST(? AS timestamptz),clock_timestamp()) AS now)
                UPDATE analysis_session a
                SET data_version=a.data_version+1, lock_version=a.lock_version+1,
                    status='BLOCKED',
                    session_data=jsonb_strip_nulls(jsonb_build_object('setupInvalidated',true,
                        'input',a.session_data->'input','snapshotId',a.session_data->'snapshotId',
                        'createReceipts',a.session_data->'createReceipts',
                        'startReceipts',a.session_data->'startReceipts')),
                    work_token=NULL, work_expires_at=NULL, updated_at=stamp.now
                FROM stamp
                WHERE a.user_id=? AND a.created_at<=stamp.now AND a.expires_at>stamp.now
                """,observedAt,owner);
        if (changed>0) AdminRealtimeService.changedFrom(adminRealtime);
    }
}
