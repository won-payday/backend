package com.won.payday.payday.service;

import static com.won.payday.payday.dto.SalaryDtos.MAX_KRW;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.allocation.repository.AllocationPlanRepository;
import com.won.payday.allocation.repository.FundReservationRepository;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.ReservationStatus;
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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SalaryPrincipalService {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String WOORI_BANK = "0010001";

    private final BankTransactionRepository transactions;
    private final BankAccountRepository accounts;
    private final PaydaySettingRepository settings;
    private final AllocationPlanRepository plans;
    private final FundReservationRepository reservations;
    private final MockMydataService mydata;
    private final VerifiedTransactionReader verifiedTransactions;

    /** #21에서 같은 트랜잭션 안에 이 값을 사용해 세션을 생성한다. */
    public record Principal(long depositTxnId, long salaryAccountId, long depositKrw,
                            long selectedKrw, long unallocatedKrw, LocalDate creditedDate) {}

    private record AvailableSalary(BankTransaction transaction, Salary response) {}

    @Transactional
    public Salary get(long owner, String salaryId) {
        return inspect(owner, salaryId).response();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Principal requirePrincipal(long owner, String salaryId, long selectedKrw) {
        if (!positiveKrw(selectedKrw)) throw new BusinessException(ErrorCode.INVALID_INPUT);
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
                salary.amountKrw() - selectedKrw, salary.creditedDate());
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
        if (plan.isEmpty() && verified.isPresent() && setting.size() == 1
                && Objects.equals(setting.getFirst().getSalaryAccountId(), account.getId())
                && PayrollSettingsService.eligible(account, verified.orElseThrow())
                && isVerifiedSalary(owner, txn.getId())) {
            available = maximum(owner, account, txn);
        }
        var status = plan.isPresent() ? Eligibility.ALREADY_PLANNED
                : available == null ? Eligibility.UNCONFIRMED
                : available == 0 ? Eligibility.UNAVAILABLE : Eligibility.ELIGIBLE;
        var salary = new Salary(txn.getSourceRowKey(), "급여 입금", txn.getTransDate(), txn.getTransAt(), txn.getAmount(),
                available, "KRW", plan.map(AllocationPlanReference::of).orElse(null), status);
        return new AvailableSalary(txn, salary);
    }

    boolean isVerifiedSalary(long owner, long id) {
        return verifiedTransactions.read(owner).decisions().stream()
                .anyMatch(d -> d.ref().source() == Source.BANK && d.ref().id() == id && d.salaryEligible());
    }

    private Long maximum(long owner, BankAccount account, BankTransaction txn) {
        OffsetDateTime asOf = account.getBalanceAsOf();
        if (asOf == null || asOf.atZoneSameInstant(KST).toLocalDate().isBefore(txn.getTransDate())
                || txn.getTransAt() != null && asOf.isBefore(txn.getTransAt())
                || !money(account.getBalance()) || !money(account.getWithdrawableAmount()))
            return null;
        long free = Math.min(account.getBalance(), account.getWithdrawableAmount());
        var scheduled = new HashSet<Long>();
        for (var reserve : reservations.findByUserIdAndAccountId(owner, account.getId())) {
            if (reserve.getStatus() == ReservationStatus.RELEASED || reserve.getStatus() == ReservationStatus.USED)
                continue;
            // 기존 확보금 출처가 불확실해도 신규 원금으로 끌어오지 않는다.
            if (reserve.getStatus() != ReservationStatus.ACTIVE || !money(reserve.getRemainingAmount())
                    || !money(reserve.getReservedAmount()) || reserve.getRemainingAmount() > reserve.getReservedAmount()
                    || reserve.getAsOf() == null || reserve.getAsOf().isAfter(asOf)
                    || reserve.getPlannedCashflowId() != null && !scheduled.add(reserve.getPlannedCashflowId()))
                return null;
            if (reserve.getRemainingAmount() > free) return null;
            free -= reserve.getRemainingAmount();
        }
        return Math.min(txn.getAmount(), free);
    }

    static boolean isSalarySource(BankTransaction txn) {
        return txn.getCategory() == TransactionCategory.SALARY && txn.getDirection() == TransactionDirection.IN
                && txn.getClassificationStatus() == ClassificationStatus.CONFIRMED
                && txn.getDedupStatus() == DedupStatus.CONFIRMED && txn.getReversalOfId() == null
                && txn.getSourceRowKey() != null && !txn.getSourceRowKey().isBlank()
                && txn.getTransDate() != null && positiveKrw(txn.getAmount())
                && (txn.getTransAt() == null || txn.getTransDate().equals(
                        txn.getTransAt().atZoneSameInstant(KST).toLocalDate()));
    }

    static boolean positiveKrw(Long value) {
        return money(value) && value > 0;
    }

    private static boolean money(Long value) {
        return value != null && value >= 0 && value <= MAX_KRW;
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND);
    }
}
