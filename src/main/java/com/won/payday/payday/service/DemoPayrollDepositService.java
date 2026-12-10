package com.won.payday.payday.service;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.payday.dto.SalaryDtos;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 승인 합성 예정 급여 및 관리자 선택의 검증된 추가 모의 급여. 실제 은행 입금은 수행하지 않는다. */
@Service
public class DemoPayrollDepositService {
    // 선택 기능: 기존 직접 생성 테스트/슬라이스에서도 안전한 no-op.
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminRealtimeService adminRealtime;
    private final PendingPayrollSource pending;
    private final boolean enabled;
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;
    private final BankAccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final PaydaySettingRepository settings;
    private final MockMydataService mydata;
    private final OnboardingService onboarding;
    private final SetupReceipts receipts;
    private final PayrollEvents events;
    private final SalaryLookup salaries;
    @org.springframework.beans.factory.annotation.Autowired
    private VerifiedTransactionReader verifiedTransactions;

    public DemoPayrollDepositService(@Value("${app.payday.demo-deposit.enabled:false}") boolean enabled,
            JdbcTemplate jdbc,BankAccountRepository accounts,BankTransactionRepository transactions,
            PaydaySettingRepository settings,MockMydataService mydata,OnboardingService onboarding,
            SetupReceipts receipts,PayrollEvents events,SalaryLookup salaries,PendingPayrollSource pending) {
        this.enabled=enabled;this.jdbc=jdbc;this.accounts=accounts;this.transactions=transactions;
        this.settings=settings;this.mydata=mydata;this.onboarding=onboarding;this.receipts=receipts;
        this.events=events;this.salaries=salaries;this.pending=pending;
    }

    public record Deposit(String salaryId,OffsetDateTime creditedAt,long amountKrw,String state) {
        public Deposit {
            // PostgreSQL timestamptz 보존값과 최초 응답의 동일 instant를 같은 표기로 반환한다.
            creditedAt=creditedAt.atZoneSameInstant(SalaryPrincipalService.KST).toOffsetDateTime();
        }
    }

    @Transactional
    public Deposit deposit(LocalDate day,String requestedRef) {
        return attempt(day,requestedRef,null,null,false,false,null,false);
    }

    /** 실제 지급과 동일한 검산 경계, 쓰기 없이 현재 가능 여부만 확인한다. 고객 잠금은 짧게 유지. */
    @Transactional
    public Deposit adminPreview(LocalDate day,String ref,long owner,String loginId) {
        return attempt(day,ref,owner,loginId,true,false,null,false);
    }

    /** 배치의 각 고객은 독립 트랜잭션으로 커밋/롤백한다. 정상 내부 기관 응답은 그대로 유지한다. */
    @Transactional
    public Deposit adminDeposit(LocalDate day,String ref,long owner,String loginId) {
        return attempt(day,ref,owner,loginId,false,false,null,false);
    }

    /** 미등록 pack에서의 기존 고정 J9 경로. 관리자에서 매핑을 재검증한 경우만 호출한다. */
    @Transactional
    public Deposit adminPreviewLegacyJudge(LocalDate day,String ref,long owner,String loginId) {
        return attempt(day,ref,owner,loginId,true,true,null,false);
    }

    @Transactional
    public Deposit adminDepositLegacyJudge(LocalDate day,String ref,long owner,String loginId) {
        return attempt(day,ref,owner,loginId,false,true,null,false);
    }

