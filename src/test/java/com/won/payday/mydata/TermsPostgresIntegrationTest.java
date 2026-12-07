package com.won.payday.mydata;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.won.payday.global.security.JwtTokenService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.dto.MydataDtos.Grant;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** 실제 격리 PostgreSQL + HTTP. 기존 demo-v1 테스트 44건과 별도 컨텍스트에서 실행한다. */
@SpringBootTest(properties={
    "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
    "app.ai.provider=none",
    "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v2",
    "app.mydata.mock.terms-contract-enabled=true","app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_MYDATA_INTEGRATION_TEST",matches="true")
@Transactional
class TermsPostgresIntegrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String SENTINEL="!MOCK_FIXTURE_LOGIN_DISABLED!";
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired JwtTokenService jwt;
    @Autowired SetupReceipts receipts;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url=ReviewDatabase.url();
        String user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key=new byte[32]; new SecureRandom().nextBytes(key);
        registry.add("spring.datasource.url",()->url);
        registry.add("spring.datasource.username",()->user);
        registry.add("spring.datasource.password",()->password);
        registry.add("app.jwt.secret",()->Base64.getEncoder().encodeToString(key));
    }
    @BeforeEach
    void setup() {
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
    }
    private record Customer(long id,String token) {}
    // #139 이전 DTO의 정확한 필드 구성으로 구 지문을 별도 재현한다.
    private record LegacyGrant(Institution institution,List<String> scopes,Boolean accepted,String termsVersion) {}
    private Customer customer(String login) {
        long id=jdbc.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,login);
        String hash=new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        assertEquals(1,jdbc.update("UPDATE users SET password_hash=? WHERE id=? AND password_hash=?",hash,id,SENTINEL));
        em.clear();
        return new Customer(id,"Bearer "+jwt.issue(id,hash));
    }
    private Map<?,?> read(Customer c,String path,int expected) throws Exception {
        var r=mvc.perform(get("/api/v1"+path).header("Authorization",c.token())).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(r,Map.class);
    }
    private Map<?,?> send(Customer c,String path,String key,Map<String,?> body,int expected) throws Exception {
        var r=mvc.perform(post("/api/v1"+path).header("Authorization",c.token()).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(r,Map.class);
    }
    private Map<?,?> data(Map<?,?> response) {
        assertEquals(true,response.get("success")); return (Map<?,?>)response.get("data");
    }
    private String error(Map<?,?> response) { return (String)((Map<?,?>)response.get("error")).get("code"); }
    private Map<?,?> doc(Customer c,String id) throws Exception {
        var docs=(List<?>)data(read(c,"/consents/documents",200)).get("documents");
        return docs.stream().map(x->(Map<?,?>)x).filter(x->id.equals(x.get("documentId"))).findFirst().orElseThrow();
    }
    private Map<?,?> current(Customer c,String id) throws Exception {
        var rows=(List<?>)data(read(c,"/consents/status",200)).get("consents");
        return rows.stream().map(x->(Map<?,?>)x).filter(x->id.equals(x.get("documentId"))).findFirst().orElseThrow();
    }
    private Map<String,?> service(Customer c,boolean accepted) throws Exception {
        var d=doc(c,"SERVICE_TERMS");
        return Map.of("termsVersion",d.get("version"),"documentHash",d.get("documentHash"),"accepted",accepted);
    }
    private Map<String,?> grant(Customer c,String id,boolean accepted) throws Exception {
        var d=doc(c,id);
        return Map.of("institution",id,"scopes",d.get("scopes"),"termsVersion",d.get("version"),
                "documentHash",d.get("documentHash"),"accepted",accepted);
    }
    private List<String> institutions(Customer c,String prefix) throws Exception {
        List<String> ids=new ArrayList<>();
        for(String id:List.of("BANK","CARD","SECURITIES"))
            ids.add((String)data(send(c,"/consents",prefix+"-"+id,grant(c,id,true),201)).get("consentId"));
        return ids;
    }
    private List<String> connect(Customer c,String prefix) throws Exception {
        data(send(c,"/consents/service-terms",prefix+"-terms",service(c,true),201));
        return institutions(c,prefix);
    }
    private String sync(Customer c,List<String> ids,String key) throws Exception {
        String ref=(String)data(send(c,"/syncs",key,Map.of("consentIds",ids),202)).get("syncId");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+ref,200)).get("state"));
        return ref;
    }
    private void payroll(Customer c) throws Exception {
        mvc.perform(put("/api/v1/settings/payroll").header("Authorization",c.token()).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001",
                    "employer","모의회사 P01","payday",25,"notifications",false,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"))))
                .andExpect(status().isOk());
    }

    @Test @DisplayName("원문 카탈로그는 네 개 필수 문서·해시·실제 범위와 GPT 안내를 제공한다")
    void documentCatalog() throws Exception {
        mvc.perform(get("/api/v1/consents/documents")).andExpect(status().isUnauthorized());
        Customer c=customer("P01");
        var cat=data(read(c,"/consents/documents",200));
        assertEquals(true,cat.get("enforced"));
        assertEquals(4,((List<?>)cat.get("documents")).size());
        var service=doc(c,"SERVICE_TERMS");
        assertTrue(service.get("body").toString().contains("OpenAI GPT"));
        assertNull(service.get("validitySeconds"));
        assertEquals(Set.of("ACCOUNT","LOAN","TRANSACTION"),Set.copyOf((List<?>)doc(c,"BANK").get("scopes")));
        for(String id:List.of("SERVICE_TERMS","BANK","CARD","SECURITIES")) {
            var d=doc(c,id);
            assertEquals(true,d.get("required"));
            assertEquals("demo-v2",d.get("version"));
            assertTrue(d.get("documentHash").toString().matches("[0-9a-f]{64}"));
            assertEquals(d,doc(c,id));
            assertEquals("NOT_ACCEPTED",current(c,id).get("state"));
        }
        // 구 v1 요청 지문은 null 해시가 추가되더라도 기존 바이트 규칙과 같다.
        var scopes=List.of("ACCOUNT","LOAN","TRANSACTION");
        var old=new LegacyGrant(Institution.BANK,scopes,true,"demo-v1");
        var legacy=new Grant(Institution.BANK,scopes,true,"demo-v1");
        assertEquals(JSON.writeValueAsString(old),JSON.writeValueAsString(legacy));
        assertEquals(MockSourceReplay.sha256(JSON.writeValueAsString(old)),SetupReceipts.hash(legacy));
    }

    @Test @DisplayName("서비스 약관 누락·위조 원문·구버전·누락 해시 및 알 수 없는 필드를 거절한다")
    void rejectMissingAndForgedDocuments() throws Exception {
        Customer c=customer("P01");
        assertEquals("CONSENT_REQUIRED",error(send(c,"/consents","bank",grant(c,"BANK",true),409)));
        assertEquals("CONNECT",data(read(c,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(send(c,"/onboarding/complete","early",Map.of(),409)));
        Map<String,Object> invalid=new HashMap<>(service(c,true));
        invalid.put("documentHash","0".repeat(64));
        assertEquals("TERMS_DOCUMENT_CHANGED",error(send(c,"/consents/service-terms","forged",invalid,409)));
        invalid=new HashMap<>(service(c,true)); invalid.put("termsVersion","demo-v1");
        assertEquals("TERMS_DOCUMENT_CHANGED",error(send(c,"/consents/service-terms","old-terms",invalid,409)));
        invalid=new HashMap<>(service(c,true)); invalid.remove("documentHash");
        assertEquals("COMMON_400",error(send(c,"/consents/service-terms","missing-terms-hash",invalid,400)));
        invalid=new HashMap<>(service(c,true)); invalid.put("documentHash","not-a-hash");
        assertEquals("COMMON_400",error(send(c,"/consents/service-terms","bad-terms-hash",invalid,400)));
        invalid=new HashMap<>(service(c,true)); invalid.put("userId",c.id());
        assertEquals("COMMON_400",error(send(c,"/consents/service-terms","forged",invalid,400)));
        data(send(c,"/consents/service-terms","terms",service(c,true),201));
        invalid=new HashMap<>(grant(c,"BANK",true)); invalid.remove("documentHash");
        assertEquals("COMMON_400",error(send(c,"/consents","missing-hash",invalid,400)));
        invalid=new HashMap<>(grant(c,"BANK",true)); invalid.put("termsVersion","demo-v1");
        assertEquals("TERMS_DOCUMENT_CHANGED",error(send(c,"/consents","old-version",invalid,409)));
        invalid=new HashMap<>(grant(c,"BANK",true)); invalid.put("documentHash","0".repeat(64));
        assertEquals("TERMS_DOCUMENT_CHANGED",error(send(c,"/consents","wrong-hash",invalid,409)));
        invalid.put("documentHash","not-a-hash");
        assertEquals("COMMON_400",error(send(c,"/consents","bad-hash",invalid,400)));
        invalid=new HashMap<>(grant(c,"BANK",true)); invalid.put("scopes",List.of("HOLDING"));
        assertEquals("INVALID_SCOPE",error(send(c,"/consents","wrong-scope",invalid,422)));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request WHERE user_id=?",Long.class,c.id()));
    }

    @Test @DisplayName("네 가지 접수·원문 스냅샷·멱등 증빙과 정상 조회·설정 완료")
    void grantsAndOnboarding() throws Exception {
        Customer c=customer("P01");
        var terms=service(c,true);
        var receipt=data(send(c,"/consents/service-terms","first-terms",terms,201));
        assertEquals(receipt,data(send(c,"/consents/service-terms","first-terms",terms,201)));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(c,"/consents/service-terms","first-terms",service(c,false),409)));
        var ids=institutions(c,"first");
        assertEquals(true,data(read(c,"/consents/status",200)).get("ready"));
        assertEquals(4L,jdbc.queryForObject("""
                SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='CONSENT'
                AND payload_json->'document'->>'version'='demo-v2'
                AND payload_json->'document'->>'body' IS NOT NULL
                AND payload_json->'document'->>'documentHash'=payload_json->'receipt'->>'documentHash'
                """,Long.class,c.id()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_connection WHERE institution_code='SERVICE_TERMS'",Long.class));
        sync(c,ids,"first-sync"); read(c,"/assets",200); payroll(c);
        assertEquals(Map.of("next","DASHBOARD","completed",true),data(send(c,"/onboarding/complete","first-complete",Map.of(),200)));
    }

    @Test @DisplayName("서비스 철회 이후 과거 키·기관 ID·완료 증빙 재사용 금지 및 새 동의·조회로 복귀")
    void revokeAndReaccept() throws Exception {
        Customer c=customer("P01");
        var ids=connect(c,"first");
        String oldSync=sync(c,ids,"first-sync"); payroll(c);
        data(send(c,"/onboarding/complete","first-complete",Map.of(),200));
        OffsetDateTime first=receipts.firstCompletedAt(c.id());
        data(send(c,"/consents/service-terms","revoke",service(c,false),201));
        // 과거 접수 영수증을 다시 읽더라도 현재 효력은 부활하지 않는다.
        assertEquals(true,data(send(c,"/consents/service-terms","first-terms",service(c,true),201)).get("accepted"));
        assertEquals("REVOKED",current(c,"SERVICE_TERMS").get("state"));
        assertEquals("RECONSENT_REQUIRED",current(c,"BANK").get("state"));
        assertEquals("CONNECT",data(read(c,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(read(c,"/assets",409)));
        assertEquals("CONSENT_REQUIRED",error(read(c,"/syncs/"+oldSync,409)));
        data(send(c,"/consents/service-terms","second-terms",service(c,true),201));
        assertEquals("CONSENT_REQUIRED",error(send(c,"/syncs","old-ids",Map.of("consentIds",ids),409)));
        // 이전 기관 접수의 동일 키 재전송은 과거 영수증만 반환한다.
        assertEquals(ids.getFirst(),data(send(c,"/consents","first-BANK",grant(c,"BANK",true),201)).get("consentId"));
        assertEquals("RECONSENT_REQUIRED",current(c,"BANK").get("state"));
        var fresh=institutions(c,"second");
        assertFalse(fresh.equals(ids)); sync(c,fresh,"second-sync");
        assertEquals("SETTINGS",data(read(c,"/entry",200)).get("next"));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(c,"/onboarding/complete","first-complete",Map.of(),409)));
        assertEquals("DASHBOARD",data(send(c,"/onboarding/complete","second-complete",Map.of(),200)).get("next"));
        assertEquals(first,receipts.firstCompletedAt(c.id()));
    }

    @Test @DisplayName("원천 장애 중에도 기관 철회 접수와 현재 동의 상태 조회 가능")
    void revokeDuringSourceFailure() throws Exception {
        Customer c=customer("P01");
        var ids=connect(c,"first"); sync(c,ids,"first-sync");
        assertTrue(jdbc.update("""
                UPDATE finance_sync SET requested_at=requested_at+interval '1 day'
                WHERE user_id=? AND scope_key LIKE 'P01:MOCK_%'
                """,c.id())>0);
        em.clear();
        assertEquals("PAYDAY_TEMPORARILY_UNAVAILABLE",error(read(c,"/assets",503)));
        var result=data(send(c,"/consents","revoke-bank",grant(c,"BANK",false),201));
        assertEquals(false,result.get("active"));
        assertEquals("REVOKED",current(c,"BANK").get("state"));
        assertEquals(false,data(read(c,"/consents/status",200)).get("ready"));
    }

    @Test @DisplayName("만료된 기관 동의는 상태·진입·이전 조회에서 권한으로 사용되지 않는다")
    void expiration() throws Exception {
        Customer c=customer("P01");
        var ids=connect(c,"first"); String ref=sync(c,ids,"first-sync");
        OffsetDateTime now=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        OffsetDateTime accepted=now.minusDays(2), expires=now.minusDays(1);
        jdbc.update("UPDATE finance_connection SET consented_at=?,consent_expires_at=? WHERE user_id=? AND institution_code='0010001'",
                accepted,expires,c.id());
        jdbc.update("""
                UPDATE finance_access_request SET created_at=?,payload_json=jsonb_set(payload_json,'{receipt,expiresAt}',to_jsonb(CAST(? AS text)))
                WHERE user_id=? AND operation='CONSENT' AND institution_code='0010001'
                """,accepted,expires.toString(),c.id());
        em.clear();
        assertEquals("EXPIRED",current(c,"BANK").get("state"));
        assertEquals("CONNECT",data(read(c,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(read(c,"/syncs/"+ref,409)));
    }

    @Test @DisplayName("다른 고객의 동의 참조·상태·공유 키로 권한을 얻을 수 없다")
    void ownerIsolation() throws Exception {
        Customer a=customer("P01"), b=customer("P02");
        var ids=connect(a,"shared");
        assertEquals("NOT_ACCEPTED",current(b,"SERVICE_TERMS").get("state"));
        assertEquals("CONSENT_REQUIRED",error(send(b,"/syncs","foreign",Map.of("consentIds",ids),409)));
        var bIds=connect(b,"shared");
        assertFalse(bIds.equals(ids));
        assertEquals("CONSENT_REQUIRED",error(send(b,"/syncs","foreign-after-terms",Map.of("consentIds",ids),409)));
        data(send(b,"/consents/service-terms","b-revoke",service(b,false),201));
        assertEquals(true,data(read(a,"/consents/status",200)).get("ready"));
        assertEquals(false,data(read(b,"/consents/status",200)).get("ready"));
    }
}
