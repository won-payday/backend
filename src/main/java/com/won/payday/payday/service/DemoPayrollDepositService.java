package com.won.payday.payday.service;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.payday.dto.SalaryDtos;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** P02 입금 전 전용 합성 원천에만 작동한다. 실제 은행 입금이나 임의 금액 이체 기능이 아니다. */
@Service
public class DemoPayrollDepositService {
    private static final Set<LocalDate> DATES=Set.of(LocalDate.parse("2026-12-07"),LocalDate.parse("2026-12-08"),
            LocalDate.parse("2026-12-09"),LocalDate.parse("2026-12-10"));
    private static final String ACCOUNT="P02-B001", COMPANY="모의회사 P02";
    private static final long BEFORE=4700000L, AMOUNT=2800000L, AFTER=7500000L;
    private final boolean enabled;
    private final JdbcTemplate jdbc;
    private final BankAccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final PaydaySettingRepository settings;
    private final MockMydataService mydata;
    private final OnboardingService onboarding;
    private final SetupReceipts receipts;
    private final PayrollEvents events;
    private final SalaryLookup salaries;

    public DemoPayrollDepositService(@Value("${app.payday.demo-deposit.enabled:false}") boolean enabled,
            JdbcTemplate jdbc,BankAccountRepository accounts,BankTransactionRepository transactions,
            PaydaySettingRepository settings,MockMydataService mydata,OnboardingService onboarding,
            SetupReceipts receipts,PayrollEvents events,SalaryLookup salaries) {
        this.enabled=enabled;this.jdbc=jdbc;this.accounts=accounts;this.transactions=transactions;
        this.settings=settings;this.mydata=mydata;this.onboarding=onboarding;this.receipts=receipts;
        this.events=events;this.salaries=salaries;
    }

    public record Deposit(String salaryId,OffsetDateTime creditedAt,long amountKrw,String state) {
        public Deposit {
            // PostgreSQL timestamptz 보존값과 최초 응답의 동일 instant를 같은 표기로 반환한다.
            creditedAt=creditedAt.atZoneSameInstant(SalaryPrincipalService.KST).toOffsetDateTime();
        }
    }