    @Transactional
    public Deposit adminPreviewJudge(LocalDate day,String ref,long owner,String loginId,Instant deadline) {
        if(deadline==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return attempt(day,ref,owner,loginId,true,false,deadline,false);
    }

    @Transactional
    public Deposit adminDepositJudge(LocalDate day,String ref,long owner,String loginId,Instant deadline) {
        if(deadline==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return attempt(day,ref,owner,loginId,false,false,deadline,false);
    }

    /** 수동 선택의 추가 승인 경로만 분리한다. 아래 기존 금융 검산과 쓰기는 동일하다. */
    @Transactional
    public Deposit adminPreviewManualMock(LocalDate day,String ref,long owner,String loginId,Instant deadline) {
        if(deadline==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return attempt(day,ref,owner,loginId,true,false,deadline,true);
    }

    @Transactional
    public Deposit adminDepositManualMock(LocalDate day,String ref,long owner,String loginId,Instant deadline) {
        if(deadline==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return attempt(day,ref,owner,loginId,false,false,deadline,true);
    }

    /** 일반 모의 계정의 추가 시연 급여. HTTP 입력에서 금액/계좌/회사를 받지 않는다. */
    @Transactional
    public Deposit adminPreviewGeneratedMock(LocalDate day,long owner,String login,String persona,Instant deadline) {
        return generatedAttempt(day,owner,login,persona,deadline,null,null,true);
    }

    @Transactional
    public Deposit adminDepositGeneratedMock(LocalDate day,long owner,String login,String persona,Instant deadline,
                                             String expectedRef,long expectedAmount) {
        return generatedAttempt(day,owner,login,persona,deadline,expectedRef,expectedAmount,false);
    }

    private Deposit generatedAttempt(LocalDate day,long owner,String login,String persona,Instant deadline,
                                     String expectedRef,Long expectedAmount,boolean preview) {
        if(!enabled||deadline==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        String accountRef=GeneratedMockPayroll.accountRef(owner,login,persona);
        if(accountRef==null)throw error(ErrorCode.FORBIDDEN);
        if(resetRegistry!=null)resetRegistry.guardTransaction(owner);
        var proof=mydata.requireVerifiedSync(owner);
        var loginRows=jdbc.query("SELECT password_hash FROM users WHERE id=? AND login_id=? FOR UPDATE",
                (rs,n)->rs.getString(1),owner,login);
        if(loginRows.size()!=1||!PasswordVerifier.isActiveHash(loginRows.getFirst()))throw error(ErrorCode.FORBIDDEN);
        OffsetDateTime stamp=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(stamp==null||!day.equals(stamp.atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate())
                ||!day.equals(proof.sourceAsOf().atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate()))throw conflict();
        requireDeadline(stamp,deadline);
        String scope=persona+":MOCK_AGGREGATED";
        var evidence=validatedEvidence(proof,scope,persona);
        var account=PayrollSettingsService.resolve(accounts.findAllOwnedByUserId(owner),proof,accountRef);
        var configured=settings.findAllOwnedByUserId(owner);
        if(configured.size()!=1)throw error(ErrorCode.SETUP_INCOMPLETE);
        var setting=configured.getFirst();
        String company=setting.getCompanyDisplayName(),token=setting.getCompanyMatchToken();
        if(company==null||company.isBlank()||company.length()>100||!CompanyMatchToken.of(company).equals(token)
                ||!Objects.equals(setting.getSalaryAccountId(),account.getId())
                ||setting.getPaydayShiftRule()!=PayrollCalendar.RULE
                ||PayrollCalendar.nextPayday(day,day,setting.getPaydayDayOfMonth(),PayrollCalendar.RULE.name()).isEmpty())
            throw conflict();
        String ref=GeneratedMockPayroll.reference(owner,account.getId(),day,token);
        if(!preview&&!ref.equals(expectedRef))throw conflict();
        var bankProof=proof.proofs().get(Scope.BANK_TRANSACTION.key);
        var syncIds=jdbc.query("""
                SELECT id FROM finance_sync WHERE user_id=? AND endpoint_code='BANK-004'
                  AND source_system='MOCK_MYDATA' AND scope_key=? AND data_as_of=? AND range_end>=?
                """,(rs,n)->rs.getLong(1),owner,scope,proof.sourceAsOf(),day);
        if(bankProof==null||!bankProof.complete()||syncIds.size()!=1||!bankProof.evidenceIds().contains(syncIds.getFirst()))throw conflict();
        long syncId=syncIds.getFirst();
        var prior=transactions.findOwnedByReference(owner,ref);
        if(!prior.isEmpty()){
            var old=prior.getFirst();
            if(prior.size()!=1||!GeneratedMockPayroll.matches(old,owner)||!SalaryPrincipalService.isSalarySource(old)
                    ||!Objects.equals(old.getAccountId(),account.getId())||!Objects.equals(old.getSyncId(),syncId)
                    ||old.getTransAt()==null||!Objects.equals(token,old.getCounterpartyToken())
                    ||!preview&&!Objects.equals(expectedAmount,old.getAmount())
                    ||transactions.hasRelatedReversal(owner,old.getId())
                    ||!Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM payroll_event_receipt WHERE salary_ref=? AND match_state='MATCHED')
                        """,Boolean.class,ref)))throw conflict();
            recheckDeadline(deadline);
            return new Deposit(ref,old.getTransAt(),old.getAmount(),"ALREADY_PAID");
        }
        if(!onboarding.entry(owner).completed())throw error(ErrorCode.SETUP_INCOMPLETE);
        if(!stamp.isAfter(proof.sourceAsOf())||!SetupReceipts.isNewSalary(stamp,receipts.firstCompletedAt(owner)))throw conflict();
        var ledger=transactions.findAllOwnedByUserId(owner);
        // 기존 표준 자료에 이미 있는 과거 급여는 보존한다. 추가 시연 급여는 고객별 월 1회,
        // 당일 실제 합성 급여와 중복하거나 기존 거래 시각을 덮어쓰지 않는다.
        if(ledger.stream().anyMatch(t->t.getCategory()==TransactionCategory.SALARY
                &&(day.equals(t.getTransDate())||(GeneratedMockPayroll.MARKER.equals(t.getRawTransClass())
                &&YearMonth.from(day).equals(YearMonth.from(t.getTransDate()))))))throw conflict();
        if(ledger.stream().anyMatch(t->t.getTransDate().isAfter(day)
                ||(Objects.equals(t.getAccountId(),account.getId())&&day.equals(t.getTransDate())
                    &&(t.getTransAt()==null||!t.getTransAt().isBefore(stamp)))))throw conflict();
        var historical=ledger.stream().filter(t->Objects.equals(t.getAccountId(),account.getId())
                &&SalaryPrincipalService.isSalarySource(t)&&!GeneratedMockPayroll.MARKER.equals(t.getRawTransClass()))
                .sorted(java.util.Comparator.comparing(com.won.payday.transaction.domain.BankTransaction::getTransDate).reversed()).toList();
        if(historical.isEmpty())throw conflict();
        var latest=historical.getFirst();
        if(historical.stream().filter(t->latest.getTransDate().equals(t.getTransDate())).count()!=1
                ||latest.getTransDate().isBefore(day.minusMonths(2))||!Objects.equals(latest.getSyncId(),syncId)
                ||!token.equals(latest.getCounterpartyToken())||transactions.hasRelatedReversal(owner,latest.getId())
                ||!SalaryPrincipalService.hasMinimumPrincipal(latest.getAmount()))throw conflict();
        var batch=verifiedTransactions.read(owner);
        if(!proof.syncId().equals(batch.syncId())||!proof.sourceAsOf().isEqual(batch.sourceAsOf())
                ||batch.decisions().stream().noneMatch(d->d.ref().source()==Source.BANK&&d.ref().id()==latest.getId()&&d.salaryEligible()))
            throw conflict();
        long amount=latest.getAmount();
        if(!preview&&!Objects.equals(expectedAmount,amount))throw conflict();
        Long before=account.getBalance(),withdrawable=account.getWithdrawableAmount();
        if(!WonAmount.isValid(before)||!WonAmount.isValid(withdrawable)||withdrawable>before)throw conflict();
        long after=Math.addExact(before,amount),afterWithdrawable=Math.addExact(withdrawable,amount);
        if(!WonAmount.isValid(after)||!WonAmount.isValid(afterWithdrawable))throw conflict();
        recheckDeadline(deadline);
        if(preview)return new Deposit(ref,stamp,amount,"READY");
        one(jdbc.update("""
                UPDATE bank_account SET balance=?,withdrawable_amount=?
                WHERE id=? AND user_id=? AND balance=? AND withdrawable_amount=? AND balance_as_of=?
                """,after,afterWithdrawable,account.getId(),owner,before,withdrawable,proof.sourceAsOf()));
        one(jdbc.update("""
                INSERT INTO bank_transaction(account_id,sync_id,external_txn_id,source_row_key,dedup_status,
                    trans_date,trans_at,direction,amount,balance_after,memo_masked,category,classification_status,
                    consumption_included,cashflow_included,counterparty_token,raw_trans_class)
                VALUES (?,?,?,?,'CONFIRMED',?,?,'IN',?,?,?,'SALARY','CONFIRMED',false,true,?,?)
                """,account.getId(),syncId,ref,ref,day,stamp,amount,after,"모의 시연 급여",token,GeneratedMockPayroll.MARKER));
        refreshObservations(proof,stamp,day,scope,persona,evidence);
        var fresh=mydata.refreshAfterMockPayroll(proof,stamp,syncId,ref);
        onboarding.preserveAfterMockPayroll(owner,fresh,ref);
        var salary=salaries.get(owner,ref);
        if(salary.eligibility()!=SalaryDtos.Eligibility.ELIGIBLE||!Objects.equals(salary.selectableMaxKrw(),amount))throw conflict();
        var result=events.receive(new SalaryDtos.Event(ref,ref,accountRef,company,stamp,amount,SalaryDtos.Kind.SALARY));
        if(result.state()!=SalaryDtos.Match.MATCHED||!ref.equals(result.salaryId()))throw conflict();
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        return new Deposit(ref,stamp,amount,"PAID");
    }

    private void requireDeadline(OffsetDateTime at,Instant deadline) {
        if(deadline!=null&&(at==null||!at.toInstant().isBefore(deadline)))
            throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }

    private void recheckDeadline(Instant deadline) {
        if(deadline!=null)requireDeadline(jdbc.queryForObject("SELECT clock_timestamp()",
                (rs,n)->rs.getObject(1,OffsetDateTime.class)),deadline);
    }

    private Deposit attempt(LocalDate day,String requestedRef,Long expectedOwner,String expectedLogin,boolean preview,boolean legacyJudge,Instant deadline,boolean manualMock) {
        if(!enabled)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        var plan=expectedOwner==null?pending.resolve(day,requestedRef)
                :manualMock?pending.resolveManualMock(day,requestedRef,expectedOwner,expectedLogin)
                :legacyJudge?pending.resolveLegacyJudge(day,requestedRef,expectedOwner,expectedLogin)
                :pending.resolveAdmin(day,requestedRef,expectedOwner,expectedLogin);
        // 고객 잠금 이전에는 JPA 엔티티를 읽지 않아 이전 잔액이 1차 캐시에 남지 않게 한다.
        var owners=jdbc.query("""
                SELECT user_id FROM bank_account WHERE institution_code=? AND source_account_key=?
                """,(rs,n)->rs.getLong(1),SalaryPrincipalService.WOORI_BANK,plan.accountRef());
        if(owners.size()!=1)throw conflict();
        long owner=owners.getFirst();
        if(expectedOwner!=null && owner!=expectedOwner)throw error(ErrorCode.FORBIDDEN);
        if(resetRegistry!=null)resetRegistry.guardTransaction(owner);
        // 검증 조회가 고객 행 잠금을 획득하고 트랜잭션 끝까지 유지한다.
        var proof=mydata.requireVerifiedSync(owner);
        if(expectedOwner!=null) {
            var approved=jdbc.query("SELECT password_hash FROM users WHERE id=? AND login_id=? FOR UPDATE",
                    (rs,n)->rs.getString(1),owner,expectedLogin);
            if(approved.size()!=1||!PasswordVerifier.isActiveHash(approved.getFirst()))throw error(ErrorCode.FORBIDDEN);
        }
        OffsetDateTime stamp=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(stamp==null||!day.equals(stamp.atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate()))
            throw error(ErrorCode.INVALID_INPUT);
        // 고객 잠금을 기다리는 동안 행사/관리자/확인권의 유효 기한이 지났으면 쓰지 않는다.
        requireDeadline(stamp,deadline);
        var evidenceIds=validatedEvidence(proof,plan.sourceScope(),plan.persona());
        String ref=plan.depositRef();
        var account=PayrollSettingsService.resolve(accounts.findAllOwnedByUserId(owner),proof,plan.accountRef());
        var bankProof=proof.proofs().get(Scope.BANK_TRANSACTION.key);
        var syncIds=jdbc.query("""
                SELECT id FROM finance_sync WHERE user_id=? AND endpoint_code='BANK-004'
                  AND source_system='MOCK_MYDATA' AND scope_key=?
                  AND data_as_of=? AND range_end>=?
                """,(rs,n)->rs.getLong(1),owner,plan.sourceScope(),proof.sourceAsOf(),day);
        if(bankProof==null||!bankProof.complete()||syncIds.size()!=1||!bankProof.evidenceIds().contains(syncIds.getFirst()))
            throw conflict();
        long syncId=syncIds.getFirst();
        var prior=transactions.findOwnedByReference(owner,ref);
        if(!prior.isEmpty()) {
            var old=prior.getFirst();
            if(prior.size()!=1||!ref.equals(old.getSourceRowKey())||!ref.equals(old.getExternalTxnId())
                    ||!SalaryPrincipalService.isSalarySource(old)||old.getTransAt()==null
                    ||!day.equals(old.getTransDate())||!Objects.equals(old.getAmount(),plan.amountKrw())
                    ||!plan.companyToken().equals(old.getCounterpartyToken())
                    ||!Objects.equals(old.getAccountId(),account.getId())||!Objects.equals(old.getSyncId(),syncId)
                    ||!Objects.equals(old.getBalanceAfter(),plan.afterBalanceKrw())
                    ||!SetupReceipts.isNewSalary(old.getTransAt(),receipts.firstCompletedAt(owner)))
                throw conflict();
            recheckDeadline(deadline);
            if(preview)return new Deposit(ref,old.getTransAt(),plan.amountKrw(),"ALREADY_PAID");
            var replay=matched(plan,old.getTransAt());
            return expectedOwner==null?replay:new Deposit(ref,old.getTransAt(),plan.amountKrw(),"ALREADY_PAID");
        }
        if(!onboarding.entry(owner).completed())throw error(ErrorCode.SETUP_INCOMPLETE);
        var configured=settings.findAllOwnedByUserId(owner);
        if(configured.size()!=1)throw conflict();
        var setting=configured.getFirst();
        if(!Objects.equals(setting.getSalaryAccountId(),account.getId())
                ||!plan.companyToken().equals(setting.getCompanyMatchToken())
                ||setting.getPaydayShiftRule()!=PayrollCalendar.RULE
                ||!PayrollCalendar.expectedPayday(YearMonth.from(day),setting.getPaydayDayOfMonth()).filter(day::equals).isPresent()
                ||!Objects.equals(account.getBalance(),plan.beforeBalanceKrw())
                ||!Objects.equals(account.getWithdrawableAmount(),plan.beforeWithdrawableKrw())
                ||!proof.sourceAsOf().isEqual(plan.sourceAsOf())
                ||!stamp.isAfter(proof.sourceAsOf())||!SetupReceipts.isNewSalary(stamp,receipts.firstCompletedAt(owner)))
            throw conflict();
        // 표준 자료/이미 사용한 자료는 변경하지 않는다. 예정 원천의 이전 급여 참조를 정확히 대조한다.
        var ledger=transactions.findAllOwnedByUserId(owner);
        var history=ledger.stream().filter(t->Objects.equals(t.getAccountId(),account.getId())
                    && SalaryPrincipalService.isSalarySource(t))
                .map(t->t.getSourceRowKey()).filter(Objects::nonNull).sorted().toList();
        if(ledger.stream().anyMatch(t->!t.getTransDate().isBefore(day)||plan.withheldRef().equals(t.getSourceRowKey()))
                ||!history.equals(plan.priorSalaryRefs())
                ||!Objects.equals(jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=?",Long.class,owner),0L)
                ||!Objects.equals(jdbc.queryForObject("SELECT result_count FROM finance_sync WHERE id=? AND user_id=?",
                        Integer.class,syncId,owner),plan.beforeSourceCount()))
            throw conflict();
        // 검산 자체가 길어져 종료되는 경우도 첫 금융 쓰기 직전에 다시 확인한다.
        recheckDeadline(deadline);
        if(preview)return new Deposit(ref,stamp,plan.amountKrw(),"READY");
        one(jdbc.update("""
                UPDATE bank_account SET balance=?,withdrawable_amount=?
                WHERE id=? AND user_id=? AND balance=? AND withdrawable_amount=? AND balance_as_of=?
                """,plan.afterBalanceKrw(),plan.afterWithdrawableKrw(),account.getId(),owner,
                plan.beforeBalanceKrw(),plan.beforeWithdrawableKrw(),proof.sourceAsOf()));
        one(jdbc.update("""
                INSERT INTO bank_transaction(account_id,sync_id,external_txn_id,source_row_key,dedup_status,
                    trans_date,trans_at,direction,amount,balance_after,memo_masked,category,classification_status,
                    consumption_included,cashflow_included,counterparty_token)
                VALUES (?,?,?,?,'CONFIRMED',?,?,'IN',?,?,?,'SALARY','CONFIRMED',false,true,?)
                """,account.getId(),syncId,ref,ref,day,stamp,plan.amountKrw(),plan.afterBalanceKrw(),
                "급여: "+plan.company(),plan.companyToken()));
        // 검증된 합성 조회 세대에 연결된 관측 행만 재발행한다. 실제 외부 조회가 아님.
        refreshObservations(proof,stamp,day,plan.sourceScope(),plan.persona(),evidenceIds);
        var fresh=mydata.refreshAfterMockPayroll(proof,stamp,syncId,ref);
        onboarding.preserveAfterMockPayroll(owner,fresh,ref);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        var salary=salaries.get(owner,ref);
        if(salary.eligibility()!=SalaryDtos.Eligibility.ELIGIBLE||!Objects.equals(salary.selectableMaxKrw(),plan.amountKrw()))
            throw conflict();
        var result=matched(plan,stamp);
        return expectedOwner==null?result:new Deposit(ref,stamp,plan.amountKrw(),"PAID");
    }

    private List<Long> validatedEvidence(MockMydataService.VerifiedSync proof,String scope,String persona) {
        var ids=proof.proofs().values().stream().flatMap(p->p.evidenceIds().stream()).distinct().sorted().toList();
        if(ids.isEmpty())throw conflict();
        var args=new ArrayList<Object>();
        args.add(proof.owner());args.addAll(ids);
        args.addAll(List.of(scope,persona+":MOCK_SAVINGS_HISTORY",
                proof.sourceAsOf(),proof.sourceAsOf()));
        var count=jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE user_id=? AND id IN ("
                +String.join(",",Collections.nCopies(ids.size(),"?"))+") AND scope_key IN (?,?)"
                +" AND source_system IN ('MOCK_MYDATA','MOCK_WOORI_CARD') AND data_as_of=? AND requested_at=?",
                Long.class,args.toArray());
        if(!Objects.equals(count,(long)ids.size()))throw conflict();
        return ids;
    }

    private void refreshObservations(MockMydataService.VerifiedSync proof,OffsetDateTime stamp,LocalDate day,
            String scope,String persona,List<Long> ids) {
        String placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));
        // 기존 원천 지문/건수를 확인한 뒤 증빙 FK가 정확히 속한 합성 행만 새 세대로 투영한다.
        String linked=" AND x.sync_id IN ("+placeholders+") AND EXISTS (SELECT 1 FROM finance_sync f"
                +" WHERE f.id=x.sync_id AND f.user_id=? AND f.data_as_of=? AND f.requested_at=?"
                +" AND f.source_system IN ('MOCK_MYDATA','MOCK_WOORI_CARD') AND f.scope_key IN (?,?))";
        for(String table:List.of("bank_account","savings_contract","loan"))
            updateObserved("UPDATE "+table+" x SET balance_as_of=? WHERE x.user_id=? AND x.balance_as_of=?"+linked,
                    List.of(stamp,proof.owner(),proof.sourceAsOf()),ids,proof,scope,persona);
        updateObserved("UPDATE securities_account x SET valuation_at=?,base_date=? WHERE x.user_id=? AND x.valuation_at=?"+linked,
                List.of(stamp,day,proof.owner(),proof.sourceAsOf()),ids,proof,scope,persona);
        updateObserved("UPDATE securities_holding x SET valuation_at=?,base_date=? FROM securities_account a"
                +" WHERE x.account_id=a.id AND a.user_id=? AND x.valuation_at=?"+linked,
                List.of(stamp,day,proof.owner(),proof.sourceAsOf()),ids,proof,scope,persona);
        updateObserved("UPDATE card_bill x SET as_of=? WHERE x.user_id=? AND x.as_of=?"+linked,
                List.of(stamp,proof.owner(),proof.sourceAsOf()),ids,proof,scope,persona);
    }

    private void updateObserved(String sql,List<?> prefix,List<Long> ids,MockMydataService.VerifiedSync proof,
            String scope,String persona) {
        List<Object> args=new ArrayList<>(prefix);
        args.addAll(ids);
        args.addAll(List.of(proof.owner(),proof.sourceAsOf(),proof.sourceAsOf(),scope,
                persona+":MOCK_SAVINGS_HISTORY"));
        jdbc.update(sql,args.toArray());
    }

    private Deposit matched(PendingPayrollSource.Pending plan,OffsetDateTime at) {
        String ref=plan.depositRef();
        var result=events.receive(new SalaryDtos.Event(ref,ref,plan.accountRef(),plan.company(),at,plan.amountKrw(),SalaryDtos.Kind.SALARY));
        if(result.state()!=SalaryDtos.Match.MATCHED||!ref.equals(result.salaryId()))throw conflict();
        return new Deposit(ref,at,plan.amountKrw(),result.state().name());
    }

    private static void one(int n){if(n!=1)throw conflict();}
    private static BusinessException conflict(){return error(ErrorCode.SYNC_CONFLICT);}
    private static BusinessException error(ErrorCode code){return new BusinessException(code);}
}
