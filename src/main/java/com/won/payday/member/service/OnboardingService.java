package com.won.payday.member.service;

import com.won.payday.expense.service.ExpenseClassificationService;
import com.won.payday.expense.service.RecurringExpenseService;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.EntryData;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.payday.service.PayrollSettingsService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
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

    @Transactional
    public EntryData entry(long owner) {
        var phase=mydata.entry(owner);
        if(phase.next()!=EntryData.Next.SETTINGS) return phase;
        var verified=mydata.requireVerifiedSync(owner);
        if(!payroll.ready(owner,verified) || !expenses.ready(owner,verified)) return phase;
        var digest=receipts.onboardingFingerprints(owner,verified.syncId());
        if(!receipts.completed(owner,digest)) return phase;
        if(!classification.unclear(owner).isEmpty()) return phase;
        if(!verified.equals(mydata.requireVerifiedSync(owner)) || !digest.equals(receipts.onboardingFingerprints(owner,verified.syncId())))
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
        var digest=receipts.onboardingFingerprints(owner,verified.syncId());
        var existing=receipts.existingOnboarding(owner,key,digest);
        if(existing.isEmpty()) {
            receipts.upgradeLegacyCompletion(owner,verified.syncId(),digest);
            receipts.save(owner,"ONBOARDING",key,digest.current(),Map.of("completed",true,"syncId",verified.syncId()));
        }
        if(!receipts.completed(owner,digest)) throw new BusinessException(ErrorCode.SETUP_INCOMPLETE);
        if(!verified.equals(mydata.requireVerifiedSync(owner)) || !digest.equals(receipts.onboardingFingerprints(owner,verified.syncId())))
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
        String digest=receipts.onboardingFingerprints(owner,fresh.syncId()).current();
        receipts.save(owner,"ONBOARDING","internal-"+kind+"-"+ref,digest,
                Map.of("completed",true,"syncId",fresh.syncId(),"event",event));
        if(!receipts.completed(owner,digest))throw new BusinessException(ErrorCode.SYNC_CONFLICT);
    }

}
