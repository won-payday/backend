package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class StudentBundledPreCreditCatalogTest {
    private static final LocalDate DAY=LocalDate.parse("2026-12-10");
    private static final OffsetDateTime SOURCE=OffsetDateTime.parse("2026-12-10T03:00:00+09:00");
    private static final String EXPECTED="385afc7616ba8a239a2a89fe7836ebfa3abbdaa03ff06d4737276f9040241831";
    private static final JsonMapper JSON=JsonMapper.builder().build();

    @TempDir Path temp;

    private byte[] raw()throws Exception {
        try(var in=new ClassPathResource(StudentPreCreditCatalog.ROOT+"P01.json").getInputStream()){
            return in.readAllBytes();
        }
    }

    private Resource manifest(boolean approved,String persona,LocalDate date,String digest)throws Exception {
        return new ByteArrayResource(JSON.writeValueAsBytes(new StudentPreCreditCatalog.Manifest(1,date.toString(),approved,persona,digest)));
    }

    private void rejected(org.junit.jupiter.api.function.Executable call) {
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,call).getErrorCode());
    }

    @Test @DisplayName("내장 학생 P01은 기존 독립 검산 자료와 바이트/해시 일치, 학생 승인 여부를 별도로 검사")
    void packagedBytesAndApproval()throws Exception {
        byte[] bytes=raw();
        assertEquals(EXPECTED,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        // #227 원천의 12/10 03시 QR 전용 재투영; 양쪽 P01 자료는 동일 바이트.
        // 학생 파일은 별도 경로에 있어 심사위원 pack 제거 이후에도 독립적으로 유지된다.
        var judge=new ClassPathResource("mock/signup/judge-precredit/P01.json");
        if(judge.exists())try(var in=judge.getInputStream()){assertArrayEquals(in.readAllBytes(),bytes);}
        StudentPreCreditCatalog.Manifest configured;
        try(var in=new ClassPathResource(StudentPreCreditCatalog.ROOT+"manifest.json").getInputStream()){
            configured=JSON.readValue(in,StudentPreCreditCatalog.Manifest.class);
        }
        assertEquals(1,configured.format());
        assertEquals("P01",configured.persona());
        assertEquals(DAY.toString(),configured.date());
        assertEquals(EXPECTED,configured.sha256());
        assertNull(SignupCatalog.loadStudent(false,"","",""));
        assertTrue(configured.approved(),"12/10 학생 릴리스는 명시 승인된 manifest가 필요하다");
        var loaded=SignupCatalog.loadStudent(true,"","","");
        assertNotNull(loaded);
        assertEquals("2026-12-demo-date-2026-12-10-pre-credit-p01",loaded.require(SOURCE).catalog().version());
        rejected(()->loaded.require(SOURCE.minusNanos(1)));
        rejected(()->loaded.require(SOURCE.plusDays(1)));
        // 격리 테스트에서만 승인 fixture를 만들며 실제 등록 manifest를 변경하지 않는다.
        var catalog=StudentPreCreditCatalog.readPackaged(manifest(true,"P01",DAY,EXPECTED),new ByteArrayResource(bytes));
        var selection=catalog.require(SOURCE);
        assertEquals("2026-12-demo-date-2026-12-10-pre-credit-p01",selection.catalog().version());
        assertFalse(selection.catalog().approved());
        assertNotNull(selection.rollingMasters());
        rejected(()->catalog.require(SOURCE.minusNanos(1)));
        rejected(()->catalog.require(SOURCE.plusDays(1)));
        rejected(()->catalog.require(null));
    }

    @Test @DisplayName("미승인/다른 persona/날짜/해시/손상/누락/중복 키는 차단")
    void failsClosed()throws Exception {
        byte[] bytes=raw();var resource=new ByteArrayResource(bytes);
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(false,"P01",DAY,EXPECTED),resource));
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(true,"P02",DAY,EXPECTED),resource));
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(true,"P01",DAY.minusDays(1),EXPECTED),resource));
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(true,"P01",DAY,"0".repeat(64)),resource));
        byte[] corrupted=bytes.clone();corrupted[0]=(byte)' ';
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(true,"P01",DAY,EXPECTED),new ByteArrayResource(corrupted)));
        rejected(()->StudentPreCreditCatalog.readPackaged(manifest(true,"P01",DAY,EXPECTED),new ClassPathResource("missing-student-release-test.json")));
        rejected(()->StudentPreCreditCatalog.readPackaged(new ByteArrayResource(("{\"format\":1,\"date\":\"2026-12-10\",\"approved\":false,\"approved\":true,\"persona\":\"P01\",\"sha256\":\""+EXPECTED+"\"}").getBytes(StandardCharsets.UTF_8)),resource));
        rejected(()->StudentPreCreditCatalog.readPackaged(new ByteArrayResource(new byte[16385]),resource));
    }

    @Test @DisplayName("기존 외부 파일은 명시된 세 설정이 완전할 때만 선택하며 잘못된 설정은 내장 자료로 우회하지 않는다")
    void externalPrecedence()throws Exception {
        var file=Files.write(temp.resolve("catalog.json"),raw());
        var loaded=SignupCatalog.loadStudent(true,file.toString(),EXPECTED,DAY.toString());
        assertNotNull(loaded);
        assertNotNull(loaded.require(SOURCE));
        assertNull(SignupCatalog.loadStudent(false,file.toString(),EXPECTED,DAY.toString()));
        assertNull(SignupCatalog.loadStudent(true,file.toString(),"",DAY.toString()));
        assertNull(SignupCatalog.loadStudent(true,"",EXPECTED,DAY.toString()));
        assertNull(SignupCatalog.loadStudent(true,file.toString(),EXPECTED,""));
        assertNull(SignupCatalog.loadStudent(true," ","",""));
        assertNull(SignupCatalog.loadStudent(true,file.toString(),"0".repeat(64),DAY.toString()));
        assertNull(SignupCatalog.loadStudent(true,temp.resolve("missing.json").toString(),EXPECTED,DAY.toString()));
    }

    @Test @DisplayName("실제 내장 심사위원 네 시나리오는 03시부터 순차 선택하고 전일/익일 및 5번째는 차단")
    void judgePackBoundary() {
        var pack=JudgePreCreditCatalog.load();
        assertTrue(pack.configured());
        assertEquals(java.util.List.of("P01","P02","P03","P04"),pack.personas(DAY));
        for(int i=0;i<4;i++) {
            final int index=i;
            rejected(()->pack.choose(SOURCE.minusNanos(1),index));
            assertEquals(pack.personas(DAY).get(i),pack.choose(SOURCE,i).persona());
            assertEquals(SOURCE,OffsetDateTime.parse(pack.choose(SOURCE,i).selection().catalog().sourceAsOf()));
            rejected(()->pack.choose(SOURCE.plusDays(1),index));
        }
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED,
                assertThrows(BusinessException.class,()->pack.choose(SOURCE,4)).getErrorCode());
    }
}
