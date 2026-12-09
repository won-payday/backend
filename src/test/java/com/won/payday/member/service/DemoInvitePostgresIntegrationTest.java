package com.won.payday.member.service;

import com.won.payday.member.service.DemoInviteCredential.Kind;
import com.won.payday.support.ReviewDatabase;
import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Rolling CI에서 #194가 실제 생성·커밋한 여섯 고객을 대상으로 전체 HTTP 인증 경계를 검사한다. */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never",
        "spring.ai.model.chat=none", "app.signup.enabled=false", "app.push.enabled=false",
        "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-batch-review",
        "app.mydata.mock.consent-validity-seconds=86400", "app.mydata.mock.terms-contract-enabled=false"
})
@ActiveProfiles("local")
@EnabledOnOs(OS.LINUX)
@EnabledIfEnvironmentVariable(named = "PAYDAY_DEMO_INVITE_INTEGRATION_TEST", matches = "true")
class DemoInvitePostgresIntegrationTest {
    private static final String PATH = "/api/v1/auth/demo-invite/exchange";
    private static final String ORIGIN = "https://demo.example.invalid";
    private static final String SESSION = "__Host-payday-session";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static DemoInviteConfig config;
    private static List<Long> owners;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry registry) throws Exception {
        String url = ReviewDatabase.url();
        String user = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
        var read = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        owners = read.queryForList("SELECT id FROM public.users WHERE login_id ~ '^D194TESTA[1-6]$' ORDER BY login_id", Long.class);
        assertEquals(6, owners.size());
        Path dir = Files.createTempDirectory("payday-invite-test-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toRealPath();
        Instant now = Instant.now();
        config = new DemoInviteConfig(dir.resolve("invite.ledger"), UUID.randomUUID(), secret(), ORIGIN,
                now.minusSeconds(60).getEpochSecond(), now.plusSeconds(3600).getEpochSecond(), 200, 200, 20,
                Set.copyOf(owners));
        String jwt = secret();
        registry.add("app.jwt.secret", () -> jwt);
        registry.add("app.demo-invite.enabled", () -> true);
        registry.add("app.demo-invite.access-controls-approved", () -> true);
        registry.add("app.demo-invite.path", () -> config.path().toString());
        registry.add("app.demo-invite.event", () -> config.event().toString());
        registry.add("app.demo-invite.key", config::secret);
        registry.add("app.demo-invite.origin", config::origin);
        registry.add("app.demo-invite.starts-at", () -> Instant.ofEpochSecond(config.startsAt()).toString());
        registry.add("app.demo-invite.ends-at", () -> Instant.ofEpochSecond(config.endsAt()).toString());
        registry.add("app.demo-invite.global-limit", config::globalLimit);
        registry.add("app.demo-invite.peer-limit", config::peerLimit);
        registry.add("app.demo-invite.owner-limit", config::ownerLimit);
        registry.add("app.demo-invite.allowed-owners", () -> owners.stream().map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(",")));
    }

    @AfterAll
    static void cleanSyntheticLedger() throws Exception {
        if (config != null) {
            Files.deleteIfExists(config.path());
            Files.deleteIfExists(DemoInviteLedger.lockPath(config.path()));
            Files.deleteIfExists(config.path().getParent());
        }
    }

    @Test
    void fourJudgesEightIndependentCookiesExistingCustomerDataUnchanged() throws Exception {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        var before = jdbc.queryForList("SELECT id,login_id,name,created_at FROM public.users ORDER BY id");
        long plansBefore = jdbc.queryForObject("SELECT count(*) FROM public.allocation_plan", Long.class);
        var ledger = new DemoInviteLedger(config, Clock.systemUTC());
        ledger.initialize();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var qrCookies = new ArrayList<Cookie>();
        var pcCookies = new ArrayList<Cookie>();
        for (int i = 0; i < 4; i++) {
            long owner = owners.get(i);
            String login = "D194TESTA" + (i + 1);
            String hash = jdbc.queryForObject("SELECT password_hash FROM public.users WHERE id=? AND login_id=?",
                    String.class, owner, login);
            var issued = ledger.issue(owner, Set.of(Kind.QR, Kind.PC_CODE), 300, login, hash);
            String qr = issued.get(0).credential(), pc = issued.get(1).credential();
            mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
            mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body(Kind.QR, qr)))
                    .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
            mvc.perform(post(PATH).header("X-Payday-Browser", "1").header(HttpHeaders.ORIGIN, "https://other.example.invalid")
                            .contentType(MediaType.APPLICATION_JSON).content(body(Kind.QR, qr)))
                    .andExpect(status().isForbidden());
            mvc.perform(request(Kind.QR, qr).cookie(new Cookie(SESSION, "stale")))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("DEMO_INVITE_SESSION_CONFLICT"));
            Cookie mobile = exchange(mvc, Kind.QR, qr, owner);
            Cookie desktop = exchange(mvc, Kind.PC_CODE, pc, owner);
            qrCookies.add(mobile); pcCookies.add(desktop);
            mvc.perform(request(Kind.QR, qr)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("DEMO_INVITE_INVALID"));
            mvc.perform(request(Kind.PC_CODE, pc)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("DEMO_INVITE_INVALID"));
            mvc.perform(get("/api/v1/auth/session").header(HttpHeaders.AUTHORIZATION, "Bearer " + mobile.getValue()))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/api/v1/entry").cookie(mobile)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.next").value("CONNECT"));
        }
        for (int i = 0; i < 4; i++) {
            long owner = owners.get(i);
            for (Cookie c : List.of(qrCookies.get(i), pcCookies.get(i))) {
                mvc.perform(get("/api/v1/auth/session").cookie(c)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.userId").value("user_" + owner))
                        .andExpect(jsonPath("$.data.demoInvite").value(true));
            }
        }
        ledger.revoke(owners.getFirst(), Set.of(Kind.QR));
        mvc.perform(get("/api/v1/auth/session").cookie(qrCookies.getFirst())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/session").cookie(pcCookies.getFirst())).andExpect(status().isOk());
        ledger.revokeAll();
        for (Cookie c : pcCookies) mvc.perform(get("/api/v1/auth/session").cookie(c)).andExpect(status().isUnauthorized());
        assertEquals(before, jdbc.queryForList("SELECT id,login_id,name,created_at FROM public.users ORDER BY id"));
        assertEquals(plansBefore, jdbc.queryForObject("SELECT count(*) FROM public.allocation_plan", Long.class));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM public.finance_connection WHERE user_id IN
                    (SELECT id FROM public.users WHERE login_id ~ '^D194TESTA[1-6]$')
                """, Long.class));
    }

    private static Cookie exchange(MockMvc mvc, Kind kind, String raw, long owner) throws Exception {
        var response = mvc.perform(request(kind, raw)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Cookie"))
                .andExpect(jsonPath("$.data.user.id").value("user_" + owner))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn().getResponse();
        String cookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(cookie);
        assertTrue(cookie.startsWith(SESSION + "=") && cookie.contains("HttpOnly")
                && cookie.contains("Secure") && cookie.contains("SameSite=Strict"));
        assertTrue(cookie.contains("Max-Age="));
        long cookieAge = Long.parseLong(cookie.split("Max-Age=")[1].split(";")[0]);
        assertTrue(cookieAge > 0 && cookieAge <= 3600);
        return new Cookie(SESSION, cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';')));
    }

    private static MockHttpServletRequestBuilder request(Kind kind, String raw) {
        return post(PATH).secure(true).header("X-Payday-Browser", "1")
                .header("Sec-Fetch-Site", "same-origin").header(HttpHeaders.ORIGIN, ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body(kind, raw));
    }

    private static String body(Kind kind, String raw) {
        return JSON.writeValueAsString(Map.of("kind", kind.name(), "credential", raw));
    }

    private static String secret() {
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
