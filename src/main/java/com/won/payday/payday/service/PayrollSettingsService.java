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
    private final MockMydataService mydata;
    private final BankAccountRepository bank;
    private final PaydaySettingRepository settings;
    private final PaydayUserRepository users;
    private final SetupMutationService mutation;

    @Transactional
    @Override
    public Settings save(long owner, SettingsInput input) {
        var verified=mydata.requireVerifiedSync(owner);
        if(input==null || input.employer()==null || input.employer().isBlank() || input.employer().length()>100
                || input.payday()==null || input.payday()<1 || input.payday()>31 || input.notifications()==null)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        var accounts=bank.findAllOwnedByUserId(owner);
        BankAccount salary=resolve(accounts,verified,input.salaryAccountRef());
        BankAccount living=resolve(accounts,verified,input.livingAccountRef());
        var login=users.lockAuthenticatedCustomer(owner).orElseThrow(()->new BusinessException(ErrorCode.UNAUTHORIZED)).getLoginId();
        String token=CompanyMatchToken.of(input.employer(),login);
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
        if(changed) {
            setting.setSalaryAccountId(salary.getId());
            setting.setLivingAccountId(living.getId());
            setting.setCompanyMatchToken(token);
            setting.setPaydayDayOfMonth(input.payday());
            setting.setSalaryNotificationEnabled(input.notifications());
            setting.setPaydayShiftRule(shift);
            settings.saveAndFlush(setting);
            mutation.invalidateAnalysis(owner);
        }
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return new Settings(salary.getSourceAccountKey(),living.getSourceAccountKey(),input.employer().strip(),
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
        return accounts.stream().anyMatch(a->Objects.equals(a.getId(),s.getSalaryAccountId())&&eligible(a,verified))
            && accounts.stream().anyMatch(a->Objects.equals(a.getId(),s.getLivingAccountId())&&eligible(a,verified));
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
