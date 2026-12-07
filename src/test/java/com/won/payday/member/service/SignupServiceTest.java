package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
    @DisplayName("예약 ID와 잘못된 비밀번호 및 닉네임을 거절한다")
    void rejectsInvalidSignup() {
        for (String id : java.util.List.of("PAYDAY", "PAYDAY02", "P01", "P05")) {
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
}
