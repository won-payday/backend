package com.won.payday.mydata.service;

import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.global.domain.FinanceEnums.FinanceConnectionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.dto.EntryData;
import com.won.payday.mydata.domain.FinanceAccessRequest;
import com.won.payday.mydata.domain.FinanceConnection;
import com.won.payday.mydata.dto.MydataDtos.Assets;
import com.won.payday.mydata.dto.MydataDtos.Grant;
import com.won.payday.mydata.dto.MydataDtos.GrantResult;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import com.won.payday.mydata.dto.MydataDtos.Receipt;
import com.won.payday.mydata.dto.MydataDtos.ScopeResult;
import com.won.payday.mydata.dto.MydataDtos.State;
import com.won.payday.mydata.dto.MydataDtos.Status;
import com.won.payday.mydata.dto.MydataDtos.Sync;
import com.won.payday.mydata.dto.MydataDtos.SyncInput;
import com.won.payday.mydata.dto.TermsDtos;
import com.won.payday.mydata.repository.FinanceAccessRequestRepository;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.transaction.classify.TransactionAutoClassifier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.json.JsonMapper;

/** #16 모의 연결·조회 접수. 동일 고객 잠금 아래 변경 및 멱등 기록을 함께 저장한다. */
@Service
@RequiredArgsConstructor
public class MockMydataService implements MydataOperations {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONSENT = "CONSENT";
    private static final String SYNC = "SYNC";
    private final PaydayUserRepository users;
    private final FinanceConnectionRepository connections;
    private final FinanceAccessRequestRepository journal;
    private final JdbcTemplate jdbc;
    private final MockMydataPolicy policy;
    private final MockSourceReplay replay;
    private final MockAssetReader assets;
    private final SetupMutationService mutations;
    private final EntityManager entityManager;
    private final TermsCatalog terms;
    private final ServiceTermsConsent serviceTerms;
    private final TransactionAutoClassifier autoClassifier;

    // 조회 근거와 현재 동의 세대를 함께 저장하고, 응답에는 내부 근거 ID를 포함하지 않는다.
    public record Snapshot(String syncId, String parentId, String rootId,
                           List<String> consentIds, Map<String,Proof> proofs) {}

    private record InstitutionEvidence(GrantResult receipt,TermsDtos.Document document) {}

    private static InstitutionEvidence institutionEvidence(FinanceAccessRequest row) {
        if(JSON.readTree(row.getPayloadJson()).has("receipt"))
            return JSON.readValue(row.getPayloadJson(),InstitutionEvidence.class);
        return new InstitutionEvidence(read(row,GrantResult.class),null);
    }

