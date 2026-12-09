package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.payday.service.PendingPayrollSource;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import tools.jackson.databind.json.JsonMapper;

/** 학생 P01 입금 전 검토 자료의 승인된 정확한 digest만 사용. 자동 승인/다른 자료 fallback 금지. */
final class StudentPreCreditCatalog {
    private static final int LIMIT=2*1024*1024;
    private final SignupCatalog.Selection selection;
    private final LocalDate date;

    private StudentPreCreditCatalog(SignupCatalog.Selection selection,LocalDate date) {
        this.selection=selection;this.date=date;
    }

    static StudentPreCreditCatalog read(Path file,String digest,LocalDate date) {
        try {
            if(file==null||date==null||digest==null||!digest.matches("[a-f0-9]{64}")
                    ||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))throw unavailable();
            byte[] bytes;
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(LIMIT+1);}
            if(bytes.length>LIMIT||!MessageDigest.isEqual(HexFormat.of().parseHex(digest),
                    MessageDigest.getInstance("SHA-256").digest(bytes)))throw unavailable();
            var source=new PendingPayrollSource().student(date);
            var catalog=JsonMapper.builder().build().readValue(bytes,SignupCatalog.Catalog.class);
            if(catalog.approved()||!date.toString().equals(catalog.date())
                    ||!OffsetDateTime.parse(catalog.sourceAsOf()).isEqual(source.sourceAsOf()))throw unavailable();
            return new StudentPreCreditCatalog(new SignupCatalog.Selection(catalog,SignupSqlGuard.studentPreCreditMasters(catalog)),date);
        } catch(java.io.IOException|java.security.GeneralSecurityException|RuntimeException failure) {
            throw unavailable();
        }
    }

    SignupCatalog.Selection require(OffsetDateTime now) {
        if(now==null||!date.equals(now.atZoneSameInstant(SignupCatalog.KST).toLocalDate())
                ||OffsetDateTime.parse(selection.catalog().sourceAsOf()).isAfter(now))throw unavailable();
        return selection;
    }

    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
}
