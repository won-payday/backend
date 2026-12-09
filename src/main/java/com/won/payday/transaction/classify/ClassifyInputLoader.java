package com.won.payday.transaction.classify;

import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.domain.Loan;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.account.domain.SecuritiesAccount;
import com.won.payday.account.repository.*;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.transaction.classify.ClassifyInput.*;
import com.won.payday.transaction.domain.AutoTransfer;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.repository.AutoTransferRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 자동 분류 입력을 한 고객의 소유 데이터로만 읽는다. 모든 조회는 소유권 조건이 있는 저장소 메서드를 거친다.
 * 호출부는 고객 잠금을 이미 잡은 트랜잭션 안에서 부른다.
 */
@Component
@RequiredArgsConstructor
class ClassifyInputLoader {
    /** 증권 계좌로 돈이 들어온 거래 유형. CASH_DEPOSIT은 모의 실행 원장, DEPOSIT은 v5 분석 분류 값이다. 이자(CASH_INTEREST)는 이체가 아니다. */
    static final Set<String> SECURITIES_INBOUND_TYPES = Set.of("CASH_DEPOSIT", "DEPOSIT");

    private final BankTransactionRepository bank;
    private final CardUsageRepository cards;
    private final BankAccountRepository accounts;
    private final LoanRepository loans;
    private final LoanScheduleRepository schedules;
    private final LoanRepaymentRepository repayments;
    private final SavingsContractRepository savings;
    private final SavingsDepositRepository deposits;
    private final SecuritiesAccountRepository securitiesAccounts;
    private final SecuritiesTransactionRepository securities;
    private final CardBillRepository bills;
    private final ExpenseScheduleRepository expenses;
    private final PlannedCashflowRepository cashflows;
    private final AutoTransferRepository autoTransfers;
    private final TransactionMatchRepository matches;

    /** 분류 입력과, 결과를 되돌려 쓸 은행·카드 엔티티(id 기준). */
    record Loaded(ClassifyInput input, Map<Long, BankTransaction> bank, Map<Long, CardUsage> card) {}

