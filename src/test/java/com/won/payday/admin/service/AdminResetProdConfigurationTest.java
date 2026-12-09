package com.won.payday.admin.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminResetProdConfigurationTest {
    private StandardEnvironment load(String profile, Map<String,Object> overrides) {
        var env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new MapPropertySource("test-config-location",
                Map.of("spring.config.location", "classpath:/application.yml")));
        env.getPropertySources().addFirst(new MapPropertySource("test-overrides", overrides));
        env.setActiveProfiles(profile);
        ConfigDataEnvironmentPostProcessor.applyTo(env);
        return env;
    }

    private boolean flag(StandardEnvironment env,String suffix) {
        return env.getRequiredProperty("app.admin."+suffix,Boolean.class);
    }

    @Test void prodActivationCandidateRequiresSeparateDeploymentApproval() {
        var env=load("prod",Map.of());
        assertTrue(flag(env,"reset-enabled"));
        assertTrue(flag(env,"reset-registry-active"));
        assertTrue(flag(env,"reset-online-approved"));
        assertFalse(flag(env,"reset-maintenance"));
        assertFalse(flag(env,"enabled"));
        assertFalse(flag(env,"access-controls-approved"));
    }

    @Test void localRemainsDisabled() {
        var env=load("local",Map.of());
        assertFalse(flag(env,"reset-enabled"));
        assertFalse(flag(env,"reset-registry-active"));
        assertFalse(flag(env,"reset-online-approved"));
        assertFalse(flag(env,"reset-maintenance"));
    }

    @Test void explicitOffTakesPrecedenceForEveryResetGate() {
        var env=load("prod",Map.of("APP_ADMIN_RESET_ENABLED","false",
                "APP_ADMIN_RESET_REGISTRY_ACTIVE","false","APP_ADMIN_RESET_ONLINE_APPROVED","false"));
        assertFalse(flag(env,"reset-enabled"));
        assertFalse(flag(env,"reset-registry-active"));
        assertFalse(flag(env,"reset-online-approved"));
        assertFalse(flag(env,"reset-maintenance"));
    }

    @Test void stoppingNewResetsPreservesActiveRegistry() {
        var env=load("prod",Map.of("APP_ADMIN_RESET_ENABLED","false",
                "APP_ADMIN_RESET_ONLINE_APPROVED","false"));
        assertFalse(flag(env,"reset-enabled"));
        assertTrue(flag(env,"reset-registry-active"));
        assertFalse(flag(env,"reset-online-approved"));
    }

    @Test void resetRequestFlagCannotBypassEitherIndependentGate() {
        var access=mock(AdminAccess.class);
        var registry=mock(AdminResetRegistry.class);
        var jdbc=mock(JdbcTemplate.class);
        when(registry.active()).thenReturn(false);
        var missingRegistry=new AdminResetService(access,registry,jdbc,true,true);
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class,()->missingRegistry.users(null,50)).getErrorCode());
        when(registry.active()).thenReturn(true);
        var missingApproval=new AdminResetService(access,registry,jdbc,true,false);
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class,()->missingApproval.users(null,50)).getErrorCode());
        var stopped=new AdminResetService(access,registry,jdbc,false,true);
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class,()->stopped.users(null,50)).getErrorCode());
        verifyNoInteractions(jdbc);
    }
}
