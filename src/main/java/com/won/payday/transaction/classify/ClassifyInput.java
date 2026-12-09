package com.won.payday.transaction.classify;

import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.util.List;

/**
 * 한 고객의 자동 분류 입력. 저장소에서 읽은 값을 필요한 컬럼만 담은 불변 레코드로 옮긴 것이다.
 * 모든 목록은 이 고객의 데이터만 담는다(본인 계좌 판단에 accounts를 쓴다).
 * 거래 참조는 {@link Ref}(TransactionClassificationPolicy 재사용)를 {@link BankTxn#ref()}, {@link CardTxn#ref()}로 얻는다.
 */
public record ClassifyInput(
        long owner,
        List<BankTxn> bank,
        List<CardTxn> card,
        List<Account> accounts,
        List<LoanInfo> loans,
        List<ScheduleDue> loanSchedules,
        List<Repayment> repayments,
        List<SavingsInfo> savings,
        List<Deposit> deposits,
        List<SecuritiesIn> securities,
        List<BillInfo> bills,
        List<ExpenseLink> expenses,
        List<PlannedCashflowInfo> cashflows,
        List<AutoTransferInfo> autoTransfers,
        List<ExistingMatch> existing) {

    public ClassifyInput {
        bank = List.copyOf(bank);
        card = List.copyOf(card);
        accounts = List.copyOf(accounts);
        loans = List.copyOf(loans);
        loanSchedules = List.copyOf(loanSchedules);
        repayments = List.copyOf(repayments);
        savings = List.copyOf(savings);
        deposits = List.copyOf(deposits);
        securities = List.copyOf(securities);
        bills = List.copyOf(bills);
        expenses = List.copyOf(expenses);
        cashflows = List.copyOf(cashflows);
        autoTransfers = List.copyOf(autoTransfers);
        existing = List.copyOf(existing);
    }

    /** 은행 거래. 매칭과 규칙 분류(Task 4)가 함께 쓴다. */
    public record BankTxn(long id, long accountId, LocalDate date, long amount, TransactionDirection direction,
                          DedupStatus dedupStatus, Long reversalOfId, TransactionCategory category,
                          ClassificationStatus classificationStatus, ClassificationSource classificationSource,
                          String rawType, String counterpartyToken, String memoMasked, Long expenseScheduleId) {
        public Ref ref() { return new Ref(Source.BANK, id); }
    }

    /** 카드 사용 내역. 날짜는 승인일. */
    public record CardTxn(long id, long cardId, LocalDate date, long amount, CardUsageStatus status,
                          DedupStatus dedupStatus, Long reversalOfId, TransactionCategory category,
                          ClassificationStatus classificationStatus, ClassificationSource classificationSource,
                          String merchantToken) {
        public Ref ref() { return new Ref(Source.CARD, id); }
    }

    public record Account(long id, String institutionCode, String accountType, String accountStatus,
                          Boolean isMinus, String currencyCode) {}

    public record LoanInfo(long id, Long repayAccountId) {}

    /** 대출 상환 일정 한 회차. 예정 원리금 = principalDue + interestDue + otherDue. */
    public record ScheduleDue(long id, long loanId, LocalDate dueDate, long principalDue, long interestDue, long otherDue) {
        public long totalDue() { return principalDue + interestDue + otherDue; }
    }

    /** 대출 상환 기록. 은행 거래 FK가 있으면 그것으로 확정한다. */
    public record Repayment(long id, long loanId, Long bankTransactionId, LocalDate date, long amount,
                            LoanRepaymentType type, FinancialTransactionStatus status, Long reversalOfId) {}

    public record SavingsInfo(long id, Long paymentAccountId, Long requiredMonthlyAmount, Long plannedMonthlyAmount) {}

    /** 적금 납입 기록. */
    public record Deposit(long id, long contractId, Long bankTransactionId, LocalDate date, long amount,
                          SavingsTransactionType type, FinancialTransactionStatus status, Long reversalOfId) {}

    /** 증권 계좌 거래. inbound는 증권 계좌로 돈이 들어온 거래(입금)인지 여부. */
    public record SecuritiesIn(long id, long accountId, Long linkedBankAccountId, Long bankTransactionId,
                               LocalDate date, long amount, boolean inbound, FinancialTransactionStatus status) {}

    public record BillInfo(long id, Long settlementAccountId, LocalDate paymentDueDate,
                           Long confirmedAmount, Long paidAmount, CardBillStatus status) {}

    /** 고객 등록 정기지출(expense_schedule). */
    public record ExpenseLink(long id, Long paymentAccountId, long amount, ExpensePurpose purpose,
                              ExpenseConfirmationStatus confirmationStatus) {}

    /**
     * 예정 현금흐름(planned_cashflow). 대출·카드·적금 일정에서 파생된 행은 해당 유형으로만 연결되므로
     * loanScheduleId·cardBillId·savingsContractId가 모두 null인 행만 SCHEDULE_PAYMENT 후보가 된다.
     */
    public record PlannedCashflowInfo(long id, Long paymentAccountId, Long expenseScheduleId, Long autoTransferId,
                                      Long loanScheduleId, Long cardBillId, Long savingsContractId,
                                      LocalDate scheduledDate, long amount, PlannedCashflowDirection direction,
                                      PlannedCashflowStatus status, Long matchedTransactionId) {}

    /**
     * 자동이체. destinationLoanId·destinationSavingsContractId는 수취 계좌가 이 고객의 대출·적금 계약으로
     * 확인된 경우의 계약 id다(확인하지 못하면 null). 고정생활비 후보에서 대출·적금 이체를 빼는 데 쓴다.
     */
    public record AutoTransferInfo(long id, Long sourceAccountId, Long destinationBankAccountId, long amount,
                                   String cycleCode, String cycleDetailCode, AutoTransferStatus status,
                                   AutoTransferRuleStatus ruleStatus, String memoMasked,
                                   Long destinationLoanId, Long destinationSavingsContractId) {}

    /** 이미 만들어진 연결. targetId는 type이 가리키는 상대 원천 id(INTERNAL_TRANSFER는 입금 은행 거래 id). */
    public record ExistingMatch(long bankTransactionId, TransactionMatchType type, long targetId,
                                TransactionMatchStatus status) {}
}