    Loaded load(long owner) {
        var bankRows = byId(bank.findAllOwnedByUserId(owner), BankTransaction::getId);
        var cardRows = byId(cards.findAllOwnedByUserId(owner), CardUsage::getId);
        var loanRows = loans.findAllOwnedByUserId(owner);
        var savingsRows = savings.findAllOwnedByUserId(owner);
        var secAccounts = byId(securitiesAccounts.findAllOwnedByUserId(owner), SecuritiesAccount::getId);

        var bankTxns = bankRows.values().stream().filter(t -> t.getAmount() != null && t.getAccountId() != null).map(t -> new BankTxn(t.getId(), t.getAccountId(), t.getTransDate(),
                t.getAmount(), t.getDirection(), t.getDedupStatus(), t.getReversalOfId(), t.getCategory(),
                t.getClassificationStatus(), t.getClassificationSource(), t.getRawTransType(),
                t.getCounterpartyToken(), t.getMemoMasked(), t.getExpenseScheduleId())).toList();
        var cardTxns = cardRows.values().stream().filter(c -> c.getAmount() != null && c.getCardId() != null).map(c -> new CardTxn(c.getId(), c.getCardId(), c.getApprovalDate(),
                c.getAmount(), c.getStatus(), c.getDedupStatus(), c.getReversalOfId(), c.getCategory(),
                c.getClassificationStatus(), c.getClassificationSource(), c.getMerchantToken())).toList();
        var accountRows = accounts.findAllOwnedByUserId(owner).stream().map(a -> new Account(a.getId(),
                a.getInstitutionCode(), a.getAccountType(), a.getAccountStatus(), a.getIsMinus(), a.getCurrencyCode())).toList();
        var loanInfos = loanRows.stream().map(l -> new LoanInfo(l.getId(), l.getRepayAccountId())).toList();
        var scheduleRows = schedules.findAllOwnedByUserId(owner).stream()
                .filter(s -> s.getDueDate() != null && s.getPrincipalDue() != null && s.getInterestDue() != null)
                .map(s -> new ScheduleDue(s.getId(), s.getLoanId(), s.getDueDate(), s.getPrincipalDue(),
                        s.getInterestDue(), s.getOtherDue() == null ? 0L : s.getOtherDue())).toList();
        var repaymentRows = repayments.findAllOwnedByUserId(owner).stream()
                .filter(r -> r.getAmount() != null && r.getTransDate() != null)
                .map(r -> new Repayment(r.getId(), r.getLoanId(), r.getBankTransactionId(), r.getTransDate(),
                        r.getAmount(), r.getTransactionType(), r.getStatus(), r.getReversalOfId())).toList();
        var savingsInfos = savingsRows.stream().map(s -> new SavingsInfo(s.getId(), s.getPaymentAccountId(),
                s.getRequiredMonthlyAmount(), s.getPlannedMonthlyAmount())).toList();
        var depositRows = deposits.findAllOwnedByUserId(owner).stream()
                .filter(d -> d.getAmount() != null && d.getTransactionDate() != null)
                .map(d -> new Deposit(d.getId(), d.getContractId(), d.getBankTransactionId(), d.getTransactionDate(),
                        d.getAmount(), d.getTransactionType(), d.getStatus(), d.getReversalOfId())).toList();
        var securitiesRows = securities.findAllOwnedByUserId(owner).stream()
                .filter(s -> s.getAmount() != null && s.getTransDate() != null && secAccounts.containsKey(s.getAccountId()))
                .map(s -> new SecuritiesIn(s.getId(), s.getAccountId(), secAccounts.get(s.getAccountId()).getLinkedBankAccountId(),
                        s.getBankTransactionId(), s.getTransDate(), s.getAmount(),
                        SECURITIES_INBOUND_TYPES.contains(s.getTransType()), s.getStatus())).toList();
        var billRows = bills.findAllOwnedByUserId(owner).stream().map(b -> new BillInfo(b.getId(),
                b.getSettlementAccountId(), b.getPaymentDueDate(), b.getConfirmedAmount(), b.getPaidAmount(),
                b.getStatus())).toList();
        var expenseRows = expenses.findAllOwnedByUserId(owner).stream().filter(e -> e.getAmount() != null)
                .map(e -> new ExpenseLink(e.getId(), e.getPaymentAccountId(), e.getAmount(), e.getPurpose(),
                        e.getConfirmationStatus())).toList();
        var cashflowRows = cashflows.findAllOwnedByUserId(owner).stream()
                .filter(c -> c.getAmount() != null && c.getScheduledDate() != null)
                .map(c -> new PlannedCashflowInfo(c.getId(), c.getPaymentAccountId(), c.getExpenseScheduleId(),
                        c.getAutoTransferId(), c.getLoanScheduleId(), c.getCardBillId(), c.getSavingsContractId(),
                        c.getScheduledDate(), c.getAmount(), c.getDirection(), c.getStatus(),
                        c.getMatchedTransactionId())).toList();
        var transferRows = autoTransfers.findAllOwnedByUserId(owner).stream().filter(a -> a.getAmount() != null)
                .map(a -> new AutoTransferInfo(a.getId(), a.getSourceAccountId(), a.getDestinationBankAccountId(),
                        a.getAmount(), a.getCycleCode(), a.getCycleDetailCode(), a.getStatus(), a.getRuleStatus(),
                        a.getMemoMasked(), destination(a, loanRows, Loan::getInstitutionCode, Loan::getSourceAccountKey, Loan::getId),
                        destination(a, savingsRows, SavingsContract::getInstitutionCode,
                                SavingsContract::getSourceAccountKey, SavingsContract::getId))).toList();
        var existing = matches.findAllOwnedByUserId(owner).stream().map(ClassifyInputLoader::existing)
                .filter(Objects::nonNull).toList();

        var input = new ClassifyInput(owner, bankTxns, cardTxns, accountRows, loanInfos, scheduleRows, repaymentRows,
                savingsInfos, depositRows, securitiesRows, billRows, expenseRows, cashflowRows, transferRows, existing);
        return new Loaded(input, bankRows, cardRows);
    }

    /** 자동이체 수취 기관·계좌 키가 이 고객의 대출·적금 계약과 같으면 그 계약 id. 하나로 정해지지 않으면 null. */
    private static <T> Long destination(AutoTransfer a, List<T> contracts, Function<T, String> institution,
                                        Function<T, String> key, Function<T, Long> id) {
        if (a.getScheduledOrgCode() == null || a.getDestinationAccountKey() == null) return null;
        var found = contracts.stream().filter(c -> a.getScheduledOrgCode().equals(institution.apply(c))
                && a.getDestinationAccountKey().equals(key.apply(c))).map(id).distinct().toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    private static ExistingMatch existing(TransactionMatch m) {
        if (m.getBankTransactionId() == null || m.getMatchType() == null) return null;
        Long target = switch (m.getMatchType()) {
            case INTERNAL_TRANSFER -> m.getOtherBankTransactionId();
            case CARD_SETTLEMENT -> m.getCardBillId();
            case DEBIT_CARD -> m.getCardUsageId();
            case LOAN_PAYMENT -> m.getLoanRepaymentId();
            case SAVING_PAYMENT -> m.getSavingsDepositId();
            case SECURITIES_TRANSFER -> m.getSecuritiesTransactionId();
            case SCHEDULE_PAYMENT -> m.getPlannedCashflowId();
        };
        return target == null ? null : new ExistingMatch(m.getBankTransactionId(), m.getMatchType(), target, m.getMatchStatus());
    }

    private static <T> Map<Long, T> byId(List<T> rows, Function<T, Long> id) {
        return rows.stream().collect(Collectors.toMap(id, r -> r, (a, b) -> a, LinkedHashMap::new));
    }
}
