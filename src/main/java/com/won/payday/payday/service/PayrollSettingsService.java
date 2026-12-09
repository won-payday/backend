package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.dto.PayrollDtos.Settings;
import com.won.payday.payday.dto.PayrollDtos.SavedSettings;
import com.won.payday.payday.dto.PayrollDtos.SettingsInput;
import com.won.payday.payday.repository.PaydaySettingRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** #18: 인증 고객·현재 유효 조회의 우리은행 입출금 계좌만 사용한다. */
@Service
@RequiredArgsConstructor
public class PayrollSettingsService implements PayrollSettings {
    // 선택 기능: 기존 직접 생성 테스트/슬라이스에서도 안전한 no-op.
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminRealtimeService adminRealtime;
    private final MockMydataService mydata;
    private final BankAccountRepository bank;
    private final PaydaySettingRepository settings;
    private final PaydayUserRepository users;
    private final SetupMutationService mutation;

    /** 재연결 전에도 본인 설정만 읽는다. 금융 원천/설정 완료 검증은 PUT에서 유지한다. */
    @Transactional(readOnly = true)
    @Override
    public SavedSettings get(long owner) {
        var rows = settings.findAllOwnedByUserId(owner);
        if (rows.isEmpty()) return SavedSettings.absent();
        if (rows.size() != 1) throw new IllegalStateException("고객 급여 설정 중복");
        var s = rows.getFirst();
        var fixed = fixedPayroll(owner, users.findById(owner).map(u -> u.getLoginId()).orElse(null));
        if (fixed != null) return new SavedSettings(true, fixed.accountRef(), fixed.accountRef(),
                fixed.company(), fixed.date().getDayOfMonth(), s.getSalaryNotificationEnabled(), PayrollCalendar.RULE);
        return new SavedSettings(true, savedAccountRef(owner, s.getSalaryAccountId()),
                savedAccountRef(owner, s.getLivingAccountId()), s.getCompanyDisplayName(),
                s.getPaydayDayOfMonth(), s.getSalaryNotificationEnabled(), s.getPaydayShiftRule());
    }

    private String savedAccountRef(long owner, Long id) {
        if (id == null) return null;
        // 삭제·재연결 등으로 본인 참조가 확인되지 않으면 해당 필드만 비운다.
        // DB 조회 예외는 그대로 전파하며 타 고객의 계좌는 조회하지 않는다.
        return bank.findOwnedById(id, owner)
                .map(BankAccount::getSourceAccountKey)
                .filter(ref -> !ref.isBlank())
                .orElse(null);
    }

    @Transactional
    @Override
    public Settings save(long owner, SettingsInput input) {
        var verified=mydata.requireVerifiedSync(owner);
        if(input==null || input.employer()==null || input.employer().isBlank() || input.employer().length()>100
                || input.payday()==null || input.payday()<1 || input.payday()>31 || input.notifications()==null)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        var accounts=bank.findAllOwnedByUserId(owner);
        var customer=users.lockAuthenticatedCustomer(owner).orElseThrow(()->new BusinessException(ErrorCode.UNAUTHORIZED));
        var fixed=fixedPayroll(owner,customer.getLoginId(),accounts);
        if(fixed!=null && (!fixed.accountRef().equals(input.salaryAccountRef())
                || !fixed.accountRef().equals(input.livingAccountRef())
                || !fixed.company().equals(input.employer().strip())
                || !Objects.equals(fixed.date().getDayOfMonth(),input.payday())))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        BankAccount salary=resolve(accounts,verified,input.salaryAccountRef());
        BankAccount living=resolve(accounts,verified,input.livingAccountRef());
        String displayName=input.employer().strip();
        String token=CompanyMatchToken.of(displayName);
        var shift=input.paydayShiftRule()==null?PayrollCalendar.RULE:input.paydayShiftRule();
        if (shift != PayrollCalendar.RULE) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var rows=settings.findAllOwnedByUserId(owner);
        if(rows.size()>1) throw new IllegalStateException("고객 급여 설정 중복");
        var setting=rows.isEmpty()?PaydaySetting.forCustomer(owner):rows.getFirst();
        boolean changed=!Objects.equals(setting.getSalaryAccountId(),salary.getId())
            || !Objects.equals(setting.getLivingAccountId(),living.getId())
            || !Objects.equals(setting.getCompanyMatchToken(),token)
            || !Objects.equals(setting.getPaydayDayOfMonth(),input.payday())
            || !Objects.equals(setting.getSalaryNotificationEnabled(),input.notifications())
            || setting.getPaydayShiftRule()!=shift;
        boolean displayChanged=!Objects.equals(setting.getCompanyDisplayName(),displayName);
        if(changed || displayChanged) {
            // v2 완료 증빙은 표시명/updated_at이 바뀌기 전 검증해야 한다.
            if(!changed && displayChanged) mutation.preserveDisplayOnlyCompletion(owner,verified.syncId());
            setting.setSalaryAccountId(salary.getId());
            setting.setLivingAccountId(living.getId());
            setting.setCompanyMatchToken(token);
            setting.setCompanyDisplayName(displayName);
            setting.setPaydayDayOfMonth(input.payday());
            setting.setSalaryNotificationEnabled(input.notifications());
            setting.setPaydayShiftRule(shift);
            settings.saveAndFlush(setting);
            com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
            if(changed) mutation.invalidateAnalysis(owner);
        }
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return new Settings(salary.getSourceAccountKey(),living.getSourceAccountKey(),displayName,
                input.payday(),input.notifications(),shift);
    }

