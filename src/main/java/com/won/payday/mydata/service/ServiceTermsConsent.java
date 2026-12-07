package com.won.payday.mydata.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.domain.FinanceAccessRequest;
import com.won.payday.mydata.dto.TermsDtos.ConsentStatus;
import com.won.payday.mydata.dto.TermsDtos.ServiceGrant;
import com.won.payday.mydata.dto.TermsDtos.ServiceReceipt;
import com.won.payday.mydata.dto.TermsDtos.State;
import com.won.payday.mydata.repository.FinanceAccessRequestRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 기관 연결과 별도 서비스 약관 증빙. 기존 CONSENT 저널의 예약 문서 식별자를 사용한다. */
@Service
@RequiredArgsConstructor
public class ServiceTermsConsent {
    static final String DOCUMENT_CODE="SERVICE_TERMS";
    private static final String OPERATION="CONSENT";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final TermsCatalog catalog;
    private final FinanceAccessRequestRepository journal;
    private final PaydayUserRepository users;
    private final SetupMutationService mutations;
    private final JdbcTemplate jdbc;

    private Optional<FinanceAccessRequest> latest(long owner) {
        return journal.findFirstByUserIdAndOperationAndInstitutionCodeOrderByIdDesc(owner,OPERATION,DOCUMENT_CODE);
    }
    private ServiceReceipt receipt(FinanceAccessRequest row) {
        return JSON.readValue(row.getPayloadJson(),ServiceReceipt.class);
    }
    private boolean valid(FinanceAccessRequest row,ServiceReceipt receipt,OffsetDateTime now) {
        return row.getCreatedAt()!=null && !row.getCreatedAt().isAfter(now)
                && ("terms_"+row.getRequestRef()).equals(receipt.consentId())
                && row.getCreatedAt().toInstant().equals(OffsetDateTime.parse(receipt.recordedAt()).toInstant())
                && row.getRequestFingerprint().equals(SetupReceipts.hash(
                    new ServiceGrant(receipt.termsVersion(),receipt.documentHash(),receipt.accepted())));
    }

    @Transactional
    public ServiceReceipt record(long owner,String key,ServiceGrant input) {
        if(!catalog.enforced()) throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        String hash=SetupReceipts.keyHash(key);
        if(input==null || input.accepted()==null) throw new BusinessException(ErrorCode.INVALID_INPUT);
        catalog.requireDocument(TermsCatalog.SERVICE,input.termsVersion(),input.documentHash());
        users.lockAuthenticatedCustomer(owner).orElseThrow(()->new BusinessException(ErrorCode.UNAUTHORIZED));
        OffsetDateTime now=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        String fingerprint=SetupReceipts.hash(input);
        var old=journal.findByUserIdAndOperationAndRequestKeyHash(owner,OPERATION,hash);
        if(old.isPresent()) {
            var row=old.orElseThrow();
            if(!DOCUMENT_CODE.equals(row.getInstitutionCode())||!fingerprint.equals(row.getRequestFingerprint()))
                throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
            return receipt(row);
        }
        UUID ref=UUID.randomUUID();
        var result=new ServiceReceipt("terms_"+ref,input.termsVersion(),input.documentHash(),input.accepted(),now.toString());
        journal.saveAndFlush(FinanceAccessRequest.create(owner,OPERATION,DOCUMENT_CODE,hash,fingerprint,ref,
                JSON.writeValueAsString(result),now));
        // 새 동의 세대 또는 철회는 구 조회/완료/임시 분석을 되살리지 않는다.
        mutations.invalidateAnalysis(owner);
        return result;
    }

    Optional<Long> activeRevision(long owner,OffsetDateTime now) {
        try {
            var row=latest(owner);
            if(row.isEmpty()) return Optional.empty();
            var r=receipt(row.orElseThrow());
            if(!r.accepted()||!valid(row.orElseThrow(),r,now)) return Optional.empty();
            catalog.requireDocument(TermsCatalog.SERVICE,r.termsVersion(),r.documentHash());
            return row.map(FinanceAccessRequest::getId);
        } catch(RuntimeException invalid) { return Optional.empty(); }
    }

    ConsentStatus status(long owner,OffsetDateTime now) {
        var row=latest(owner);
        if(row.isEmpty()) return new ConsentStatus(TermsCatalog.SERVICE,State.NOT_ACCEPTED,false,null,null,null,null,null,List.of());
        try {
            var r=receipt(row.orElseThrow());
            var doc=catalog.document(TermsCatalog.SERVICE);
            State state=!valid(row.orElseThrow(),r,now)?State.INVALID:
                    !r.accepted()?State.REVOKED:
                    !doc.version().equals(r.termsVersion())||!doc.documentHash().equals(r.documentHash())?State.VERSION_CHANGED:
                    State.ACTIVE;
            return new ConsentStatus(TermsCatalog.SERVICE,state,state==State.ACTIVE,r.consentId(),
                    r.termsVersion(),r.documentHash(),r.recordedAt(),null,List.of());
        } catch(RuntimeException malformed) {
            return new ConsentStatus(TermsCatalog.SERVICE,State.INVALID,false,null,null,null,null,null,List.of());
        }
    }
}
