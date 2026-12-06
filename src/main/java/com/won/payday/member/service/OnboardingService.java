package com.won.payday.member.service;

import com.won.payday.expense.service.ExpenseClassificationService;
import com.won.payday.expense.service.RecurringExpenseService;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.EntryData;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.payday.service.PayrollSettingsService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** API-01/11: 실제 고객 확인을 현재 동의·조회·설정 지문과 함께 검증한다. */
@Service
@RequiredArgsConstructor
public class OnboardingService implements OnboardingCompletion {
    private final MockMydataService mydata;
    private final PayrollSettingsService payroll;
    private final RecurringExpenseService expenses;
    private final ExpenseClassificationService classification;
    private final SetupReceipts receipts;
    private final JdbcTemplate jdbc;

    @Transactional
    public EntryData entry(long owner) {
        var phase=mydata.entry(owner);
        if(phase.next()!=EntryData.Next.SETTINGS) return phase;
        var verified=mydata.requireVerifiedSync(owner);
        if(!payroll.ready(owner,verified) || !expenses.ready(owner,verified)) return phase;
        var digest=fingerprint(owner,verified);
        if(!receipts.completed(owner,digest)) return phase;
        if(!classification.unclear(owner).isEmpty()) return phase;
        if(!verified.equals(mydata.requireVerifiedSync(owner)) || !digest.equals(fingerprint(owner,verified)))
            throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return new EntryData(EntryData.Next.DASHBOARD,true);
    }

    @Transactional
    @Override
    public EntryData complete(long owner,String key) {
        SetupReceipts.keyHash(key);
        var verified=mydata.requireVerifiedSync(owner);
        if(!payroll.ready(owner,verified) || !expenses.ready(owner,verified) || !classification.unclear(owner).isEmpty())
            throw new BusinessException(ErrorCode.SETUP_INCOMPLETE);
        // API-11은 잠금 시점의 서버 최신 설정을 확인한다. 브라우저가 이전에 본 목록의 지문은 받지 않는다.
        var digest=fingerprint(owner,verified);
        var existing=receipts.existing(owner,"ONBOARDING",key,digest);
        if(existing.isEmpty()) receipts.save(owner,"ONBOARDING",key,digest,Map.of("completed",true,"syncId",verified.syncId()));
        if(!receipts.completed(owner,digest)) throw new BusinessException(ErrorCode.SETUP_INCOMPLETE);
        if(!verified.equals(mydata.requireVerifiedSync(owner)) || !digest.equals(fingerprint(owner,verified)))
            throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return new EntryData(EntryData.Next.DASHBOARD,true);
    }

    /** 이미 완료된 설정만 검증된 모의 실행의 새 원천으로 이어 간다. 신규 고객의 완료를 만들지 않는다. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void preserveAfterMockExecution(long owner,boolean previouslyComplete,VerifiedSync fresh,String executionRef) {
        if(!previouslyComplete)return;
        preserveAfterMockMovement(owner,fresh,executionRef,"execution","MOCK_EXECUTION_REFRESH");
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void preserveAfterMockPayroll(long owner,VerifiedSync fresh,String depositRef) {
        preserveAfterMockMovement(owner,fresh,depositRef,"payroll","MOCK_PAYROLL_REFRESH");
    }

    private void preserveAfterMockMovement(long owner,VerifiedSync fresh,String ref,String kind,String event) {
        if(fresh.owner()!=owner||!fresh.equals(mydata.requireVerifiedSync(owner))
                ||!payroll.ready(owner,fresh)||!expenses.ready(owner,fresh)||!classification.unclear(owner).isEmpty())
            throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        String digest=fingerprint(owner,fresh);
        receipts.save(owner,"ONBOARDING","internal-"+kind+"-"+ref,digest,
                Map.of("completed",true,"syncId",fresh.syncId(),"event",event));
        if(!receipts.completed(owner,digest))throw new BusinessException(ErrorCode.SYNC_CONFLICT);
    }

    // 해시만 저장한다. 회사명·원천 금액·거래명·내부 원문은 접수 기록에 복사하지 않는다.
    private String fingerprint(long owner,VerifiedSync sync) {
        return SetupReceipts.hash(List.of("onboarding-v2",sync.syncId(),receipts.setupRevision(owner),
            digest("payday_setting x","x.user_id","to_jsonb(x)",owner),
            digest("expense_schedule x","x.user_id","to_jsonb(x)",owner),
            digest("planned_cashflow x","x.user_id","to_jsonb(x)",owner),
            digest("bank_transaction x JOIN bank_account a ON a.id=x.account_id","a.user_id",
                "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included,x.expense_schedule_id)",owner),
            digest("card_usage x JOIN card a ON a.id=x.card_id","a.user_id",
                "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included)",owner),
            digest("transaction_match x JOIN bank_transaction b ON b.id=x.bank_transaction_id JOIN bank_account a ON a.id=b.account_id",
                "a.user_id","to_jsonb(x)",owner)));
    }

    // 테이블·식은 서버 고정 상수이며 고객 ID는 바인딩한다.
    private String digest(String from,String ownerColumn,String fields,long owner) {
        return jdbc.queryForObject("SELECT encode(sha256(convert_to(COALESCE(jsonb_agg("+fields+
            " ORDER BY x.id)::text,'[]'),'UTF8')),'hex') FROM "+from+" WHERE "+ownerColumn+"=?",String.class,owner);
    }
}
