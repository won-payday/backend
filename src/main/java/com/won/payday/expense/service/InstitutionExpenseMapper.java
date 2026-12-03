package com.won.payday.expense.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.dto.ExpenseDtos.Expense;
import com.won.payday.expense.dto.ExpenseDtos.ItemType;
import com.won.payday.expense.dto.ExpenseDtos.Purpose;
import com.won.payday.global.domain.FinanceEnums.CashflowSourceKind;
import com.won.payday.global.domain.FinanceEnums.ExpenseItemType;
import com.won.payday.global.domain.FinanceEnums.ExpensePurpose;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowDirection;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.List;
import java.util.Objects;

final class InstitutionExpenseMapper {
    private InstitutionExpenseMapper() {}

    static String accountRef(List<BankAccount> accounts, Long id) {
        return accounts.stream()
            .filter(a -> Objects.equals(a.getId(), id))
            .map(BankAccount::getSourceAccountKey)
            .findFirst()
            .orElse(null);
    }
    static String sourceRef(long owner, long id) {
        return SetupReferences.ref(owner, "expense-source", id);
    }
    static String scheduleRef(long owner, ExpenseSchedule e) {
        return e.getOriginCashflowId() == null ? SetupReferences.ref(owner, "expense", e.getId())
                                               : sourceRef(owner, e.getOriginCashflowId());
    }
    static boolean sourceCandidate(PlannedCashflow f) {
        return f.getDirection() == PlannedCashflowDirection.OUT
            && f.getStatus() == PlannedCashflowStatus.SCHEDULED && f.getExpenseScheduleId() == null
            && f.getScheduledDate() != null && f.getPaymentAccountId() != null
            && (f.getSourceKind() == CashflowSourceKind.LOAN || f.getSourceKind() == CashflowSourceKind.CARD
                || f.getSourceKind() == CashflowSourceKind.SAVINGS
                || f.getSourceKind() == CashflowSourceKind.AUTO_TRANSFER && f.getSavingsContractId() != null);
    }
    static boolean terminalOrigin(PlannedCashflow f) {
        return f.getDirection() == PlannedCashflowDirection.OUT && f.getExpenseScheduleId() == null
            && (f.getStatus() == PlannedCashflowStatus.PAID
                || f.getStatus() == PlannedCashflowStatus.CANCELLED)
            && (f.getSourceKind() == CashflowSourceKind.LOAN || f.getSourceKind() == CashflowSourceKind.CARD
                || f.getSourceKind() == CashflowSourceKind.SAVINGS
                || f.getSourceKind() == CashflowSourceKind.AUTO_TRANSFER && f.getSavingsContractId() != null);
    }
    static ExpensePurpose sourcePurpose(PlannedCashflow f) {
        return switch (f.getSourceKind()) {
            case LOAN -> ExpensePurpose.DEBT;
            case CARD -> ExpensePurpose.CARD;
            case SAVINGS, AUTO_TRANSFER -> ExpensePurpose.SAVING_INVESTMENT;
            default -> throw new BusinessException(ErrorCode.EXPENSE_CONFLICT);
        };
    }
    static ExpenseItemType sourceItemType(PlannedCashflow f) {
        return switch (sourcePurpose(f)) {
            case DEBT -> ExpenseItemType.LOAN_INSTALLMENT;
            case CARD -> ExpenseItemType.CARD_BILL;
            case SAVING_INVESTMENT -> ExpenseItemType.SAVINGS_AUTO_DEPOSIT;
            default -> throw new BusinessException(ErrorCode.EXPENSE_CONFLICT);
        };
    }
    static Expense sourceExpense(long owner, PlannedCashflow f, List<BankAccount> accounts) {
        ExpensePurpose purpose = sourcePurpose(f);
        String label = switch (purpose) {
            case DEBT -> "대출 상환금";
            case CARD -> "카드대금";
            case SAVING_INVESTMENT -> "저축·투자 납입금";
            default -> throw new BusinessException(ErrorCode.EXPENSE_CONFLICT);
        };
        // 금융기관 원천 일정의 받는 분은 기관 정보라 표시하지 않는다(null).
        return new Expense(sourceRef(owner, f.getId()), ItemType.valueOf(sourceItemType(f).name()), label,
            null, f.getAmount(), f.getScheduledDate().getDayOfMonth(),
            purpose == ExpensePurpose.CARD ? "CARD" : "BANK", accountRef(accounts, f.getPaymentAccountId()),
            Purpose.valueOf(purpose.name()), true,
            f.getAmount() == null || f.getExpectedProcessingDate() == null ? "UNKNOWN"
                                                                           : f.getCertainty().name(),
            f.getExpectedProcessingDate(), "MOCK_SOURCE", f.getAmount(), f.getExpectedProcessingDate());
    }
}
