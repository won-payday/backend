package com.won.payday.admin.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.validation.RequestFields;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AdminResetDtos {
    private AdminResetDtos() {}
    public record Row(String userId,String displayName,String status,LocalDate baselineDate,Long generation) {}
    public record Roster(long registeredUsers,LocalDate businessDate,String nextCursor,List<Row> users) {}
    public record Preview(UUID operationId,LocalDate businessDate,long expiresAtEpochSeconds,
                          List<Row> candidates,int eligibleCount,String ticket) {
        @Override public String toString(){return "AdminResetPreview[REDACTED]";}
    }
    public record Restored(String userId,long generation,String state) {}
    public record Result(UUID operationId,LocalDate businessDate,List<Restored> results) {}
    public record ConfirmInput(@NotNull @Size(min=1,max=24000) String ticket,@NotNull String confirmation) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static ConfirmInput fromJson(Map<String,Object> fields) {
            if(!RequestFields.exactly(fields,Set.of("ticket","confirmation"))
                || !(fields.get("ticket") instanceof String ticket)
                || !(fields.get("confirmation") instanceof String confirmation))
                throw new IllegalArgumentException("초기화 확인값 오류");
            return new ConfirmInput(ticket,confirmation);
        }
        @Override public String toString(){return "AdminResetConfirmInput[REDACTED]";}
    }
}
