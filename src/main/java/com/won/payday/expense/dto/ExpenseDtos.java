package com.won.payday.expense.dto;

import com.won.payday.global.validation.RequestFields;
import com.won.payday.global.domain.WonAmount;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ExpenseDtos {
    private ExpenseDtos() {}
    public enum Purpose { LIVING, SAVING_INVESTMENT, DEBT, CARD, OTHER }
    public enum Category { FIXED_LIVING, FIXED_SAVING_INVESTMENT, FIXED_DEBT, VARIABLE_INCLUDED, VARIABLE_EXCLUDED, TRANSFER_DUPLICATE, UNKNOWN,
        // 입금 확인용. 입금 거래에만 쓸 수 있다.
        SALARY, OTHER_INCOME }

    /** 화면의 세부 항목. 각 항목의 목적(purpose)은 도메인 ExpenseItemType과 같다. */
    public enum ItemType {
        RENT, MAINTENANCE_FEE, GAS, ELECTRICITY, WATER, TELECOM, INSURANCE, LIVING_TRANSFER, LIVING_OTHER,
        CARD_BILL, SAVINGS_AUTO_DEPOSIT, SECURITIES_TRANSFER, SAVING_INVESTMENT_OTHER, LOAN_INSTALLMENT, DEBT_OTHER, OTHER
    }

    // itemType은 기존 데이터에서 null(세부 항목 미지정), counterpartyLabel은 미입력·금융기관 원천에서 null이다.
    public record Expense(String scheduleId,ItemType itemType,String itemName,String counterpartyLabel,Long amountKrw,int dueDay,
                          String paymentMethod,String paymentAccountRef,Purpose purpose,boolean active,String certainty,
                          LocalDate expectedProcessingDate,String sourceType,Long sourceAmountKrw,LocalDate sourceExpectedProcessingDate) {
        @Override public String toString() { return "Expense[redacted]"; }
    }
    // accountRef는 은행 출금 통장(카드 이용은 null), recurringDay는 같은 출금이 두 달 이상 반복된 날(아니면 null)이다.
    // candidateCategories는 화면에 먼저 보여줄 선택지이며 API-10은 전체 분류를 그대로 허용한다.
    // suggested는 서버가 후보로 추정해 둔 분류이며 추정이 없으면 null이다. 고객은 다른 답으로 확정할 수 있다.
    // suggested가 있으면 candidateCategories에 항상 포함된다(선택지에 없으면 맨 앞에 둔다).
    public record Unclear(String transactionId,LocalDate date,String label,long amountKrw,String accountRef,
                          Integer recurringDay,List<Category> candidateCategories,Category suggested) {
        public Unclear { candidateCategories=List.copyOf(candidateCategories); }
        @Override public String toString() { return "Unclear[redacted]"; }
    }
    public record Expenses(List<Expense> schedules,List<Expense> institutionSchedules,List<Unclear> needsClassification) {
        public Expenses {
            schedules=List.copyOf(schedules);
            institutionSchedules=List.copyOf(institutionSchedules);
            needsClassification=List.copyOf(needsClassification);
        }
    }
    public record ExpenseEdit(@Size(max=128) String scheduleId,ItemType itemType,@NotBlank @Size(max=100) String itemName,
                              @Size(max=100) String counterpartyLabel,
                              @NotNull @Min(0) @Max(WonAmount.MAX_KRW) Long amountKrw,
                              @NotNull @Min(1) @Max(31) Integer dueDay,@NotBlank String paymentMethod,
                              @Size(max=128) String paymentAccountRef,@NotNull Purpose purpose,@NotNull Boolean active) {
        private static final Set<String> REQUIRED=Set.of("itemType","itemName","amountKrw","dueDay","paymentMethod","paymentAccountRef","purpose","active");
        private static final Set<String> ALLOWED=Set.of("scheduleId","itemType","itemName","counterpartyLabel","amountKrw","dueDay",
            "paymentMethod","paymentAccountRef","purpose","active");
        static ExpenseEdit parse(Map<?,?> m) {
            if(!RequestFields.allowed(m, REQUIRED, ALLOWED)
                || m.get("itemType")!=null && !(m.get("itemType") instanceof String)
                || !(m.get("itemName") instanceof String name)
                || m.get("counterpartyLabel")!=null && !(m.get("counterpartyLabel") instanceof String)
                || !(m.get("amountKrw") instanceof Number amount)
                || !(m.get("dueDay") instanceof Number day) || !(m.get("paymentMethod") instanceof String method)
                || !(m.get("purpose") instanceof String purpose) || !(m.get("active") instanceof Boolean active)) throw invalid();
            try {
                if(m.get("itemType")==null && (active || !(m.get("scheduleId") instanceof String id) || id.isBlank())) throw invalid();
                return new ExpenseEdit((String)m.get("scheduleId"),m.get("itemType")==null?null:ItemType.valueOf((String)m.get("itemType")),name,(String)m.get("counterpartyLabel"),
                    new BigDecimal(amount.toString()).longValueExact(),new BigDecimal(day.toString()).intValueExact(),method,
                    (String)m.get("paymentAccountRef"),Purpose.valueOf(purpose),active);
            } catch(RuntimeException e) { throw invalid(); }
        }
    }
    public record ExpensesInput(@NotNull @Size(min=1,max=100) List<@Valid ExpenseEdit> changes) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static ExpensesInput fromJson(Map<String,Object> values) {
            if(!RequestFields.exactly(values, Set.of("changes")) || !(values.get("changes") instanceof List<?> rows)) throw invalid();
            List<ExpenseEdit> edits=new ArrayList<>();
            for(Object row:rows) {
                if(!(row instanceof Map<?,?> m)) throw invalid();
                edits.add(ExpenseEdit.parse(m));
            }
            return new ExpensesInput(List.copyOf(edits));
        }
    }
    public record Classify(@NotNull Category category) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static Classify fromJson(Map<String,Object> values) {
            if(!RequestFields.exactly(values, Set.of("category")) || !(values.get("category") instanceof String category)) throw invalid();
            try { return new Classify(Category.valueOf(category)); }
            catch(IllegalArgumentException e) { throw invalid(); }
        }
    }
    public record Classification(String transactionId,Category category) {}

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
