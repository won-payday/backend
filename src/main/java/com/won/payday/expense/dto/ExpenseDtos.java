package com.won.payday.expense.dto;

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
    public enum Category { FIXED_LIVING, FIXED_SAVING_INVESTMENT, FIXED_DEBT, VARIABLE_INCLUDED, VARIABLE_EXCLUDED, TRANSFER_DUPLICATE, UNKNOWN }

    public record Expense(String scheduleId,String counterpartyLabel,Long amountKrw,int dueDay,
                          String paymentMethod,String paymentAccountRef,Purpose purpose,boolean active,String certainty,
                          LocalDate expectedProcessingDate,String sourceType,Long sourceAmountKrw,LocalDate sourceExpectedProcessingDate) {
        @Override public String toString() { return "Expense[redacted]"; }
    }
    public record Unclear(String transactionId,LocalDate date,String label,long amountKrw) {}
    public record Expenses(List<Expense> schedules,List<Unclear> needsClassification) {
        public Expenses { schedules=List.copyOf(schedules); needsClassification=List.copyOf(needsClassification); }
    }
    public record ExpenseEdit(@Size(max=128) String scheduleId,@NotBlank @Size(max=100) String counterpartyLabel,
                              @NotNull @Min(0) @Max(9007199254740991L) Long amountKrw,
                              @NotNull @Min(1) @Max(31) Integer dueDay,@NotBlank String paymentMethod,
                              @Size(max=128) String paymentAccountRef,@NotNull Purpose purpose,@NotNull Boolean active) {
        static ExpenseEdit parse(Map<?,?> m) {
            if(m==null || !m.keySet().containsAll(Set.of("counterpartyLabel","amountKrw","dueDay","paymentMethod","paymentAccountRef","purpose","active"))
                || !Set.of("scheduleId","counterpartyLabel","amountKrw","dueDay","paymentMethod","paymentAccountRef","purpose","active").containsAll(m.keySet())
                || !(m.get("counterpartyLabel") instanceof String label) || !(m.get("amountKrw") instanceof Number amount)
                || !(m.get("dueDay") instanceof Number day) || !(m.get("paymentMethod") instanceof String method)
                || !(m.get("purpose") instanceof String purpose) || !(m.get("active") instanceof Boolean active)) throw invalid();
            try {
                return new ExpenseEdit((String)m.get("scheduleId"),label,new BigDecimal(amount.toString()).longValueExact(),
                    new BigDecimal(day.toString()).intValueExact(),method,(String)m.get("paymentAccountRef"),Purpose.valueOf(purpose),active);
            } catch(RuntimeException e) { throw invalid(); }
        }
    }
    public record ExpensesInput(@NotNull @Size(min=1,max=100) List<@Valid ExpenseEdit> changes) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static ExpensesInput fromJson(Map<String,Object> values) {
            if(values==null || !values.keySet().equals(Set.of("changes")) || !(values.get("changes") instanceof List<?> rows)) throw invalid();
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
            if(values==null || !values.keySet().equals(Set.of("category")) || !(values.get("category") instanceof String category)) throw invalid();
            try { return new Classify(Category.valueOf(category)); }
            catch(IllegalArgumentException e) { throw invalid(); }
        }
    }
    public record Classification(String transactionId,Category category) {}

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
