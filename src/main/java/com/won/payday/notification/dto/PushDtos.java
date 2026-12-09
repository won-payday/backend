package com.won.payday.notification.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public final class PushDtos {
    private PushDtos() {}
    public record Config(boolean enabled, String vapidPublicKey, boolean inAppEnabled) {
        public Config(boolean enabled,String vapidPublicKey) { this(enabled,vapidPublicKey,enabled); }
    }
    public record Keys(@NotBlank @Size(max=100) String p256dh,
                       @NotBlank @Size(max=32) String auth) {}
    public record Subscription(@NotNull UUID deviceId,
                               @NotBlank @Size(max=2048) String endpoint,
                               @Positive @Max(253402300799999L) Long expirationTime,
                               @NotNull @Valid Keys keys) {}
    public record Heartbeat(@NotNull UUID deviceId, @NotNull UUID clientId,
                            @NotNull @Min(1) @Max(9007199254740991L) Long sequence,
                            @NotNull Boolean active,
                            @NotNull @Size(max=100) List<@NotNull UUID> acknowledgedNotificationIds) {}
    public record SalaryNotification(UUID notificationId,String type) {}
    public record HeartbeatResult(boolean notificationsEnabled,boolean subscribed,List<SalaryNotification> notifications) {}
    public record Mutation(boolean success) {}
}
