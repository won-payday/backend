package com.won.payday.payday.dto;

import com.won.payday.global.domain.WonAmount;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public final class SalaryDtos {
    public static final long MAX_KRW = WonAmount.MAX_KRW;

    private SalaryDtos() {}

    public enum Kind { SALARY, BONUS, REIMBURSEMENT, TRANSFER, UNKNOWN }
    public enum Match { MATCHED, IGNORED, UNCONFIRMED }
    public enum Eligibility { ELIGIBLE, UNCONFIRMED, UNAVAILABLE, ALREADY_PLANNED }

    public record Event(@NotBlank @Size(max = 128) String eventId,
                        @NotBlank @Size(max = 128) String transactionRef,
                        @NotBlank @Size(max = 128) String accountRef,
                        @NotBlank @Size(max = 100) String payerLabel,
                        @NotNull OffsetDateTime postedAt,
                        @NotNull @Positive @Max(MAX_KRW) Long amountKrw, @NotNull Kind kind) {
        @Override public String toString() { return "PayrollEvent[redacted]"; }
    }

    public record Matched(String eventId, Match state, String salaryId, boolean notificationSent) {}

    public record Salary(String salaryId, String employerLabel, LocalDate creditedDate, OffsetDateTime creditedAt,
                         long amountKrw, Long selectableMaxKrw, String currency, String existingPlanId,
                         Eligibility eligibility) {}
}
