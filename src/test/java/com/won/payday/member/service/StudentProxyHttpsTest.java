package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.tomcat.autoconfigure.TomcatWebServerFactoryCustomizer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class StudentProxyHttpsTest {
    private static final String ORIGIN = "https://student.example.invalid";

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

    // 실제 Boot Tomcat customizer 및 내장 HTTP 연결을 사용한다. DB, JWT, 실제 가입은 실행하지 않는다.
    private void withServer(Map<String, Object> overrides, Probe test) throws Exception {
        var env = load("prod", overrides);
        var binder = Binder.get(env);
        var serverProps = binder.bind("server", ServerProperties.class).get();
        var tomcatProps = binder.bind("server.tomcat", TomcatServerProperties.class).get();
        var factory = new TomcatServletWebServerFactory(0);
        factory.setAddress(InetAddress.getByName("127.0.0.1"));
        new TomcatWebServerFactoryCustomizer(env, serverProps, tomcatProps, new WebProperties()).customize(factory);
        var gate = new StudentSignupAccess(true, ORIGIN);
        var server = factory.getWebServer(context -> context.addServlet("student-gate", new HttpServlet() {
            @Override
            protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
                try {
                    response.setStatus(gate.requireIfRequested(request, response) ? 200 : 403);
                } catch (BusinessException rejected) {
                    response.setStatus(403);
                }
            }
        }).addMapping("/api/v1/auth/student/prepare"));
        try {
            server.start();
            test.run(server.getPort());
        } finally {
            server.stop();
        }
    }

    @FunctionalInterface
    private interface Probe {
        void run(int port) throws Exception;
    }

    private int call(int port, String proto, String origin, boolean cookie) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/student/prepare"))
                .timeout(Duration.ofSeconds(5))
                .header("Origin", origin)
                .header("X-Payday-Browser", "1")
                .header("X-Payday-Student", "1")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        if (proto != null) builder.header("X-Forwarded-Proto", proto);
        if (cookie) builder.header("Cookie", "__Host-payday-session=synthetic");
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
                .send(builder.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    @DisplayName("신뢰된 실제 peer의 HTTPS만 학생 접근 검사 통과")
    void trustedPeer() throws Exception {
        withServer(Map.of("APP_TRUSTED_GATEWAY_IP_REGEX", "127[.]0[.]0[.]1"), port -> {
            assertEquals(200, call(port, "https", ORIGIN, false));
            assertEquals(403, call(port, "http", ORIGIN, false));
            assertEquals(403, call(port, null, ORIGIN, false));
            assertEquals(403, call(port, "https,http", ORIGIN, false));
            assertEquals(403, call(port, "https", "https://other.example.invalid", false));
            assertEquals(403, call(port, "https", ORIGIN, true));
        });
    }

    @Test
    @DisplayName("프록시 설정 미등록 및 비신뢰 peer의 위조 HTTPS 헤더 거부")
    void untrustedPeer() throws Exception {
        withServer(Map.of(), port -> assertEquals(403, call(port, "https", ORIGIN, false)));
        withServer(Map.of("APP_TRUSTED_GATEWAY_IP_REGEX", ""), port ->
                assertEquals(403, call(port, "https", ORIGIN, false)));
        withServer(Map.of("APP_TRUSTED_GATEWAY_IP_REGEX", "192[.]0[.]2[.]10"), port ->
                assertEquals(403, call(port, "https", ORIGIN, false)));
    }

    @Test
    @DisplayName("PRD 설정은 local 프로필에 적용되지 않는다")
    void profileScope() {
        assertEquals("native", load("prod", Map.of()).getRequiredProperty("server.forward-headers-strategy"));
        assertNull(load("local", Map.of()).getProperty("server.forward-headers-strategy"));
    }
}
