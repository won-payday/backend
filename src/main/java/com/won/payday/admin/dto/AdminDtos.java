package com.won.payday.admin.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.validation.RequestFields;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AdminDtos {
    private AdminDtos() {}

    public static final int MAX_PAYROLL_TARGETS = 100;
    public static final int MAX_PAYROLL_TICKET_LENGTH = 48000;

    public record Session(boolean authenticated, long expiresAtEpochSeconds) {}
    public record UserRow(String userId, String displayName, String role, String persona,
                          boolean accountActive, String presence, OffsetDateTime lastSeenAt, String setupEvidence,
                          Boolean salaryNotifications, boolean devicePushRegistered,
                          String payrollStatus, Long amountKrw, String notificationStatus, JudgeDetail judge) {
        public UserRow(String userId, String displayName, String role, String persona,
                       boolean accountActive, String presence, OffsetDateTime lastSeenAt, String setupEvidence,
                       Boolean salaryNotifications, boolean devicePushRegistered,
                       String payrollStatus, Long amountKrw, String notificationStatus) {
            this(userId,displayName,role,persona,accountActive,presence,lastSeenAt,setupEvidence,
                    salaryNotifications,devicePushRegistered,payrollStatus,amountKrw,notificationStatus,null);
        }
    }
    public record JudgeDetail(OffsetDateTime registeredAt, String analysisStatus, boolean confirmedPlan) {}
    public record JudgeEvent(long registeredAccounts, int maxAccounts, OffsetDateTime startsAt, OffsetDateTime endsAt) {}
    public record UserPage(long registeredUsers, Long onlineUsers, boolean presenceEnabled,
                           OffsetDateTime observedAt, String nextCursor, List<UserRow> users, JudgeEvent judgeEvent) {
        public UserPage(long registeredUsers, Long onlineUsers, boolean presenceEnabled,
                        OffsetDateTime observedAt, String nextCursor, List<UserRow> users) {
            this(registeredUsers,onlineUsers,presenceEnabled,observedAt,nextCursor,users,null);
        }
    }
    public record Candidate(String userId, String role, String persona, String status,
                            String reason, Long amountKrw) {}
    public record Preview(UUID operationId, String demoDate, long expiresAtEpochSeconds,
                          List<Candidate> candidates, int eligibleCount, String ticket) {
        @Override public String toString() { return "AdminPreview[REDACTED]"; }
    }
    public record Payment(String userId, String state, String reason, Long amountKrw,
                          String salaryId, OffsetDateTime creditedAt, String notificationStatus) {}
    public record BatchResult(UUID operationId, String demoDate, List<Payment> results) {}

    public enum Scope { ALL, SELECTED }
    public record PreviewInput(@NotNull Scope scope, @NotNull @Size(max=MAX_PAYROLL_TARGETS) List<String> userIds) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static PreviewInput fromJson(Map<String,Object> fields) {
            if (!RequestFields.exactly(fields, Set.of("scope","userIds"))
                    || !(fields.get("scope") instanceof String scope)
                    || !(fields.get("userIds") instanceof List<?> ids) || ids.size()>MAX_PAYROLL_TARGETS
                    || ids.stream().anyMatch(id -> !(id instanceof String)))
                throw new IllegalArgumentException("운영 대상 입력 오류");
            return new PreviewInput(Scope.valueOf(scope),ids.stream().map(String.class::cast).toList());
        }
    }
    public record ConfirmInput(@NotNull @Size(min=1,max=MAX_PAYROLL_TICKET_LENGTH) String ticket) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static ConfirmInput fromJson(Map<String,Object> fields) {
            if (!RequestFields.exactly(fields, Set.of("ticket")) || !(fields.get("ticket") instanceof String ticket))
                throw new IllegalArgumentException("운영 확인값 오류");
            return new ConfirmInput(ticket);
        }
        @Override public String toString() { return "AdminConfirmInput[REDACTED]"; }
    }
}
