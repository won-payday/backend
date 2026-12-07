package com.won.payday.member.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static org.junit.jupiter.api.Assertions.*;

class SignupSqlGuardTest {
    @Test
    @DisplayName("기존 검토 번들 전체의 허용 문법과 SG 계좌 규칙을 확인한다")
    void validCatalog() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        assertFalse(catalog.approved());
        assertDoesNotThrow(() -> SignupSqlGuard.validate(catalog.master(), catalog.plans()));
        for (var entry : catalog.plans().entrySet()) {
            var accounts = entry.getValue().stream().filter(s -> s.startsWith("WITH inserted AS (INSERT INTO public.bank_account ")).toList();
            assertFalse(accounts.isEmpty());
            assertTrue(accounts.stream().allMatch(s -> s.contains("'SG__SIGNUP_OWNER__-")));
        }
    }

    @Test
    @DisplayName("추가 SQL·허용 목록 외 테이블·임의 함수·직접 소유자 ID 및 비네임스페이스 키를 차단한다")
    void refusesDangerousCustomerSql() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        var row = catalog.plans().get("P01").getFirst();
        var bank = catalog.plans().get("P01").stream().filter(s -> s.startsWith("WITH inserted AS (INSERT INTO public.bank_account ")).findFirst().orElseThrow();
        for (String changed : List.of(
                row + " DELETE FROM public.users;",
                row.replace(" RETURNING id)", " RETURNING id), malicious AS (DELETE FROM public.users RETURNING id)"),
                row.replace("public.finance_sync", "public.users"),
                row.replace("'SUCCESS'", "pg_sleep(1)"),
                row.replace("(SELECT id FROM pg_temp.signup_seed_ids WHERE k='P01')", "1"),
                row.replace("WHERE k='P01'", "WHERE k='PRODUCT:FREE'"),
                row.replace("'SUCCESS'", "'SUCCESS' /* bypass */"),
                bank.replace("SG__SIGNUP_OWNER__-", ""),
                bank.replace("SG__SIGNUP_OWNER__-", "SG999-"))) {
            var plans = new LinkedHashMap<>(catalog.plans());
            var rows = new ArrayList<>(plans.get("P01"));
            rows.set(changed.contains("INSERT INTO public.bank_account ") ? rows.indexOf(bank) : 0, changed);
            plans.put("P01", rows);
            assertThrows(IllegalArgumentException.class, () -> SignupSqlGuard.validate(catalog.master(), plans));
        }
    }

    @Test
    @DisplayName("공통 조회에는 임의 고객 테이블이나 추가 명령을 허용하지 않는다")
    void refusesDangerousMasterSql() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        for (String changed : List.of(catalog.master().getFirst() + " DROP TABLE public.users;",
                catalog.master().getFirst().replace("public.product_code", "public.users"),
                catalog.master().getFirst().replace("code_kind='BANK_PRODUCT'", "code_kind='BANK_PRODUCT' OR TRUE"))) {
            var master = new ArrayList<>(catalog.master());
            master.set(0, changed);
            assertThrows(IllegalArgumentException.class, () -> SignupSqlGuard.validate(master, catalog.plans()));
        }
    }
}
