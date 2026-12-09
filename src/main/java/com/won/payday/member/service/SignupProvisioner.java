package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 승인된 불변 템플릿으로 신규 고객을 생성한다. rolling 경로만 별도 모의 약정 버전을 추가한다. */
@Service
@RequiredArgsConstructor
public class SignupProvisioner {
    // 선택 기능: 기존 직접 생성 테스트/슬라이스에서도 안전한 no-op.
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminRealtimeService adminRealtime;
    private final JdbcTemplate jdbc;
    private final MockSourceReplay replay;
    private final MockMydataPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;

    record Created(long owner, String name) {}

    OffsetDateTime databaseNow() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs, n) -> rs.getObject(1, OffsetDateTime.class));
    }

    @Transactional
    public Created create(SignupInput input, String hash, SignupCatalog.Catalog catalog,
                          String persona, int maxAccounts) {
        var created=createInternal(input, hash, catalog, null, persona, maxAccounts);
        captureInitial(created,catalog);
        return created;
    }

    @Transactional
    public Created createSelected(SignupInput input, String hash, SignupCatalog.Selection selection,
                                  String persona, int maxAccounts) {
        if (selection == null || selection.catalog() == null
                || (selection.rollingMasters() == null && !selection.catalog().approved())) throw unavailable();
        var catalog=selection.catalog();
        boolean p01PreCredit=catalog.version().endsWith("-pre-credit-p01");
        boolean p02PreCredit=catalog.version().endsWith("-pre-credit-p02");
        boolean p03or04PreCredit=catalog.version().endsWith("-pre-credit-p03")||catalog.version().endsWith("-pre-credit-p04");
        boolean judge=JudgeAccessService.reserved(input.loginId());
        boolean judgePreCredit=judge&&(p01PreCredit||p02PreCredit||p03or04PreCredit);
        if(p01PreCredit&&(!"P01".equals(persona)||(!judge&&!StudentSignupAccess.isStudentLoginId(input.loginId()))
                ||selection.rollingMasters()==null))throw unavailable();
        if(p03or04PreCredit&&!judge)throw unavailable();
        if(judgePreCredit&&(selection.rollingMasters()==null||!List.of("P01","P02","P03","P04").contains(persona)
                ||!catalog.version().equals("2026-12-demo-date-"+catalog.date()+"-pre-credit-"+persona.toLowerCase(java.util.Locale.ROOT))))
            throw unavailable();
        var created=createInternal(input, hash, catalog, selection.rollingMasters(), persona, maxAccounts);
        if(p01PreCredit||judgePreCredit) {
            var plans=new com.won.payday.payday.service.PendingPayrollSource().forAdminOwner(
                    LocalDate.parse(catalog.date()),created.owner(),input.loginId()).stream()
                    .filter(p->p.persona().equals(persona)).toList();
            if(plans.size()!=1)throw unavailable();
            DemoPreCreditCatalog.verifySource(jdbc,created.owner(),plans.getFirst());
            // 금융 원천 검증 후 최초 백업 전, 표시명과 생활비 계좌만 채운다.
            // 알림 동의는 고객 선택 전 null을 유지한다.
            var plan=plans.getFirst();
            one(jdbc.update("""
                    UPDATE public.payday_setting s
                    SET company_display_name=?, living_account_id=s.salary_account_id
                    FROM public.bank_account b
                    WHERE s.user_id=? AND b.user_id=s.user_id AND b.id=s.salary_account_id
                      AND b.source_account_key=? AND s.company_match_token=?
                      AND s.payday_day_of_month=? AND s.payday_shift_rule='PREVIOUS_BUSINESS_DAY'
                    """,plan.company(),created.owner(),plan.accountRef(),plan.companyToken(),plan.date().getDayOfMonth()));
        }
        captureInitial(created,catalog);
        return created;
    }

    private void captureInitial(Created created,SignupCatalog.Catalog catalog) {
        if(resetRegistry!=null)resetRegistry.captureNew(created.owner(),LocalDate.parse(catalog.date()),catalog.version());
    }

    private Created createInternal(SignupInput input, String hash, SignupCatalog.Catalog catalog,
                                   SignupSqlGuard.RollingMasters rolling, String persona, int maxAccounts) {
        if (!PasswordVerifier.isActiveHash(hash) || !SignupCatalog.PERSONAS.contains(persona)
                || maxAccounts < 1) throw unavailable();
        // 다중 WAS에서도 신규 가입 수와 동시 생성 순서를 직렬화한다.
        jdbc.execute("SELECT pg_advisory_xact_lock(149, 1)");
        var now = databaseNow();
        if ((catalog.approved() || rolling != null) && !LocalDate.parse(catalog.date())
                .equals(now.atZoneSameInstant(SignupCatalog.KST).toLocalDate())) throw unavailable();
        OffsetDateTime sourceAsOf = OffsetDateTime.parse(catalog.sourceAsOf());
        if (sourceAsOf.isAfter(now)) throw unavailable();
        Long existing = jdbc.queryForObject("SELECT count(*) FROM public.users WHERE login_id=?", Long.class, input.loginId());
        if (existing == null || existing > 0) throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
        // 가입 고객의 은행 원천 키는 반드시 SG<양수 고객 ID>-로 생성한다(템플릿 검증기·테스트).
        Long count = jdbc.queryForObject("""
                SELECT count(DISTINCT user_id) FROM public.bank_account
                WHERE source_account_key ~ '^SG[0-9]+-'
                """, Long.class);
        if (count == null || count >= maxAccounts) throw new BusinessException(ErrorCode.SIGNUP_LIMIT_REACHED);

        List<Long> created = jdbc.query("""
                INSERT INTO public.users (login_id,password_hash,name,created_at)
                VALUES (?,?,?,clock_timestamp())
                ON CONFLICT (login_id) DO NOTHING RETURNING id
                """, (rs, n) -> rs.getLong(1), input.loginId(), hash, input.name().strip());
        if (created.isEmpty()) throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
        if (created.size() != 1 || created.getFirst() <= 0) throw unavailable();
        long owner = created.getFirst();

        jdbc.execute("SET LOCAL standard_conforming_strings = on");
        jdbc.execute("CREATE TEMP TABLE signup_seed_ids (k text PRIMARY KEY, id bigint NOT NULL) ON COMMIT DROP");
        one(jdbc.update("INSERT INTO pg_temp.signup_seed_ids(k,id) VALUES (?,?)", persona, owner));
        if (rolling != null) {
            // 기존 검토 SQL과 동일한 잠금 순서. 공유 기존 약정 UPDATE 금지.
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("LOCK TABLE public.product_terms, public.savings_benefit IN SHARE ROW EXCLUSIVE MODE");
        }
        for (String sql : catalog.master()) {
            var insert = rolling == null ? null : rolling.byLookup().get(sql);
            if (insert != null) {
                int rows = jdbc.update(insert.sql(), insert.args().toArray());
                if (rows != 0 && rows != 1) throw unavailable();
            }
            // 기존 행은 값이 완전히 일치할 때만 참조한다.
            one(jdbc.update(sql.substring(0, sql.length() - 1)));
        }
        if (rolling != null) {
            for (var entry : rolling.benefitCounts().entrySet()) {
                Long actual = jdbc.queryForObject("""
                        SELECT count(*) FROM public.savings_benefit
                        WHERE terms_id=(SELECT id FROM pg_temp.signup_seed_ids WHERE k=?)
                        """, Long.class, entry.getKey());
                if (actual == null || actual.longValue() != entry.getValue()) throw unavailable();
            }
        }
        // 템플릿은 빌드 시 생성한 불변 SQL이다. 동적 치환은 DB가 발급한 양수 내부 ID만 허용한다.
        List<String> statements = catalog.plans().get(persona);
        for (String sql : statements) one(jdbc.update(sql.substring(0, sql.length() - 1)
                .replace(SignupCatalog.OWNER_MARKER, Long.toString(owner))));
        Long staged = jdbc.queryForObject("SELECT count(*) FROM pg_temp.signup_seed_ids", Long.class);
        if (staged == null || staged != 1L + catalog.master().size() + statements.size()) throw unavailable();
        jdbc.execute("DROP TABLE pg_temp.signup_seed_ids");

        // 고객별 원천 기준시각, 참조 건수, 조회 성공/빈 원천을 기존 검증기로 재검사한다.
        if (!policy.requireEnabled(owner, databaseNow()).isEqual(sourceAsOf)
                || replay.snapshot(owner, sourceAsOf).values().stream().anyMatch(p -> !p.complete())) {
            throw unavailable();
        }
        if (rolling != null && !LocalDate.parse(catalog.date())
                .equals(databaseNow().atZoneSameInstant(SignupCatalog.KST).toLocalDate())) throw unavailable();
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        return new Created(owner, input.name().strip());
    }

    private static void one(int rows) {
        if (rows != 1) throw unavailable();
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
