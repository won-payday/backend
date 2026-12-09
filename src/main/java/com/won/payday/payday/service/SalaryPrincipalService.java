package com.won.payday.payday.service;

import com.won.payday.global.domain.WonAmount;
import com.won.payday.payday.dto.SalaryDtos.Recommendation;
import com.won.payday.payday.dto.SalaryDtos.RecommendationStatus;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.allocation.repository.AllocationPlanRepository;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.dto.SalaryDtos.Eligibility;
import com.won.payday.payday.dto.SalaryDtos.Salary;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SalaryPrincipalService implements SalaryLookup {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String WOORI_BANK = "0010001";
    public static final String POLICY_VERSION = "salary-remaining-first-debit-v1";
    public static final long MIN_PRINCIPAL_KRW = 200_000L;

    private final BankTransactionRepository transactions;
    private final BankAccountRepository accounts;
    private final PaydaySettingRepository settings;
    private final AllocationPlanRepository plans;
    private final MockMydataService mydata;
    private final VerifiedTransactionReader verifiedTransactions;
    private final SalaryRemainingPrincipalReview remainingReview;
    private final SalaryRecommendation recommendations;

    /** #21에서 같은 트랜잭션 안에 이 값을 사용해 세션을 생성한다. */
    public record Principal(long depositTxnId, long salaryAccountId, long depositKrw,
                            long selectedKrw, long unallocatedKrw, LocalDate creditedDate) {}

    private record AvailableSalary(BankTransaction transaction, Salary response, Long unallocatedBaseKrw) {}

    @Transactional
    @Override
    public Salary get(long owner, String salaryId) {
        return inspect(owner, salaryId).response();
    }

    /** 기본 조회/분석 원금 검증에는 선계산을 실행하지 않는다. */
    @Transactional
    @Override
    public Salary get(long owner, String salaryId, boolean includeRecommendation) {
        var available = inspect(owner, salaryId);
        var salary = available.response();
        if (!includeRecommendation) return salary;
        if (salary.eligibility() == Eligibility.UNCONFIRMED)
            return salary.withRecommendation(Recommendation.unavailable(RecommendationStatus.UNCONFIRMED));
        if (salary.eligibility() != Eligibility.ELIGIBLE || salary.selectableMaxKrw() == null)
            return salary.withRecommendation(Recommendation.unavailable(RecommendationStatus.INELIGIBLE));
        return salary.withRecommendation(recommendations.evaluate(owner, available.transaction().getId(),
                salary.selectableMaxKrw(), salary.creditedAt()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Principal requirePrincipal(long owner, String salaryId, long selectedKrw) {
        if (!positiveKrw(selectedKrw)) throw new BusinessException(ErrorCode.INVALID_INPUT);
        if (!hasMinimumPrincipal(selectedKrw)) throw new BusinessException(ErrorCode.BELOW_MIN_PRINCIPAL);
        var available = inspect(owner, salaryId);
        var salary = available.response();
        if (salary.eligibility() == Eligibility.ALREADY_PLANNED)
            throw new BusinessException(ErrorCode.SALARY_ALREADY_PLANNED);
        if (salary.selectableMaxKrw() == null)
            throw new BusinessException(ErrorCode.SALARY_LIMIT_UNCONFIRMED);
        if (selectedKrw > salary.selectableMaxKrw())
            throw new BusinessException(ErrorCode.INSUFFICIENT_FUNDS);
        var txn = available.transaction();
        return new Principal(txn.getId(), txn.getAccountId(), salary.amountKrw(), selectedKrw,
                available.unallocatedBaseKrw() - selectedKrw, salary.creditedDate());
    }

    private AvailableSalary inspect(long owner, String salaryId) {
        if (salaryId == null || salaryId.isBlank() || salaryId.length() > 128)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        // 금융 조회가 준비되지 않아도 동일 고객 잠금을 유지한다.
        var verified = mydata.findVerifiedSync(owner);
        var rows = transactions.findOwnedByReference(owner, salaryId);
        if (rows.size() != 1) throw notFound();
        var txn = rows.getFirst();
        var account = accounts.findOwnedById(txn.getAccountId(), owner).orElseThrow(SalaryPrincipalService::notFound);
        if (!WOORI_BANK.equals(account.getInstitutionCode()) || !isSalarySource(txn)
                || transactions.hasRelatedReversal(owner, txn.getId()))
            throw notFound();

        var setting = settings.findAllOwnedByUserId(owner);
        var plan = plans.findByDepositTxnIdAndUserId(txn.getId(), owner);
        Long available = null;
        Long unallocatedBase = null;
        if (plan.isEmpty() && verified.isPresent() && setting.size() == 1
                && Objects.equals(setting.getFirst().getSalaryAccountId(), account.getId())
                && PayrollSettingsService.eligible(account, verified.orElseThrow())) {
            var result = remainingReview.evaluate(owner, account, txn, setting.getFirst(), verified.orElseThrow());
            if (result != null) {
                available = result.selectableMaxKrw();
                unallocatedBase = result.heldSalaryKrw();
            }
        }
        var status = plan.isPresent() ? Eligibility.ALREADY_PLANNED
                : available == null ? Eligibility.UNCONFIRMED
                : available == 0 ? Eligibility.UNAVAILABLE : Eligibility.ELIGIBLE;
        var salary = new Salary(txn.getSourceRowKey(), "급여 입금", txn.getTransDate(), txn.getTransAt(), txn.getAmount(),
                available, "KRW", plan.map(AllocationPlanReference::of).orElse(null), status);
        return new AvailableSalary(txn, salary, unallocatedBase);
    }

    boolean isVerifiedSalary(long owner, long id) {
        return verifiedTransactions.read(owner).decisions().stream()
                .anyMatch(d -> d.ref().source() == Source.BANK && d.ref().id() == id && d.salaryEligible());
    }

    /** 거래를 SALARY·CONFIRMED로 확정했다고 가정했을 때의 검증 결과. 저장된 분류는 바꾸지 않는다. */
    boolean isVerifiedSalaryIfConfirmed(long owner, long id) {
        return verifiedTransactions.read(owner, id).decisions().stream()
                .anyMatch(d -> d.ref().source() == Source.BANK && d.ref().id() == id && d.salaryEligible());
    }

    static boolean isSalarySource(BankTransaction txn) {
        return txn.getCategory() == TransactionCategory.SALARY
                && txn.getClassificationStatus() == ClassificationStatus.CONFIRMED && hasSalaryShape(txn);
    }

    /** 분류(SALARY/CONFIRMED)를 제외한 급여 원천의 나머지 조건. */
    static boolean hasSalaryShape(BankTransaction txn) {
        return txn.getDirection() == TransactionDirection.IN
                && txn.getDedupStatus() == DedupStatus.CONFIRMED && txn.getReversalOfId() == null
                && txn.getSourceRowKey() != null && !txn.getSourceRowKey().isBlank()
                && txn.getTransDate() != null && positiveKrw(txn.getAmount())
                && (txn.getTransAt() == null || txn.getTransDate().equals(
                        txn.getTransAt().atZoneSameInstant(KST).toLocalDate()));
    }

    /** 실제 분석 원금 및 급여 추천의 공통 원금 하한. */
    public static boolean hasMinimumPrincipal(Long value) {
        return money(value) && value >= MIN_PRINCIPAL_KRW;
    }

    static boolean positiveKrw(Long value) {
        return money(value) && value > 0;
    }

    private static boolean money(Long value) {
        return WonAmount.isValid(value);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND);
    }
}
