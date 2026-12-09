package com.won.payday.member.service;

import com.won.payday.admin.service.AdminRealtimeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.domain.FinanceAccessRequest;
import com.won.payday.mydata.repository.FinanceAccessRequestRepository;
import com.won.payday.mydata.service.MockSourceReplay;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 동의와 같은 고객 잠금 트랜잭션에서 최초 설정/정기지출 요청 지문만 저장한다. */
@Component
public class SetupReceipts {
    // 직접 생성 테스트/슬라이스에서는 선택 기능을 생략할 수 있다.
    private final ObjectProvider<AdminRealtimeService> adminRealtime;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FinanceAccessRequestRepository journal;
    private final JdbcTemplate jdbc;

    public SetupReceipts(FinanceAccessRequestRepository journal, JdbcTemplate jdbc) {
        this(journal, jdbc, null);
    }

    @Autowired
    public SetupReceipts(FinanceAccessRequestRepository journal, JdbcTemplate jdbc,
            ObjectProvider<AdminRealtimeService> adminRealtime) {
        this.adminRealtime = adminRealtime;
        this.journal = journal;
        this.jdbc = jdbc;
    }

    public static String hash(Object input) { return MockSourceReplay.sha256(JSON.writeValueAsString(input)); }

    public static String keyHash(String key) {
        IdempotencyKey.requireValid(key);
        return MockSourceReplay.sha256(key);
    }

    public Optional<FinanceAccessRequest> existing(long owner,String operation,String key,String fingerprint) {
        var result=journal.findByUserIdAndOperationAndRequestKeyHash(owner,operation,keyHash(key));
        if(result.isPresent()&&!fingerprint.equals(result.orElseThrow().getRequestFingerprint()))
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        return result;
    }

    /** 신규 지문은 표시 회사명과 그 변경으로 갱신되는 감사 시각만 제외한다. */
    public record OnboardingFingerprints(String current, List<String> legacy) {
        boolean matches(String value) {
            return current.equals(value) || legacy.contains(value);
        }
    }

    public OnboardingFingerprints onboardingFingerprints(long owner,String syncId) {
        var common=List.of(
            digest("expense_schedule x","x.user_id","to_jsonb(x)",owner),
            digest("planned_cashflow x","x.user_id","to_jsonb(x)",owner),
            digest("bank_transaction x JOIN bank_account a ON a.id=x.account_id","a.user_id",
                "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included,x.expense_schedule_id)",owner),
            digest("card_usage x JOIN card a ON a.id=x.card_id","a.user_id",
                "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included)",owner),
            digest("transaction_match x JOIN bank_transaction b ON b.id=x.bank_transaction_id JOIN bank_account a ON a.id=b.account_id",
                "a.user_id","to_jsonb(x)",owner));
        long revision=setupRevision(owner);
        String current=onboardingHash("onboarding-v3",syncId,revision,
                digest("payday_setting x","x.user_id","to_jsonb(x) - 'company_display_name' - 'updated_at'",owner),common);
        // 현재 v2와 #155 컬럼 추가 전 v2의 정확한 원본 지문만 호환한다.
        String legacy=onboardingHash("onboarding-v2",syncId,revision,
                digest("payday_setting x","x.user_id","to_jsonb(x)",owner),common);
        String beforeDisplayColumn=onboardingHash("onboarding-v2",syncId,revision,
                digest("payday_setting x","x.user_id","to_jsonb(x) - 'company_display_name'",owner),common);
        return new OnboardingFingerprints(current,List.of(legacy,beforeDisplayColumn));
    }

    private static String onboardingHash(String version,String syncId,long revision,String setting,List<String> common) {
        var parts=new ArrayList<Object>(List.of(version,syncId,revision,setting));
        parts.addAll(common);
        return hash(parts);
    }

