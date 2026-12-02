package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.domain.FinanceAccessRequest;
import com.won.payday.mydata.repository.FinanceAccessRequestRepository;
import com.won.payday.mydata.service.MockSourceReplay;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 동의와 같은 고객 잠금 트랜잭션에서 최초 설정/정기지출 요청 지문만 저장한다. */
@Component
@RequiredArgsConstructor
public class SetupReceipts {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FinanceAccessRequestRepository journal;
    private final JdbcTemplate jdbc;

    public static String hash(Object input) { return MockSourceReplay.sha256(JSON.writeValueAsString(input)); }

    public static String keyHash(String key) {
        if(key==null || key.isBlank() || key.length()>128) throw new BusinessException(ErrorCode.INVALID_INPUT);
        return MockSourceReplay.sha256(key);
    }

    public Optional<FinanceAccessRequest> existing(long owner,String operation,String key,String fingerprint) {
        var result=journal.findByUserIdAndOperationAndRequestKeyHash(owner,operation,keyHash(key));
        if(result.isPresent()&&!fingerprint.equals(result.orElseThrow().getRequestFingerprint()))
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        return result;
    }

    public void save(long owner,String operation,String key,String fingerprint,Map<String,?> payload) {
        OffsetDateTime now=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        journal.saveAndFlush(FinanceAccessRequest.create(owner,operation,null,keyHash(key),fingerprint,
                UUID.randomUUID(),JSON.writeValueAsString(payload),now));
    }

    /** 설정 변경은 새 불변 이벤트로 기록한다. 이전 값으로 돌아와도 완료 지문을 재사용할 수 없다. */
    public void invalidateCompletion(long owner) {
        if(journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,"ONBOARDING").isEmpty()) return;
        String event=UUID.randomUUID().toString();
        save(owner,"ONBOARDING","internal-invalidation-"+event,hash(event),
                Map.of("completed",false,"event","SETUP_INVALIDATED"));
    }

    public long setupRevision(long owner) {
        return jdbc.queryForObject("""
                SELECT COALESCE(max(id),0) FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING' AND payload_json->>'event'='SETUP_INVALIDATED'
                """,Long.class,owner);
    }

    public boolean completed(long owner,String fingerprint) {
        return journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,"ONBOARDING")
            .map(r->r.getRequestFingerprint().equals(fingerprint)
                && Boolean.TRUE.equals(JSON.readValue(r.getPayloadJson(),Map.class).get("completed"))).orElse(false);
    }
}
