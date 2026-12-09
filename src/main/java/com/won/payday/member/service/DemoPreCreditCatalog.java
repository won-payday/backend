package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.payday.service.PendingPayrollSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 운영자가 검토한 exact digest의 입금 전 합성 catalog만 허용한다. 공개 가입에서 로드하지 않는다. */
public final class DemoPreCreditCatalog {
    private static final int LIMIT=2*1024*1024;
    private final SignupCatalog.Selection selection;
    private final LocalDate date;

    private DemoPreCreditCatalog(SignupCatalog.Selection selection,LocalDate date) {
        this.selection=selection;this.date=date;
    }

    public static DemoPreCreditCatalog read(Path file,String approvedDigest,LocalDate date) {
        try {
            if(file==null||date==null||approvedDigest==null||!approvedDigest.matches("[a-f0-9]{64}")
                    ||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))throw unavailable();
            byte[] bytes;
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(LIMIT+1);}
            if(bytes.length>LIMIT||!MessageDigest.isEqual(HexFormat.of().parseHex(approvedDigest),
                    MessageDigest.getInstance("SHA-256").digest(bytes)))throw unavailable();
            var plan=new PendingPayrollSource().resolve(date,null);
            var catalog=JsonMapper.builder().build().readValue(bytes,SignupCatalog.Catalog.class);
            if(!"P02".equals(plan.persona())||catalog.approved()
                    ||!date.toString().equals(catalog.date())
                    ||!("2026-12-demo-date-"+date+"-pre-credit-p02").equals(catalog.version())
                    ||!OffsetDateTime.parse(catalog.sourceAsOf()).isEqual(plan.sourceAsOf()))throw unavailable();
            return new DemoPreCreditCatalog(new SignupCatalog.Selection(catalog,SignupSqlGuard.preCreditMasters(catalog)),date);
        } catch(IOException|java.security.GeneralSecurityException|RuntimeException failure) {
            throw unavailable();
        }
    }

    SignupCatalog.Selection require(DemoAccountBatch.Plan plan,OffsetDateTime now) {
        if(!date.equals(plan.date())||plan.personas().stream().anyMatch(p->!"P02".equals(p))
                ||now==null||OffsetDateTime.parse(selection.catalog().sourceAsOf()).isAfter(now))throw unavailable();
        return selection;
    }

    /** 생성 직후 검산. 이미 입금된 표준 자료를 삽입하거나 잘못된 원천이면 여섯 계정 전체를 롤백한다. */
    void verify(JdbcTemplate jdbc,long owner,String loginId) {
        var plans=new PendingPayrollSource().forAdminOwner(date,owner,loginId);
        if(plans.size()!=1)throw unavailable();
        verifySource(jdbc,owner,plans.getFirst());
    }

    static void verifySource(JdbcTemplate jdbc,long owner,PendingPayrollSource.Pending p) {
        var date=p.date();
        var accounts=jdbc.query("""
                SELECT id FROM public.bank_account
                WHERE user_id=? AND source_account_key=? AND institution_code='0010001'
                  AND balance=? AND withdrawable_amount=? AND balance_as_of=?
                """,(rs,n)->rs.getLong(1),owner,p.accountRef(),p.beforeBalanceKrw(),p.beforeWithdrawableKrw(),p.sourceAsOf());
        if(accounts.size()!=1)throw unavailable();
        long account=accounts.getFirst();
        var salaries=jdbc.queryForList("""
                SELECT source_row_key FROM public.bank_transaction
                WHERE account_id=? AND direction='IN' AND category='SALARY' AND counterparty_token=?
                ORDER BY source_row_key
                """,String.class,account,p.companyToken());
        if(!salaries.equals(p.priorSalaryRefs()))throw unavailable();
        Long later=jdbc.queryForObject("""
                SELECT count(*) FROM public.bank_transaction t JOIN public.bank_account b ON b.id=t.account_id
                WHERE b.user_id=? AND (t.trans_date>=? OR t.source_row_key IN (?,?))
                """,Long.class,owner,date,p.withheldRef(),p.depositRef());
        if(!Long.valueOf(0).equals(later))throw unavailable();
        Long evidence=jdbc.queryForObject("""
                SELECT count(*) FROM public.finance_sync WHERE user_id=? AND endpoint_code='BANK-004'
                  AND source_system='MOCK_MYDATA' AND scope_key=? AND data_as_of=? AND requested_at=?
                  AND result_count=? AND range_end>=?
                """,Long.class,owner,p.sourceScope(),p.sourceAsOf(),p.sourceAsOf(),p.beforeSourceCount(),date);
        if(!Long.valueOf(1).equals(evidence))throw unavailable();
        Long setting=jdbc.queryForObject("""
                SELECT count(*) FROM public.payday_setting WHERE user_id=? AND salary_account_id=?
                  AND company_match_token=? AND payday_day_of_month=?
                  AND payday_shift_rule='PREVIOUS_BUSINESS_DAY' AND living_account_id IS NULL
                  AND salary_notification_enabled IS NULL
                """,Long.class,owner,account,p.companyToken(),date.getDayOfMonth());
        if(!Long.valueOf(1).equals(setting))throw unavailable();
    }

    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
}
