package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot.ExpenseScheduleRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import java.time.LocalDate;
import java.util.Objects;

/** 분석과 적용 후 조회가 공유하는 기존 합성 변동생활비 전망 식별 규칙. */
public final class VariableLivingForecast {
    private VariableLivingForecast() {}

    private record Flow(Long expenseId, Long account, String sourceKind, String sourceType, String direction,
                        String status, String certainty, LocalDate scheduled, LocalDate processing,
                        Long amount, boolean unlinked) {}
    private record Expense(Long id, Long account, String sourceType, String name, String scheduleType,
                           String confirmation, Boolean active, String purpose, String paymentMethod,
                           LocalDate date, Long amount, boolean unlinked) {}

    public static boolean matches(PlannedCashflowRow f, ExpenseScheduleRow e, LocalDate from, LocalDate next) {
        return matches(new Flow(f.expenseScheduleId(), f.paymentAccountId(), f.sourceKind(), f.sourceType(),
                f.direction(), f.status(), f.certainty(), f.scheduledDate(), f.expectedProcessingDate(), f.amount(),
                f.matchedTransactionId()==null && f.processedAt()==null && f.autoTransferId()==null
                        && f.loanScheduleId()==null && f.cardBillId()==null && f.savingsContractId()==null),
                new Expense(e.id(), e.paymentAccountId(), e.sourceType(), e.name(), e.scheduleType(),
                        e.confirmationStatus(), e.active(), e.purpose(), e.paymentMethod(), e.expenseDate(), e.amount(),
                        e.paymentCardId()==null && e.originCashflowId()==null), from, next);
    }

    public static boolean matches(PlannedCashflow f, ExpenseSchedule e, LocalDate from, LocalDate next) {
        return matches(new Flow(f.getExpenseScheduleId(), f.getPaymentAccountId(), name(f.getSourceKind()),
                name(f.getSourceType()), name(f.getDirection()), name(f.getStatus()), name(f.getCertainty()),
                f.getScheduledDate(), f.getExpectedProcessingDate(), f.getAmount(),
                f.getMatchedTransactionId()==null && f.getProcessedAt()==null && f.getAutoTransferId()==null
                        && f.getLoanScheduleId()==null && f.getCardBillId()==null && f.getSavingsContractId()==null),
                new Expense(e.getId(), e.getPaymentAccountId(), name(e.getSourceType()), e.getName(),
                        name(e.getScheduleType()), name(e.getConfirmationStatus()), e.getActive(),
                        name(e.getPurpose()), name(e.getPaymentMethod()), e.getExpenseDate(), e.getAmount(),
                        e.getPaymentCardId()==null && e.getOriginCashflowId()==null), from, next);
    }

    private static String name(Enum<?> value) { return value == null ? null : value.name(); }

    private static boolean matches(Flow f, Expense e, LocalDate from, LocalDate next) {
        return "EXPENSE".equals(f.sourceKind()) && "MOCK".equals(f.sourceType()) && "OUT".equals(f.direction())
                && "SCHEDULED".equals(f.status()) && "ESTIMATED".equals(f.certainty())
                && f.expenseId()!=null && Objects.equals(f.expenseId(), e.id())
                && f.processing()!=null && !f.processing().isBefore(from) && f.processing().isBefore(next)
                && f.amount()!=null && f.amount()>0 && f.account()!=null && f.unlinked()
                && "MOCK".equals(e.sourceType()) && "변동 생활비 예상".equals(e.name())
                && "ONE_TIME".equals(e.scheduleType()) && "ESTIMATED".equals(e.confirmation())
                && Boolean.TRUE.equals(e.active()) && "LIVING".equals(e.purpose()) && "BANK".equals(e.paymentMethod())
                && e.unlinked() && Objects.equals(e.account(), f.account())
                && Objects.equals(e.date(), f.scheduled()) && Objects.equals(e.amount(), f.amount());
    }
}
