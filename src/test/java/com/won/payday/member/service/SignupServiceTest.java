package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class SignupServiceTest {
    @Test
    @DisplayName("과거 검토 번들은 설정을 켜도 승인되지 않는다")
    void unapprovedCatalogCannotActivate() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        assertFalse(catalog.approved());
        assertEquals(5, catalog.plans().size());
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, assertThrows(BusinessException.class,
                () -> new SignupCatalog(true, 100, catalog).requireApproved(OffsetDateTime.parse(catalog.sourceAsOf())))
                .getErrorCode());
        assertThrows(BusinessException.class, () -> new SignupCatalog(false, 100, catalog)
                .requireApproved(OffsetDateTime.parse(catalog.sourceAsOf())));
    }

    @Test
    @DisplayName("동적 검토 전용 자료는 승인 플래그를 바꿔도 가입에 사용할 수 없다")
    void rollingReviewCannotActivate() throws Exception {
        var review = SignupCatalog.read("mock/signup/review-catalog.json");
        String version = "rolling-signup-review-" + review.date();
        var rolling = new SignupCatalog.Catalog(version, review.date(), review.sourceAsOf(),
                false, review.master(), review.plans());
        assertThrows(BusinessException.class,
                () -> new SignupCatalog(true, 10, rolling).requirePrepared());
        assertThrows(IllegalArgumentException.class, () -> new SignupCatalog.Catalog(
                version, review.date(), review.sourceAsOf(), true, review.master(), review.plans()));
    }

    @Test
    @DisplayName("승인 번들도 당일·원천 시각·양수 가입 한도를 모두 만족해야 한다")
    void approvedCatalogStillRequiresRuntimeGates() throws Exception {
        var review = SignupCatalog.read("mock/signup/review-catalog.json");
        var approved = new SignupCatalog.Catalog(review.version(),review.date(),review.sourceAsOf(),true,review.master(),review.plans());
        var sourceTime = OffsetDateTime.parse(approved.sourceAsOf());
        assertSame(approved, new SignupCatalog(true, 10, approved).requireApproved(sourceTime));
        assertThrows(BusinessException.class, () -> new SignupCatalog(true, 10, approved).requireApproved(sourceTime.minusSeconds(1)));
        assertThrows(BusinessException.class, () -> new SignupCatalog(true, 10, approved).requireApproved(sourceTime.plusDays(1)));
        assertThrows(BusinessException.class, () -> new SignupCatalog(true, 0, approved).requireApproved(sourceTime));
        assertThrows(BusinessException.class, () -> new SignupCatalog(false, 10, approved).requireApproved(sourceTime));
    }

    @Test
    @DisplayName("같은 배포 이미지에 승인된 여러 날짜가 있어도 KST 당일 자료만 선택한다")
    void selectsApprovedDailyCatalogWithoutRedeploy() throws Exception {
        var review = SignupCatalog.read("mock/signup/review-catalog.json");
        var date1 = java.time.LocalDate.parse("2026-12-08");
        var date2 = date1.plusDays(1);
        var date3 = date2.plusDays(1);
        var first = new SignupCatalog.Catalog(review.version(), date1.toString(), date1 + "T00:00:00+09:00", true, review.master(), review.plans());
        var second = new SignupCatalog.Catalog(review.version(), date2.toString(), date2 + "T00:00:00+09:00", true, review.master(), review.plans());
        var third = new SignupCatalog.Catalog(review.version(), date3.toString(), date3 + "T00:00:00+09:00", false, review.master(), review.plans());
        var daily = new SignupCatalog(true, 20, java.util.Map.of(date1, first, date2, second, date3, third));
        assertSame(first, daily.requireApproved(OffsetDateTime.parse("2026-12-08T14:59:59Z")));
        assertSame(second, daily.requireApproved(OffsetDateTime.parse("2026-12-08T15:00:00Z")));
        assertThrows(BusinessException.class, () -> daily.requireApproved(OffsetDateTime.parse("2026-12-10T00:00:00+09:00")));
        assertThrows(BusinessException.class, () -> daily.requireApproved(OffsetDateTime.parse("2026-12-11T00:00:00+09:00")));
        assertThrows(IllegalArgumentException.class, () -> new SignupCatalog(true, 20, java.util.Map.of(date2, first)));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("정상 미승인 기본 자료는 오류 로그 없이 로딩한다")
    void intentionalOffIsNotCatalogCorruption(CapturedOutput output) throws Exception {
        var resolver = mock(ResourcePatternResolver.class);
        when(resolver.getResource("classpath:mock/signup/catalog.json"))
                .thenReturn(new ClassPathResource("mock/signup/catalog.json"));
        when(resolver.getResources("classpath*:mock/signup/dates/*.json")).thenReturn(new Resource[0]);
        var loaded = SignupCatalog.loadProduction(resolver);
        assertFalse(loaded.isEmpty());
        assertTrue(loaded.values().stream().noneMatch(SignupCatalog.Catalog::approved));
        assertFalse(output.getAll().contains("SIGNUP_CATALOG_INVALID"));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, assertThrows(BusinessException.class,
                () -> new SignupCatalog(true, 10, loaded).requirePrepared()).getErrorCode());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("날짜별 자료 손상·탐색 오류는 전체 가입을 닫고 원문 없는 고정 경고만 남긴다")
    void catalogFailureLogsWithoutLeakingContent(CapturedOutput output) throws Exception {
        var resolver = mock(ResourcePatternResolver.class);
        when(resolver.getResource("classpath:mock/signup/catalog.json"))
                .thenReturn(new ClassPathResource("mock/signup/catalog.json"));
        var broken = new ByteArrayResource("SYNTHETIC_PRIVATE_CATALOG_MARKER".getBytes(StandardCharsets.UTF_8));
        when(resolver.getResources("classpath*:mock/signup/dates/*.json"))
                .thenReturn(new Resource[]{broken})
                .thenThrow(new IOException("SYNTHETIC_PRIVATE_EXCEPTION_MARKER"));
        for (int attempt = 0; attempt < 2; attempt++) {
            var loaded = SignupCatalog.loadProduction(resolver);
            assertTrue(loaded.isEmpty());
            var closed = new SignupCatalog(true, 10, loaded);
            assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                    assertThrows(BusinessException.class, closed::requirePrepared).getErrorCode());
        }
        assertEquals(2, output.getAll().split("SIGNUP_CATALOG_INVALID", -1).length - 1);
        assertFalse(output.getAll().contains("SYNTHETIC_PRIVATE_CATALOG_MARKER"));
        assertFalse(output.getAll().contains("SYNTHETIC_PRIVATE_EXCEPTION_MARKER"));
    }

    @Test
    @DisplayName("예약 ID와 잘못된 비밀번호 및 닉네임을 거절한다")
    void rejectsInvalidSignup() {
        for (String id : java.util.List.of("PAYDAY", "PAYDAY02", "P01", "P05", "D194ABCDE1", "D194ABCDE6", "STUABC1", "J9ABCDEF12")) {
            assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE, assertThrows(BusinessException.class,
                    () -> SignupService.validate(new SignupInput(id, "synthetic-test", "체험"))).getErrorCode());
        }
        for (var input : java.util.List.of(new SignupInput("abc", "synthetic-test", "체험"),
                new SignupInput("TEST", "short", "체험"),
                new SignupInput("TEST", "가".repeat(25), "체험"),
                new SignupInput("TEST", "synthetic-test", " \n"))) {
            assertEquals(ErrorCode.INVALID_INPUT, assertThrows(BusinessException.class,
                    () -> SignupService.validate(input)).getErrorCode());
        }
        assertDoesNotThrow(() -> SignupService.validate(new SignupInput("USER1", "synthetic-test", "체험")));
    }

    @Test
    @DisplayName("가입용 해시는 기존 로그인과 동일한 BCrypt 경계를 유지한다")
    void hashesForExistingLogin() {
        var verifier = new PasswordVerifier();
        var raw = "synthetic-" + java.util.UUID.randomUUID();
        var hash = verifier.encodeForSignup(raw);
        assertTrue(PasswordVerifier.isActiveHash(hash));
        assertTrue(verifier.matches(raw, hash));
        assertThrows(BusinessException.class, () -> verifier.encodeForSignup("가".repeat(25)));
    }
    @Test
    @DisplayName("학생 가입은 예약된 학생 ID만 허용하고 일반 가입은 학생 ID를 만들 수 없다")
    void studentNamespaceIsSeparate() {
        var input=new SignupInput("STUCLASS1","synthetic-test","체험");
        assertDoesNotThrow(()->SignupService.validate(input,true));
        assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE,assertThrows(BusinessException.class,
                ()->SignupService.validate(input)).getErrorCode());
        for(String id:java.util.List.of("USER1","STU","PAYDAY","D194ABCDE1","J9ABCDEF12"))
            assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE,assertThrows(BusinessException.class,
                    ()->SignupService.validate(new SignupInput(id,"synthetic-test","체험"),true)).getErrorCode());
    }

    @Test
    @DisplayName("학생 가입은 승인된 금융 복제의 P01만 선택하고 일반 가입 경계를 재사용한다")
    void studentSignupSelectsP01() {
        var catalog=mock(SignupCatalog.class);
        var provisioner=mock(SignupProvisioner.class);
        var passwords=mock(PasswordVerifier.class);
        var tokens=mock(com.won.payday.global.security.JwtTokenService.class);
        var admission=new SignupAdmission(true,10,2,System::nanoTime);
        var selection=mock(SignupCatalog.Selection.class);
        var now=OffsetDateTime.parse("2026-12-09T00:00:00+09:00");
        var input=new SignupInput("STUCLASS1","synthetic-test","체험");
        when(provisioner.databaseNow()).thenReturn(now);
        when(catalog.requireStudentSelection(now)).thenReturn(selection);
        when(catalog.maxAccounts()).thenReturn(10);
        when(passwords.encodeForSignup(input.password())).thenReturn("synthetic-hash");
        when(provisioner.createSelected(input,"synthetic-hash",selection,"P01",10))
                .thenReturn(new SignupProvisioner.Created(101L,"체험"));
        when(tokens.issue(101L,"synthetic-hash")).thenReturn("synthetic-token");
        var service=new SignupService(catalog,provisioner,passwords,tokens,admission);
        assertEquals("user_101",service.signup(input,true).user().id());
        verify(provisioner).createSelected(input,"synthetic-hash",selection,"P01",10);
        assertThrows(BusinessException.class,()->service.signup(input));
        verify(provisioner).databaseNow();
        verifyNoMoreInteractions(provisioner);
    }
}