    @Transactional
    @Override
    public Receipt<GrantResult> grant(long owner, String key, Grant input) {
        if(input==null || input.accepted()==null) throw bad(ErrorCode.INVALID_INPUT);
        // 새 계약의 철회는 금융 원천 장애와 별개로 접수한다.
        SourceRead read=terms.enforced()&&!input.accepted()?null:begin(owner,key);
        if(read==null) {
            keyHash(key);
            users.lockAuthenticatedCustomer(owner).orElseThrow(()->bad(ErrorCode.UNAUTHORIZED));
        }
        OffsetDateTime now=read==null?dbNow():read.now();
        if(terms.enforced()) {
            if(input.institution()==null) throw bad(ErrorCode.INVALID_INPUT);
            // v2에서는 먼저 현재 문서와 대조해 버전/해시 충돌을 scope 오류와 구분한다.
            terms.requireDocument(input.institution().name(),input.termsVersion(),input.documentHash());
        }
        List<String> scopes=policy.validateGrant(input.institution(),input.scopes(),input.termsVersion());
        if(terms.enforced()) {
            if(input.accepted()&&serviceTerms.activeRevision(owner,now).isEmpty())
                throw bad(ErrorCode.CONSENT_REQUIRED);
        } else if(input.documentHash()!=null) throw bad(ErrorCode.INVALID_SCOPE);
        var normalized=new Grant(input.institution(),scopes,input.accepted(),input.termsVersion(),input.documentHash());
        String hash=keyHash(key), fingerprint=fingerprint(normalized);
        var existing=journal.findByUserIdAndOperationAndRequestKeyHash(owner,CONSENT,hash);
        if(existing.isPresent()) {
            requireSame(existing.orElseThrow(),fingerprint);
            if(read!=null) requireSameSource(read);
            return new Receipt<>(institutionEvidence(existing.orElseThrow()).receipt(),true);
        }
        String code=input.institution().code();
        var rows=connections.findAllOwnedByUserId(owner);
        FinanceConnection connection=rows.stream().filter(r->code.equals(r.getInstitutionCode())).findFirst()
                .orElseGet(()->FinanceConnection.forCustomer(owner,code));
        UUID ref=UUID.randomUUID();
        OffsetDateTime expiry=null;
        if(input.accepted()) {
            expiry=policy.expiry(now);
            connection.setStatus(FinanceConnectionStatus.CONNECTED);
            connection.setConsentedAt(now);
            connection.setRevokedAt(null);
            connection.setConsentScopes(JSON.writeValueAsString(scopes));
            connection.setTermsVersion(input.termsVersion());
            connection.setConsentExpiresAt(expiry);
        } else if(connection.getConsentedAt()!=null) {
            connection.setStatus(FinanceConnectionStatus.REVOKED);
            connection.setRevokedAt(now.isBefore(connection.getConsentedAt())?connection.getConsentedAt():now);
        } else {
            connection.setStatus(FinanceConnectionStatus.NOT_CONNECTED);
        }
        connections.saveAndFlush(connection);
        var data=new GrantResult("consent_"+ref,input.institution(),input.accepted(),scopes,input.termsVersion(),
                expiry==null?null:expiry.toString(),input.documentHash());
        Object evidence=terms.enforced()?new InstitutionEvidence(data,terms.document(input.institution().name())):data;
        save(owner,CONSENT,code,hash,fingerprint,ref,evidence,now);
        if(terms.enforced()) mutations.invalidateAnalysis(owner);
        else mutations.invalidateSessions(owner);
        if(read!=null) requireSameSource(read);
        return new Receipt<>(data,false);
    }