    @Transactional
    public Deposit deposit(LocalDate day) {
        if(!enabled)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        if(day==null||!DATES.contains(day))throw error(ErrorCode.INVALID_INPUT);
        var owners=jdbc.query("""
                SELECT u.id FROM users u JOIN bank_account a ON a.user_id=u.id
                WHERE u.email='p02@example.invalid' AND u.login_id='PAYDAY02'
                  AND a.source_account_key=? AND a.institution_code='0010001'
                """,(rs,n)->rs.getLong(1),ACCOUNT);
        if(owners.size()!=1)throw conflict();
        long owner=owners.getFirst();
        // 검증 조회가 고객 행 잠금을 획득하고 트랜잭션 끝까지 유지한다.
        var proof=mydata.requireVerifiedSync(owner);
        OffsetDateTime stamp=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(stamp==null||!day.equals(stamp.atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate()))
            throw error(ErrorCode.INVALID_INPUT);
        String ref="demo-payroll-P02-"+day;
        var prior=transactions.findOwnedByReference(owner,ref);
        if(!prior.isEmpty()) {
            var old=prior.getFirst();
            if(prior.size()!=1||!ref.equals(old.getSourceRowKey())||!ref.equals(old.getExternalTxnId())
                    ||!SalaryPrincipalService.isSalarySource(old)||old.getTransAt()==null
                    ||!day.equals(old.getTransDate())||!Objects.equals(old.getAmount(),AMOUNT)
                    ||!CompanyMatchToken.of(COMPANY).equals(old.getCounterpartyToken())
                    ||accounts.findOwnedById(old.getAccountId(),owner).filter(a->ACCOUNT.equals(a.getSourceAccountKey())).isEmpty())
                throw conflict();
            return matched(ref,old.getTransAt());
        }
        if(!onboarding.entry(owner).completed())throw error(ErrorCode.SETUP_INCOMPLETE);
        var account=PayrollSettingsService.resolve(accounts.findAllOwnedByUserId(owner),proof,ACCOUNT);
        var configured=settings.findAllOwnedByUserId(owner);
        if(configured.size()!=1)throw conflict();
        var setting=configured.getFirst();
        if(!Objects.equals(setting.getSalaryAccountId(),account.getId())
                ||!CompanyMatchToken.of(COMPANY).equals(setting.getCompanyMatchToken())
                ||setting.getPaydayShiftRule()!=PayrollCalendar.RULE
                ||!PayrollCalendar.expectedPayday(YearMonth.from(day),setting.getPaydayDayOfMonth()).filter(day::equals).isPresent()
                ||!Objects.equals(account.getBalance(),BEFORE)||!Objects.equals(account.getWithdrawableAmount(),BEFORE)
                ||!proof.sourceAsOf().isEqual(day.atTime(6,0).atZone(SalaryPrincipalService.KST).toOffsetDateTime())
                ||!stamp.isAfter(proof.sourceAsOf())||!SetupReceipts.isNewSalary(stamp,receipts.firstCompletedAt(owner)))
            throw conflict();
        // 이미 입금/적용한 표준 자료와 다른 고객 또는 이전 사용 이력은 절대 수정하지 않는다.
        var ledger=transactions.findAllOwnedByUserId(owner);
        if(ledger.stream().anyMatch(t->!t.getTransDate().isBefore(day))
                ||ledger.stream().filter(t->Objects.equals(t.getAccountId(),account.getId())
                    && SalaryPrincipalService.isSalarySource(t)).count()!=3
                ||!Objects.equals(jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=?",Long.class,owner),0L))
            throw conflict();
        var bankProof=proof.proofs().get(Scope.BANK_TRANSACTION.key);
        var syncIds=jdbc.query("""
                SELECT id FROM finance_sync WHERE user_id=? AND endpoint_code='BANK-004'
                  AND source_system='MOCK_MYDATA' AND scope_key='P02:MOCK_AGGREGATED'
                  AND data_as_of=? AND result_count=21 AND range_end=?
                """,(rs,n)->rs.getLong(1),owner,proof.sourceAsOf(),day);
        if(bankProof==null||!bankProof.complete()||syncIds.size()!=1||!bankProof.evidenceIds().contains(syncIds.getFirst()))
            throw conflict();
        long syncId=syncIds.getFirst();
        one(jdbc.update("""
                UPDATE bank_account SET balance=?,withdrawable_amount=?
                WHERE id=? AND user_id=? AND balance=? AND withdrawable_amount=? AND balance_as_of=?
                """,AFTER,AFTER,account.getId(),owner,BEFORE,BEFORE,proof.sourceAsOf()));
        one(jdbc.update("""
                INSERT INTO bank_transaction(account_id,sync_id,external_txn_id,source_row_key,dedup_status,
                    trans_date,trans_at,direction,amount,balance_after,memo_masked,category,classification_status,
                    consumption_included,cashflow_included,counterparty_token)
                VALUES (?,?,?,?,'CONFIRMED',?,?,'IN',?,?,?,'SALARY','CONFIRMED',false,true,?)
                """,account.getId(),syncId,ref,ref,day,stamp,AMOUNT,AFTER,"급여: "+COMPANY,setting.getCompanyMatchToken()));
        // #92와 같은 현재 합성 관측값 재발행. 미확인/과거 관측과 다른 고객은 그대로 둔다.
        for(String table:List.of("bank_account","savings_contract","loan"))
            jdbc.update("UPDATE "+table+" SET balance_as_of=? WHERE user_id=? AND balance_as_of=?",stamp,owner,proof.sourceAsOf());
        jdbc.update("UPDATE securities_account SET valuation_at=?,base_date=? WHERE user_id=? AND valuation_at=?",
                stamp,day,owner,proof.sourceAsOf());
        jdbc.update("""
                UPDATE securities_holding h SET valuation_at=?,base_date=? FROM securities_account a
                WHERE h.account_id=a.id AND a.user_id=? AND h.valuation_at=?
                """,stamp,day,owner,proof.sourceAsOf());
        jdbc.update("UPDATE card_bill SET as_of=? WHERE user_id=? AND as_of=?",stamp,owner,proof.sourceAsOf());
        var fresh=mydata.refreshAfterMockPayroll(proof,stamp,syncId,ref);
        onboarding.preserveAfterMockPayroll(owner,fresh,ref);
        var salary=salaries.get(owner,ref);
        if(salary.eligibility()!=SalaryDtos.Eligibility.ELIGIBLE||!Objects.equals(salary.selectableMaxKrw(),AMOUNT))
            throw conflict();
        // 기존 API-12의 판정/이벤트 접수/선택 알림을 동일 트랜잭션에서 재사용한다.
        return matched(ref,stamp);
    }

    private Deposit matched(String ref,OffsetDateTime at) {
        var result=events.receive(new SalaryDtos.Event(ref,ref,ACCOUNT,COMPANY,at,AMOUNT,SalaryDtos.Kind.SALARY));
        if(result.state()!=SalaryDtos.Match.MATCHED||!ref.equals(result.salaryId()))throw conflict();
        return new Deposit(ref,at,AMOUNT,result.state().name());
    }

    private static void one(int n){if(n!=1)throw conflict();}
    private static BusinessException conflict(){return error(ErrorCode.SYNC_CONFLICT);}
    private static BusinessException error(ErrorCode code){return new BusinessException(code);}
}