    // 테이블·식은 서버 고정 상수이며 고객 ID는 바인딩한다.
    private String digest(String from,String ownerColumn,String fields,long owner) {
        return jdbc.queryForObject("SELECT encode(sha256(convert_to(COALESCE(jsonb_agg("+fields+
            " ORDER BY x.id)::text,'[]'),'UTF8')),'hex') FROM "+from+" WHERE "+ownerColumn+"=?",String.class,owner);
    }

    public Optional<FinanceAccessRequest> existingOnboarding(long owner,String key,OnboardingFingerprints fingerprints) {
        var result=journal.findByUserIdAndOperationAndRequestKeyHash(owner,"ONBOARDING",keyHash(key));
        if(result.isEmpty()) return result;
        var receipt=result.orElseThrow();
        String previous=receipt.getRequestFingerprint();
        if(!isCompleted(receipt) || (!fingerprints.matches(previous) && !legacyAlias(owner,previous,fingerprints.current())))
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        return result;
    }

    private boolean legacyAlias(long owner,String previous,String current) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING' AND request_fingerprint=?
                  AND payload_json->>'event'='ONBOARDING_FINGERPRINT_UPGRADED'
                  AND payload_json->'completed'='true'::jsonb
                  AND jsonb_exists(payload_json->'legacyFingerprints',?))
                """,Boolean.class,owner,current,previous));
    }

    /** 고객 잠금 안에서 현재 v2 완료가 증명될 때만 v3 불변 증빙을 추가한다. */
    public void upgradeLegacyCompletion(long owner,String syncId,OnboardingFingerprints fingerprints) {
        var latest=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,"ONBOARDING");
        if(latest.isEmpty()) return;
        var receipt=latest.orElseThrow();
        if(!isCompleted(receipt) || !fingerprints.legacy().contains(receipt.getRequestFingerprint())) return;
        // 기존 고객 완료 시각/요청은 수정하지 않는다. 이전 유효 지문은 같은 v3 상태에서만 멱등 재전송 가능하다.
        save(owner,"ONBOARDING","internal-fingerprint-"+UUID.randomUUID(),fingerprints.current(),
                Map.of("completed",true,"syncId",syncId,"event","ONBOARDING_FINGERPRINT_UPGRADED",
                        "legacyFingerprints",fingerprints.legacy()));
    }

    public void save(long owner,String operation,String key,String fingerprint,Map<String,?> payload) {
        OffsetDateTime now=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        journal.saveAndFlush(FinanceAccessRequest.create(owner,operation,null,keyHash(key),fingerprint,
                UUID.randomUUID(),JSON.writeValueAsString(payload),now));
        if ("ONBOARDING".equals(operation)) AdminRealtimeService.changedFrom(adminRealtime);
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

    /** 최초 고객 완료만 사용한다. 재완료/모의 실행 갱신은 입금 판정 경계를 이동시키지 않는다. */
    public OffsetDateTime firstCompletedAt(long owner) {
        return jdbc.queryForObject("""
                SELECT min(created_at) FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING'
                  AND payload_json->'completed'='true'::jsonb
                  AND payload_json->>'event' IS NULL
                """,(rs,n)->rs.getObject(1,OffsetDateTime.class),owner);
    }

    public static boolean isNewSalary(OffsetDateTime creditedAt, OffsetDateTime firstCompletedAt) {
        return creditedAt != null && firstCompletedAt != null && creditedAt.isAfter(firstCompletedAt);
    }

    private static boolean isCompleted(FinanceAccessRequest receipt) {
        return Boolean.TRUE.equals(JSON.readValue(receipt.getPayloadJson(),Map.class).get("completed"));
    }

    public boolean completed(long owner,String fingerprint) {
        return journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,"ONBOARDING")
            .map(r->r.getRequestFingerprint().equals(fingerprint) && isCompleted(r)).orElse(false);
    }

    public boolean completed(long owner,OnboardingFingerprints fingerprints) {
        return journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,"ONBOARDING")
            .map(r->fingerprints.matches(r.getRequestFingerprint()) && isCompleted(r)).orElse(false);
    }
}