    @Transactional
    @Override
    public Receipt<Sync> sync(long owner,String key,SyncInput input) {
        var read=begin(owner,key);
        OffsetDateTime now=read.now();
        if(input==null || input.consentIds()==null || input.consentIds().size()!=3
                || input.consentIds().stream().anyMatch(Objects::isNull)
                || input.consentIds().stream().distinct().count()!=3
                || (input.retryOfSyncId()==null)!=(input.retryScopes()==null)) throw bad(ErrorCode.INVALID_INPUT);
        List<String> consentIds=input.consentIds().stream().sorted().toList();
        List<String> retryScopes=input.retryScopes();
        if(retryScopes!=null && (retryScopes.isEmpty() || retryScopes.size()>MockMydataPolicy.Scope.values().length
                || retryScopes.stream().anyMatch(Objects::isNull)
                || retryScopes.stream().distinct().count()!=retryScopes.size())) throw bad(ErrorCode.INVALID_INPUT);
        if(retryScopes!=null) retryScopes=retryScopes.stream().sorted().toList();
        var normalized=new SyncInput(consentIds,input.retryOfSyncId(),retryScopes);
        String hash=keyHash(key), fingerprint=fingerprint(normalized);
        var previous=journal.findByUserIdAndOperationAndRequestKeyHash(owner,SYNC,hash);
        if(previous.isPresent()) {
            requireSame(previous.orElseThrow(),fingerprint);
            Snapshot snapshot=read(previous.orElseThrow(),Snapshot.class);
            requireCurrent(owner,now,snapshot.consentIds());
            Sync result=currentResult(snapshot,replay.snapshot(owner,read.sourceAsOf()));
            requireCurrent(owner,dbNow(),snapshot.consentIds());
            requireSameSource(read);
            return new Receipt<>(result,true);
        }
        requireCurrent(owner,now,consentIds);
        Map<String,Proof> current=replay.snapshot(owner,read.sourceAsOf());
        Map<String,Proof> cumulative=new LinkedHashMap<>();
        UUID ref=UUID.randomUUID();
        String syncId="sync_"+ref,root=syncId,parent=null;
        if(input.retryOfSyncId()!=null) {
            var parentRow=findSync(owner,input.retryOfSyncId());
            var latest=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,SYNC).orElseThrow();
            if(!latest.getId().equals(parentRow.getId())) throw bad(ErrorCode.SYNC_CONFLICT);
            Snapshot old=read(parentRow,Snapshot.class);
            if(!old.consentIds().equals(consentIds)) throw bad(ErrorCode.CONSENT_REQUIRED);
            parent=old.syncId(); root=old.rootId();
            for(var entry:old.proofs().entrySet()) {
                Proof prior=entry.getValue(), fresh=current.get(entry.getKey());
                if(prior.complete() && !sameProof(prior,fresh)) throw bad(ErrorCode.SYNC_CONFLICT);
                cumulative.put(entry.getKey(),prior);
            }
            for(String scope:retryScopes) {
                var candidate=MockMydataPolicy.Scope.byKey(scope);
                Proof prior=cumulative.get(candidate.key);
                if(prior==null || !retryable(prior.result().status())) throw bad(ErrorCode.INVALID_SCOPE);
                cumulative.put(candidate.key,current.get(candidate.key));
            }
        } else cumulative.putAll(current);
        var snapshot=new Snapshot(syncId,parent,root,consentIds,cumulative);
        requireCurrent(owner,dbNow(),consentIds);
        save(owner,SYNC,null,hash,fingerprint,ref,snapshot,now);
        // 새 조회에서만 자동 분류한다(재전송 분기 제외). 분류·연결 컬럼은 조회 증빙 digest 밖이다.
        autoClassifier.run(owner,read.sourceAsOf().atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate());
        mutations.invalidateSessions(owner);
        // 외부 호출 없는 짧은 모의 재생은 접수 트랜잭션 안에서 종결한다.
        // 202는 접수 확인만 의미하며 GET에서 저장된 완료/부분/실패 결과를 읽는다.
        requireSameSource(read);
        return new Receipt<>(new Sync(syncId,State.QUEUED,List.of()),false);
    }

    @Transactional
    @Override
    public Sync getSync(long owner,String id) {
        var read=begin(owner,null);
        OffsetDateTime now=read.now();
        Snapshot snap=read(findSync(owner,id),Snapshot.class);
        requireCurrent(owner,now,snap.consentIds());
        Sync result=currentResult(snap,replay.snapshot(owner,read.sourceAsOf()));
        requireCurrent(owner,dbNow(),snap.consentIds());
        requireSameSource(read);
        return result;
    }

    @Transactional
    @Override
    public Assets getAssets(long owner) {
        var read=begin(owner,null);
        OffsetDateTime now=read.now();
        var active=currentConsentIds(owner,now);
        if(active.size()!=3) throw bad(ErrorCode.CONSENT_REQUIRED);
        var latest=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,SYNC);
        if(latest.isEmpty()) return assets.empty();
        Snapshot snap=read(latest.orElseThrow(),Snapshot.class);
        if(!snap.consentIds().equals(active)) return assets.empty();
        Map<String,Proof> current=replay.snapshot(owner,read.sourceAsOf());
        Map<String,Proof> valid=validProofs(snap,current);
        Assets result=assets.read(owner,valid,now);
        // 다른 업무에서 원천을 변경했다면 불일치 결과를 노출하지 않는다.
        if(!current.equals(replay.snapshot(owner,read.sourceAsOf()))) throw bad(ErrorCode.SYNC_CONFLICT);
        requireCurrent(owner,dbNow(),active);
        requireSameSource(read);
        return result;
    }

    public boolean enabled() { return policy.enabled(); }

    @Transactional
    public EntryData entry(long owner) {
        var read=begin(owner,null);
        OffsetDateTime now=read.now();
        var active=currentConsentIds(owner,now);
        if(active.size()!=3) return new EntryData(EntryData.Next.CONNECT,false);
        var latest=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,SYNC);
        if(latest.isEmpty()) return new EntryData(EntryData.Next.CONNECT,false);
        Snapshot snapshot=read(latest.orElseThrow(),Snapshot.class);
        if(!snapshot.consentIds().equals(active) ||
                state(validProofs(snapshot,replay.snapshot(owner,read.sourceAsOf())))!=State.COMPLETED)
            return new EntryData(EntryData.Next.CONNECT,false);
        if(!active.equals(currentConsentIds(owner,dbNow()))) return new EntryData(EntryData.Next.CONNECT,false);
        requireSameSource(read);
        return new EntryData(EntryData.Next.SETTINGS,false);
    }

    /**
     * 후속 업무가 같은 고객·같은 최신 조회 그룹으로 검증 자료를 읽을 때 사용하는 내부 계약.
     * sourceAsOf는 합성 금융 원천의 기준시각이며 실제 동의 유효성 검사 시각과 다르다.
     * REST/LLM에는 직접 노출하지 않으며 최초 설정 또는 분석 승인 자체를 뜻하지 않는다.
     */
    public record VerifiedSync(long owner, String syncId, OffsetDateTime sourceAsOf,
                               Map<String,Proof> proofs) {
        public VerifiedSync { proofs=Map.copyOf(proofs); }
        @Override public String toString() { return "VerifiedSync[redacted]"; }
    }

    // 호출부는 인증 고객의 작업 트랜잭션 안에서 검증 자료를 읽고 고객 잠금을 유지한다.
    @Transactional(propagation=Propagation.MANDATORY)
    public VerifiedSync requireVerifiedSync(long owner) {
        return verifyComplete(owner,begin(owner,null));
    }

    /** 급여 상세는 일시 장애에도 한도를 미확인으로 표시할 수 있다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VerifiedSync> findVerifiedSync(long owner) {
        try {
            return findVerifiedSyncOrThrowIfUnavailable(owner);
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.TEMPORARILY_UNAVAILABLE) return Optional.empty();
            throw e;
        }
    }

    /** 기관 이벤트는 검증 서비스가 일시 중단되면 판정을 저장하지 않고 재시도를 받는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VerifiedSync> findVerifiedSyncOrThrowIfUnavailable(long owner) {
        try {
            return Optional.of(verifyComplete(owner, begin(owner, null)));
        } catch (BusinessException e) {
            return switch (e.getErrorCode()) {
                case SETUP_INCOMPLETE, CONSENT_REQUIRED, SYNC_CONFLICT -> Optional.empty();
                default -> throw e;
            };
        }
    }

    private VerifiedSync verifyComplete(long owner,SourceRead read) {
        OffsetDateTime now=read.now();
        List<String> active=currentConsentIds(owner,now);
        if(active.size()!=3) throw bad(ErrorCode.CONSENT_REQUIRED);
        var row=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,SYNC)
                .orElseThrow(()->bad(ErrorCode.SETUP_INCOMPLETE));
        Snapshot snap=read(row,Snapshot.class);
        if(!snap.consentIds().equals(active)) throw bad(ErrorCode.SETUP_INCOMPLETE);
        var valid=validProofs(snap,replay.snapshot(owner,read.sourceAsOf()));
        if(state(valid)!=State.COMPLETED) throw bad(ErrorCode.SETUP_INCOMPLETE);
        requireCurrent(owner,dbNow(),active);
        requireSameSource(read);
        return new VerifiedSync(owner,snap.syncId(),read.sourceAsOf(),valid);
    }

    /**
     * 금융 실행과 같은 DB 트랜잭션에서만 호출. 이전 승인된 조회의 원천 행과 정확한 건수 증가를 검증하고
     * 새 불변 조회 그룹을 만든다. 다른 고객/동의, 이전 조회 journal, 실패 원천은 변경하지 않는다.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public VerifiedSync refreshAfterMockExecution(VerifiedSync previous,OffsetDateTime stamp,
            Map<Long,Integer> increments,String executionRef) {
        return refreshAfterMockMovement(previous,stamp,increments,executionRef,"execution");
    }

    /** 별도 승인된 모의 급여 원장의 새 세대만 발행한다. */
    @Transactional(propagation=Propagation.MANDATORY)
    public VerifiedSync refreshAfterMockPayroll(VerifiedSync previous,OffsetDateTime stamp,
            long bankSyncId,String depositRef) {
        return refreshAfterMockMovement(previous,stamp,Map.of(bankSyncId,1),depositRef,"payroll");
    }

    private VerifiedSync refreshAfterMockMovement(VerifiedSync previous,OffsetDateTime stamp,
            Map<Long,Integer> increments,String movementRef,String kind) {
        long owner=previous.owner();
        OffsetDateTime now=dbNow();
        if(!stamp.isAfter(previous.sourceAsOf())||stamp.isAfter(now)||increments.isEmpty())throw bad(ErrorCode.SYNC_CONFLICT);
        var latest=journal.findFirstByUserIdAndOperationOrderByIdDesc(owner,SYNC)
                .orElseThrow(()->bad(ErrorCode.SYNC_CONFLICT));
        var old=read(latest,Snapshot.class);
        requireCurrent(owner,now,old.consentIds());
        if(!old.syncId().equals(previous.syncId())||!old.proofs().equals(previous.proofs())
                ||state(old.proofs())!=State.COMPLETED)throw bad(ErrorCode.SYNC_CONFLICT);
        var ids=new HashSet<Long>();
        for(var p:old.proofs().values())ids.addAll(p.evidenceIds());
        if(!ids.containsAll(increments.keySet())||increments.values().stream().anyMatch(v->v==null||v<=0||v>2))
            throw bad(ErrorCode.SYNC_CONFLICT);
        for(long id:ids) {
            int delta=increments.getOrDefault(id,0);
            int updated=jdbc.update("""
                    UPDATE finance_sync SET requested_at=?,data_as_of=?,result_count=result_count+?,
                    range_end=CASE WHEN scope_key LIKE '%:MOCK_AGGREGATED' THEN GREATEST(range_end,?) ELSE range_end END
                    WHERE id=? AND user_id=? AND requested_at=? AND data_as_of=?
                    AND source_system IN ('MOCK_MYDATA','MOCK_WOORI_CARD')
                    AND scope_key ~ '^P0[1-5]:MOCK_(AGGREGATED|SAVINGS_HISTORY)$'
                    AND lookup_status='SUCCESS' AND all_pages_fetched=true AND result_count>=0
                    """,stamp,stamp,delta,stamp.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate(),
                    id,owner,previous.sourceAsOf(),previous.sourceAsOf());
            if(updated!=1)throw bad(ErrorCode.SYNC_CONFLICT);
        }
        // JPA 1차 캐시의 이전 FinanceSync를 제거하고 실제 새 원천 지문을 읽는다.
        entityManager.flush();
        entityManager.clear();
        if(!policy.requireEnabled(owner,dbNow()).isEqual(stamp))throw bad(ErrorCode.SYNC_CONFLICT);
        var fresh=replay.snapshot(owner,stamp);
        if(state(fresh)!=State.COMPLETED)throw bad(ErrorCode.SYNC_CONFLICT);
        for(var entry:old.proofs().entrySet()) {
            var before=entry.getValue(); var after=fresh.get(entry.getKey());
            if(!before.evidenceIds().equals(after.evidenceIds())
                    ||after.result().itemCount()!=before.result().itemCount()
                    +before.evidenceIds().stream().mapToInt(id->increments.getOrDefault(id,0)).sum())
                throw bad(ErrorCode.SYNC_CONFLICT);
        }
        UUID ref=UUID.randomUUID(); String syncId="sync_"+ref;
        var snap=new Snapshot(syncId,old.syncId(),old.rootId(),old.consentIds(),fresh);
        save(owner,SYNC,null,MockSourceReplay.sha256("internal-"+kind+":"+movementRef),
                fingerprint(List.of("mock-"+kind+"-refresh",owner,movementRef,old.syncId(),stamp.toInstant().toString())),
                ref,snap,stamp);
        if ("payroll".equals(kind)) mutations.invalidateSessionsAt(owner,stamp);
        else mutations.invalidateSessions(owner);
        requireCurrent(owner,dbNow(),old.consentIds());
        return verifyComplete(owner,begin(owner,null));
    }

    private record SourceRead(long owner,OffsetDateTime now,OffsetDateTime sourceAsOf) {}

    private SourceRead begin(long owner,String key) {
        if(key!=null) keyHash(key);
        users.lockAuthenticatedCustomer(owner).orElseThrow(()->bad(ErrorCode.UNAUTHORIZED));
        OffsetDateTime now=dbNow();
        return new SourceRead(owner,now,policy.requireEnabled(owner,now));
    }

    private void requireSameSource(SourceRead read) {
        if(!policy.requireEnabled(read.owner(),dbNow()).isEqual(read.sourceAsOf())) throw bad(ErrorCode.SYNC_CONFLICT);
    }

    private OffsetDateTime dbNow() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs,n)->rs.getObject(1,OffsetDateTime.class));
    }

    @Transactional
    public TermsDtos.Status consentStatus(long owner) {
        users.lockAuthenticatedCustomer(owner).orElseThrow(()->bad(ErrorCode.UNAUTHORIZED));
        OffsetDateTime now=dbNow();
        var revision=terms.enforced()?serviceTerms.activeRevision(owner,now):Optional.<Long>empty();
        var statuses=new ArrayList<TermsDtos.ConsentStatus>();
        var service=serviceTerms.status(owner,now);
        statuses.add(service);
        var rows=connections.findAllOwnedByUserId(owner);
        for(var institution:Institution.values()) statuses.add(institutionStatus(owner,now,institution,rows,revision));
        boolean ready=policy.enabled()&&(!terms.enforced()||service.active())
                && statuses.stream().skip(1).allMatch(TermsDtos.ConsentStatus::active);
        return new TermsDtos.Status(terms.enforced(),ready,List.copyOf(statuses));
    }

    private List<String> currentConsentIds(long owner,OffsetDateTime now) {
        var revision=terms.enforced()?serviceTerms.activeRevision(owner,now):Optional.<Long>empty();
        if(terms.enforced()&&revision.isEmpty()) return List.of();
        var rows=connections.findAllOwnedByUserId(owner);
        return java.util.Arrays.stream(Institution.values()).map(i->institutionStatus(owner,now,i,rows,revision))
                .filter(TermsDtos.ConsentStatus::active)
                .map(TermsDtos.ConsentStatus::consentId).sorted().toList();
    }

    private TermsDtos.ConsentStatus institutionStatus(long owner,OffsetDateTime now,
            Institution institution,List<FinanceConnection> rows,Optional<Long> revision) {
        var latest=journal.findFirstByUserIdAndOperationAndInstitutionCodeOrderByIdDesc(owner,CONSENT,institution.code());
        var state=TermsDtos.State.NOT_ACCEPTED;
        if(latest.isEmpty()) return status(institution,state,null,null);
        var row=latest.orElseThrow();
        GrantResult consent=null;
        try {
            var evidence=institutionEvidence(row);
            consent=evidence.receipt();
            var conn=rows.stream().filter(c->institution.code().equals(c.getInstitutionCode())).toList();
            var c=conn.size()==1?conn.getFirst():null;
            // 접수 이력의 active 값은 과거 승인이지 현재 권한이 아니다.
            if(consent.institution()!=institution||!Objects.equals(consent.consentId(),"consent_"+row.getRequestRef())
                    ||row.getCreatedAt().isAfter(now)) state=TermsDtos.State.INVALID;
            else if(!consent.active() || (c!=null&&c.getStatus()==FinanceConnectionStatus.REVOKED))
                state=TermsDtos.State.REVOKED;
            else if(c==null||c.getStatus()!=FinanceConnectionStatus.CONNECTED||c.getRevokedAt()!=null
                    ||c.getConsentedAt()==null||c.getConsentedAt().isAfter(now)||c.getConsentExpiresAt()==null
                    ||c.getConsentScopes()==null||!Objects.equals(c.getTermsVersion(),consent.termsVersion())
                    ||!OffsetDateTime.parse(consent.expiresAt()).toInstant().equals(c.getConsentExpiresAt().toInstant())
                    ||!row.getCreatedAt().toInstant().equals(c.getConsentedAt().toInstant()))
                state=TermsDtos.State.INVALID;
            else if(!policy.termsVersion().equals(consent.termsVersion()) || (terms.enforced()
                    && (!terms.document(institution.name()).documentHash().equals(consent.documentHash())
                    || !terms.document(institution.name()).equals(evidence.document()))))
                state=TermsDtos.State.VERSION_CHANGED;
            else if(terms.enforced()&&!row.getRequestFingerprint().equals(fingerprint(
                    new Grant(institution,consent.scopes(),true,consent.termsVersion(),consent.documentHash()))))
                state=TermsDtos.State.INVALID;
            else if(!c.getConsentExpiresAt().isAfter(now)) state=TermsDtos.State.EXPIRED;
            else if(terms.enforced()&&(revision.isEmpty()||row.getId()<=revision.orElseThrow()))
                state=TermsDtos.State.RECONSENT_REQUIRED;
            else {
                List<?> stored=JSON.readValue(c.getConsentScopes(),List.class);
                if(stored==null || stored.size()!=consent.scopes().size()
                        ||!new HashSet<>(stored).equals(Set.copyOf(consent.scopes())))
                    state=TermsDtos.State.INVALID;
                else if(!Set.copyOf(consent.scopes()).equals(policy.required(institution)))
                    state=TermsDtos.State.PARTIAL;
                else state=TermsDtos.State.ACTIVE;
            }
        } catch(RuntimeException malformed) { state=TermsDtos.State.INVALID; }
        return status(institution,state,consent,row.getCreatedAt());
    }

    private static TermsDtos.ConsentStatus status(Institution institution,
            TermsDtos.State state,GrantResult consent,OffsetDateTime recordedAt) {
        return new TermsDtos.ConsentStatus(institution.name(),state,
                state==TermsDtos.State.ACTIVE,consent==null?null:consent.consentId(),
                consent==null?null:consent.termsVersion(),consent==null?null:consent.documentHash(),
                recordedAt==null?null:recordedAt.toString(),consent==null?null:consent.expiresAt(),
                consent==null||consent.scopes()==null?List.of():consent.scopes());
    }

    private void requireCurrent(long owner,OffsetDateTime now,List<String> requested) {
        if(requested==null || requested.size()!=3 || !requested.equals(currentConsentIds(owner,now)))
            throw bad(ErrorCode.CONSENT_REQUIRED);
    }

    private FinanceAccessRequest findSync(long owner,String ref) {
        UUID id;
        try {
            if(ref==null || !ref.startsWith("sync_")) throw new IllegalArgumentException();
            id=UUID.fromString(ref.substring(5));
            if(!("sync_"+id).equals(ref)) throw new IllegalArgumentException();
        } catch(IllegalArgumentException malformed) { throw bad(ErrorCode.NOT_FOUND); }
        return journal.findByUserIdAndOperationAndRequestRef(owner,SYNC,id).orElseThrow(()->bad(ErrorCode.NOT_FOUND));
    }

    private static boolean retryable(Status status) {
        return status==Status.FAILED || status==Status.PARTIAL || status==Status.UNKNOWN;
    }
    private static boolean sameProof(Proof prior,Proof current) {
        return current!=null && prior.fingerprint()!=null && prior.equals(current);
    }
    private static Map<String,Proof> validProofs(Snapshot snap,Map<String,Proof> current) {
        Map<String,Proof> result=new LinkedHashMap<>();
        for(var scope:MockMydataPolicy.Scope.values()) {
            Proof p=snap.proofs().get(scope.key);
            Proof latest=current.get(scope.key);
            result.put(scope.key,p!=null && sameProof(p,latest)?p:
                    new Proof(new ScopeResult(scope.key,Status.UNKNOWN,null,null,false,"재조회 필요"),null,List.of()));
        }
        return result;
    }
    private static State state(Map<String,Proof> proofs) {
        if(proofs.size()==MockMydataPolicy.Scope.values().length && proofs.values().stream().allMatch(Proof::complete)) return State.COMPLETED;
        return proofs.values().stream().anyMatch(p->p.complete() || p.result().status()==Status.PARTIAL)
                ?State.PARTIAL:State.FAILED;
    }
    private static Sync currentResult(Snapshot snap,Map<String,Proof> current) {
        var valid=validProofs(snap,current);
        return new Sync(snap.syncId(),state(valid),valid.values().stream().map(Proof::result).toList());
    }
    private void save(long owner,String operation,String institution,String hash,String fingerprint,UUID ref,Object payload,OffsetDateTime now) {
        journal.saveAndFlush(FinanceAccessRequest.create(owner,operation,institution,hash,fingerprint,ref,
                JSON.writeValueAsString(payload),now));
    }
    private static <T> T read(FinanceAccessRequest row,Class<T> type) {
        return JSON.readValue(row.getPayloadJson(),type);
    }
    private static void requireSame(FinanceAccessRequest row,String expected) {
        if(!row.getRequestFingerprint().equals(expected)) throw bad(ErrorCode.IDEMPOTENCY_CONFLICT);
    }
    private static String keyHash(String key) {
        IdempotencyKey.requireValid(key);
        return MockSourceReplay.sha256(key);
    }
    private static String fingerprint(Object object) { return MockSourceReplay.sha256(JSON.writeValueAsString(object)); }
    private static BusinessException bad(ErrorCode code) { return new BusinessException(code); }
}
