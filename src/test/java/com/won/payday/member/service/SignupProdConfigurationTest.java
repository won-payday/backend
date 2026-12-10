package com.won.payday.member.service;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class SignupProdConfigurationTest {
    private StandardEnvironment load(String profile, Map<String, Object> overrides) {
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

    @Test
    @DisplayName("prod 프로필만 GitHub 관리 회원가입 설정을 사용한다")
    void prodDefaults() {
        var env = load("prod", Map.of());
        assertEquals(true, env.getRequiredProperty("app.signup.enabled", Boolean.class));
        assertEquals(true, env.getRequiredProperty("app.signup.rolling-enabled", Boolean.class));
        assertEquals(true, env.getRequiredProperty("app.signup.access-controls-approved", Boolean.class));
        assertEquals(350, env.getRequiredProperty("app.signup.max-accounts", Integer.class));
        assertEquals(240, env.getRequiredProperty("app.signup.max-attempts-per-minute", Integer.class));
        assertEquals(4, env.getRequiredProperty("app.signup.max-in-flight", Integer.class));
        assertEquals(true, env.getRequiredProperty("app.signup.student-enabled", Boolean.class));
        assertEquals(true, env.getRequiredProperty("app.signup.student-pre-credit-enabled", Boolean.class));
        assertEquals("https://wonpayday.site", env.getRequiredProperty("app.signup.student-origin"));
        for (String key : new String[]{"file","digest","date"})
            assertEquals("", env.getRequiredProperty("app.signup.student-pre-credit-"+key));
        assertTrue(env.getRequiredProperty("app.judge.enabled", Boolean.class));
        assertTrue(env.getRequiredProperty("app.judge.access-controls-approved", Boolean.class));
        assertEquals("2026-12-09T18:00:00Z", env.getRequiredProperty("app.judge.starts-at"));
        assertEquals("2026-12-10T15:00:00Z", env.getRequiredProperty("app.judge.ends-at"));
        assertEquals("https://wonpayday.site", env.getRequiredProperty("app.judge.origin"));
        assertEquals(50, env.getRequiredProperty("app.judge.max-accounts", Integer.class));
        assertNotNull(java.util.UUID.fromString(env.getRequiredProperty("app.judge.event")));
        assertEquals("", env.getRequiredProperty("app.judge.key"));
        assertEquals("off", env.getRequiredProperty("app.ai.presentation.mode"));
    }

    @Test
    @DisplayName("local 기본 비활성과 정원 0을 보존한다")
    void localDefaults() {
        var env = load("local", Map.of());
        assertEquals(false, env.getRequiredProperty("app.signup.enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.rolling-enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.access-controls-approved", Boolean.class));
        assertEquals(0, env.getRequiredProperty("app.signup.max-accounts", Integer.class));
        assertEquals(0, env.getRequiredProperty("app.signup.max-attempts-per-minute", Integer.class));
        assertEquals(0, env.getRequiredProperty("app.signup.max-in-flight", Integer.class));
        assertEquals(false, env.getRequiredProperty("app.signup.student-pre-credit-enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.student-enabled", Boolean.class));
        assertEquals("", env.getRequiredProperty("app.signup.student-origin"));
        assertFalse(env.getProperty("app.judge.enabled", Boolean.class, false));
    }

    @Test
    @DisplayName("운영에서 명시한 OFF 및 승인된 런타임 상한이 GitHub 기본값보다 우선한다")
    void explicitRuntimeOverrides() {
        var env = load("prod", Map.of(
                "APP_SIGNUP_ENABLED", "false",
                "APP_SIGNUP_ROLLING_ENABLED", "false",
                "APP_SIGNUP_ACCESS_CONTROLS_APPROVED", "false",
                "APP_SIGNUP_MAX_ACCOUNTS", "40",
                "APP_SIGNUP_MAX_ATTEMPTS_PER_MINUTE", "10",
                "APP_SIGNUP_MAX_IN_FLIGHT", "1"));
        assertEquals(false, env.getRequiredProperty("app.signup.enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.rolling-enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.access-controls-approved", Boolean.class));
        assertEquals(40, env.getRequiredProperty("app.signup.max-accounts", Integer.class));
        assertEquals(10, env.getRequiredProperty("app.signup.max-attempts-per-minute", Integer.class));
        assertEquals(1, env.getRequiredProperty("app.signup.max-in-flight", Integer.class));
    }

    @Test
    @DisplayName("prod의 명시적 정원 및 요청 상한 0은 후보 기본값으로 치환되지 않는다")
    void explicitZeroOverrides() {
        var env = load("prod", Map.of(
                "APP_SIGNUP_MAX_ACCOUNTS", "0",
                "APP_SIGNUP_MAX_ATTEMPTS_PER_MINUTE", "0",
                "APP_SIGNUP_MAX_IN_FLIGHT", "0"));
        assertEquals(0, env.getRequiredProperty("app.signup.max-accounts", Integer.class));
        assertEquals(0, env.getRequiredProperty("app.signup.max-attempts-per-minute", Integer.class));
        assertEquals(0, env.getRequiredProperty("app.signup.max-in-flight", Integer.class));
    }
    @Test
    @DisplayName("학생 자료 prod 후보 기본값도 명시적인 OFF와 외부 설정을 존중한다")
    void explicitStudentOverrides() {
        var env = load("prod", Map.of(
                "APP_SIGNUP_STUDENT_PRE_CREDIT_ENABLED","false",
                "APP_SIGNUP_STUDENT_ENABLED","false",
                "APP_SIGNUP_STUDENT_ORIGIN","https://example.invalid",
                "APP_SIGNUP_STUDENT_PRE_CREDIT_FILE","/review/catalog.json",
                "APP_SIGNUP_STUDENT_PRE_CREDIT_DIGEST","test-only-digest",
                "APP_SIGNUP_STUDENT_PRE_CREDIT_DATE","2026-12-10"));
        assertEquals(false, env.getRequiredProperty("app.signup.student-pre-credit-enabled", Boolean.class));
        assertEquals(false, env.getRequiredProperty("app.signup.student-enabled", Boolean.class));
        assertEquals("https://example.invalid",env.getRequiredProperty("app.signup.student-origin"));
        assertEquals("/review/catalog.json",env.getRequiredProperty("app.signup.student-pre-credit-file"));
        assertEquals("test-only-digest",env.getRequiredProperty("app.signup.student-pre-credit-digest"));
        assertEquals("2026-12-10",env.getRequiredProperty("app.signup.student-pre-credit-date"));
    }

    @Test
    @DisplayName("심사위원의 명시 OFF와 기존 행사 설정이 우선한다")
    void explicitJudgeOverrides() {
        var env = load("prod", Map.of(
                "APP_JUDGE_ENABLED","false",
                "APP_JUDGE_ACCESS_CONTROLS_APPROVED","false",
                "APP_JUDGE_EVENT","11111111-1111-4111-8111-111111111111",
                "APP_JUDGE_ORIGIN","https://example.invalid",
                "APP_JUDGE_STARTS_AT","2026-12-09T21:00:00Z",
                "APP_JUDGE_ENDS_AT","2026-12-10T12:00:00Z",
                "APP_JUDGE_MAX_ACCOUNTS","2",
                "APP_JUDGE_KEY","test-only-value"));
        assertFalse(env.getRequiredProperty("app.judge.enabled",Boolean.class));
        assertFalse(env.getRequiredProperty("app.judge.access-controls-approved",Boolean.class));
        assertEquals("11111111-1111-4111-8111-111111111111",env.getRequiredProperty("app.judge.event"));
        assertEquals("https://example.invalid",env.getRequiredProperty("app.judge.origin"));
        assertEquals("2026-12-09T21:00:00Z",env.getRequiredProperty("app.judge.starts-at"));
        assertEquals("2026-12-10T12:00:00Z",env.getRequiredProperty("app.judge.ends-at"));
        assertEquals(2,env.getRequiredProperty("app.judge.max-accounts",Integer.class));
        assertEquals("test-only-value",env.getRequiredProperty("app.judge.key"));
    }
}