    public boolean ready(long owner, VerifiedSync verified) {
        if(verified.owner()!=owner) return false;
        var rows=settings.findAllOwnedByUserId(owner);
        if(rows.size()!=1) return false;
        var s=rows.getFirst();
        if(s.getCompanyMatchToken()==null || s.getCompanyMatchToken().isBlank()
            || s.getSalaryAccountId()==null || s.getLivingAccountId()==null
            || s.getPaydayDayOfMonth()==null || s.getPaydayDayOfMonth()<1 || s.getPaydayDayOfMonth()>31
            || s.getSalaryNotificationEnabled()==null
            || (s.getPaydayShiftRule()!=PayrollCalendar.RULE && s.getPaydayShiftRule()!=PaydayShiftRule.CALENDAR_DAY)) return false;
        var accounts=bank.findAllOwnedByUserId(owner);
        var fixed=fixedPayroll(owner,users.findById(owner).map(u -> u.getLoginId()).orElse(null),accounts);
        if(fixed!=null && (!fixed.company().equals(s.getCompanyDisplayName())
                || !fixed.companyToken().equals(s.getCompanyMatchToken())
                || !Objects.equals(fixed.date().getDayOfMonth(),s.getPaydayDayOfMonth())
                || s.getPaydayShiftRule()!=PayrollCalendar.RULE
                || !Objects.equals(s.getSalaryAccountId(),s.getLivingAccountId())
                || accounts.stream().noneMatch(a->fixed.accountRef().equals(a.getSourceAccountKey())
                        && Objects.equals(a.getId(),s.getSalaryAccountId())))) return false;
        return accounts.stream().anyMatch(a->Objects.equals(a.getId(),s.getSalaryAccountId())&&eligible(a,verified))
            && accounts.stream().anyMatch(a->Objects.equals(a.getId(),s.getLivingAccountId())&&eligible(a,verified));
    }

    private PendingPayrollSource.Pending fixedPayroll(long owner,String loginId) {
        if(!FixedQrPayroll.qrLogin(loginId) || !bank.hasPresentationPreCreditTerms(owner)) return null;
        return FixedQrPayroll.find(owner,loginId,bank.findAllOwnedByUserId(owner));
    }

    private PendingPayrollSource.Pending fixedPayroll(long owner,String loginId,List<BankAccount> accounts) {
        if(!FixedQrPayroll.qrLogin(loginId) || !bank.hasPresentationPreCreditTerms(owner)) return null;
        return FixedQrPayroll.find(owner,loginId,accounts);
    }

    public static BankAccount resolve(List<BankAccount> accounts, VerifiedSync verified, String ref) {
        if(ref==null || ref.isBlank()) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var found=accounts.stream().filter(a->ref.equals(a.getSourceAccountKey())).toList();
        if(found.size()!=1) throw new BusinessException(ErrorCode.NOT_FOUND);
        if(!eligible(found.getFirst(),verified)) throw new BusinessException(ErrorCode.ACCOUNT_INELIGIBLE);
        return found.getFirst();
    }

    public static boolean eligible(BankAccount a, VerifiedSync verified) {
        var proof=verified.proofs().get(Scope.BANK_DETAIL.key);
        return Objects.equals(a.getUserId(),verified.owner()) && "0010001".equals(a.getInstitutionCode())
            && "DEMAND_DEPOSIT".equals(a.getAccountType()) && "ACTIVE".equals(a.getAccountStatus())
            && Boolean.FALSE.equals(a.getIsMinus()) && "KRW".equals(a.getCurrencyCode())
            && proof!=null && proof.complete() && a.getSyncId()!=null && proof.evidenceIds().contains(a.getSyncId())
            && a.getBalanceAsOf()!=null && a.getBalanceAsOf().toInstant().equals(verified.sourceAsOf().toInstant());
    }
}
