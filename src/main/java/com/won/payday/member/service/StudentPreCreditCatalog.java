package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.payday.service.PendingPayrollSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;

/** 별도로 승인된 학생 P01 입금 전 자료만 사용. 심사위원 승인 또는 표준 자료로 우회하지 않는다. */
final class StudentPreCreditCatalog {
    static final String ROOT="mock/signup/student-precredit/";
    private static final int LIMIT=2*1024*1024;
    private static final int MANIFEST_LIMIT=16384;
    private static final JsonMapper JSON=JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final SignupCatalog.Selection selection;
    private final LocalDate date;

    record Manifest(int format,String date,boolean approved,String persona,String sha256) {}

    private StudentPreCreditCatalog(SignupCatalog.Selection selection,LocalDate date) {
        this.selection=selection;this.date=date;
    }

    static StudentPreCreditCatalog readBundled() {
        return readPackaged(new ClassPathResource(ROOT+"manifest.json"),new ClassPathResource(ROOT+"P01.json"));
    }

    static StudentPreCreditCatalog readPackaged(Resource manifest,Resource catalog) {
        try {
            var approval=JSON.readValue(bytes(manifest,MANIFEST_LIMIT),Manifest.class);
            if(approval.format()!=1||!approval.approved()||!"P01".equals(approval.persona()))
                throw unavailable();
            return verify(bytes(catalog,LIMIT),approval.sha256(),LocalDate.parse(approval.date()));
        } catch(IOException|GeneralSecurityException|RuntimeException failure) {
            throw unavailable();
        }
    }

    /** 기존 외부 파일 방식과 명시 승인 해시는 그대로 지원한다. */
    static StudentPreCreditCatalog read(Path file,String digest,LocalDate date) {
        try {
            if(file==null||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))
                throw unavailable();
            byte[] raw;
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){raw=in.readNBytes(LIMIT+1);}
            return verify(raw,digest,date);
        } catch(IOException|GeneralSecurityException|RuntimeException failure) {
            throw unavailable();
        }
    }

    private static byte[] bytes(Resource resource,int limit)throws IOException {
        try(var in=resource.getInputStream()){
            byte[] raw=in.readNBytes(limit+1);
            if(raw.length>limit)throw unavailable();
            return raw;
        }
    }

    private static StudentPreCreditCatalog verify(byte[] raw,String digest,LocalDate date)
            throws IOException,GeneralSecurityException {
        if(date==null||digest==null||!digest.matches("[a-f0-9]{64}")||raw.length>LIMIT
                ||!MessageDigest.isEqual(HexFormat.of().parseHex(digest),
                    MessageDigest.getInstance("SHA-256").digest(raw)))throw unavailable();
        var source=new PendingPayrollSource().student(date);
        var catalog=JSON.readValue(raw,SignupCatalog.Catalog.class);
        if(catalog.approved()||!"P01".equals(source.persona())||!date.toString().equals(catalog.date())
                ||!OffsetDateTime.parse(catalog.sourceAsOf()).isEqual(source.sourceAsOf()))throw unavailable();
        return new StudentPreCreditCatalog(new SignupCatalog.Selection(catalog,SignupSqlGuard.studentPreCreditMasters(catalog)),date);
    }

    SignupCatalog.Selection require(OffsetDateTime now) {
        if(now==null||!date.equals(now.atZoneSameInstant(SignupCatalog.KST).toLocalDate())
                ||OffsetDateTime.parse(selection.catalog().sourceAsOf()).isAfter(now))throw unavailable();
        return selection;
    }

    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
}
