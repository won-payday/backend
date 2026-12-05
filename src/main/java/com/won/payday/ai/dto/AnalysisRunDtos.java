package com.won.payday.ai.dto;

import static com.won.payday.global.domain.WonAmount.MAX_KRW;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AnalysisRunDtos {
    private AnalysisRunDtos() {}

    public record SessionInput(@NotBlank @Size(max = 128) String salaryId,
                               @NotNull @Positive @Max(MAX_KRW) Long principalKrw) {}

    public record RunInput(@NotNull @PositiveOrZero Integer planVersion, @Positive @Max(Integer.MAX_VALUE) Long revision) {}

    public record Session(UUID runId, String salaryId, long principalKrw, long unallocatedKrw, int planVersion,
                          long revision, String status, UUID selectedCandidateId, OffsetDateTime expiresAt) {}

    public record Issue(String code, String message, boolean retryable,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        Long shortfallKrw) {
        public Issue(String code, String message, boolean retryable) {
            this(code, message, retryable, null);
        }
    }

    public record Candidates(UUID runId, long revision, long factPackVersion, List<Map<String,Object>> candidates) {}

    public record Run(UUID runId, int planVersion, long revision, UUID snapshotId, Long factPackVersion,
                      String phase, String state, String mode, boolean isCurrent, UUID currentRunId,
                      OffsetDateTime dataAsOf, Object currentQuestion, List<?> speeches, Object impact,
                      List<Issue> issues, OffsetDateTime expiresAt) {}
}
