package com.won.payday.mydata;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.won.payday.global.security.JwtTokenService;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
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

/** 승인 대상 정책의 예시값으로 격리 합성 DB에서만 실행하며 모든 변경을 롤백한다. */
@SpringBootTest(properties={
    "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
    "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400",
    "app.mydata.mock.source-as-of=2026-11-25T12:00:00+09:00"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_MYDATA_INTEGRATION_TEST",matches="true")
@Transactional
class MockMydataPostgresIntegrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String SENTINEL="!MOCK_FIXTURE_LOGIN_DISABLED!";
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired JwtTokenService jwt;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url=System.getenv("PAYDAY_JPA_TEST_DB_URL");
        if(!"jdbc:postgresql://localhost:5432/payday_seed_review".equals(url)
                && !"jdbc:postgresql://127.0.0.1:5432/payday_seed_review".equals(url))
            throw new IllegalStateException("격리 검증 DB만 허용");
        String user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key=new byte[32];
        new SecureRandom().nextBytes(key);
        String secret=Base64.getEncoder().encodeToString(key);
        registry.add("spring.datasource.url",()->url);
        registry.add("spring.datasource.username",()->user);
        registry.add("spring.datasource.password",()->password);
        registry.add("app.jwt.secret",()->secret);
    }

    @BeforeEach
    void setup() {
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
        assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash=?",Long.class,SENTINEL));
    }

    record Customer(long id,String token) {}
    Customer customer(String login) {
        long id=jdbc.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,login);
        String hash=new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        assertEquals(1,jdbc.update("UPDATE users SET password_hash=? WHERE id=? AND password_hash=?",hash,id,SENTINEL));
        em.clear();
        return new Customer(id,"Bearer "+jwt.issue(id,hash));
    }
    Map<?,?> send(Customer c,String path,String key,Map<String,?> body,int expected) throws Exception {
        var request=post("/api/v1"+path).header("Authorization",c.token())
                .header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body));
        String response=mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response,Map.class);
    }
    Map<?,?> data(Map<?,?> response) { assertEquals(true,response.get("success")); return (Map<?,?>)response.get("data"); }
    Map<?,?> read(Customer c,String path,int expected) throws Exception {
        String response=mvc.perform(get("/api/v1"+path).header("Authorization",c.token()))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response,Map.class);
    }
    Map<String,?> consent(String institution,List<String> scopes,boolean accepted) {
        return Map.of("institution",institution,"scopes",scopes,"accepted",accepted,"termsVersion","demo-v1");
    }
    List<String> bank() { return List.of("ACCOUNT","TRANSACTION","LOAN"); }
    List<String> all(Customer c) throws Exception {
        List<String> ids=new ArrayList<>();
        ids.add((String)data(send(c,"/consents","bank",consent("BANK",bank(),true),201)).get("consentId"));
        ids.add((String)data(send(c,"/consents","card",consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION"),true),201)).get("consentId"));
        ids.add((String)data(send(c,"/consents","sec",consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING"),true),201)).get("consentId"));
        return ids;
    }
    String start(Customer c,List<String> ids,String key) throws Exception {
        var result=data(send(c,"/syncs",key,Map.of("consentIds",ids),202));
        assertEquals("QUEUED",result.get("state"));
        return (String)result.get("syncId");
    }
    Map<?,?> scope(Map<?,?> sync,String key) {
        return ((List<?>)sync.get("scopes")).stream().map(x->(Map<?,?>)x)
                .filter(x->key.equals(x.get("scope"))).findFirst().orElseThrow();
    }
    String error(Map<?,?> response) { return (String)((Map<?,?>)response.get("error")).get("code"); }

    @Test
    void consentReplayAndOwnedCompleteSnapshot() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        mvc.perform(get("/api/v1/assets")).andExpect(status().isUnauthorized());
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/assets",409)));
        List<String> ids=all(p01);
        assertEquals(ids.getFirst(),data(send(p01,"/consents","bank",
                consent("BANK",List.of("LOAN","ACCOUNT","TRANSACTION"),true),201)).get("consentId"));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/consents","bank",consent("BANK",bank(),false),409)));
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
        String id=start(p01,ids,"initial");
        var sync=data(read(p01,"/syncs/"+id,200));
        assertEquals("COMPLETED",sync.get("state"));
        assertEquals(15,((List<?>)sync.get("scopes")).size());
        assertEquals(id,data(send(p01,"/syncs","initial",Map.of("consentIds",ids.reversed()),200)).get("syncId"));
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        var assets=data(read(p01,"/assets",200));
        assertNotNull(assets.get("financialAssetsKrw"));
        assertNotNull(assets.get("debtKrw"));
        assertNull(assets.get("currentScore"));
        assertFalse(JSON.writeValueAsString(assets).contains("P02-"));
        read(p02,"/syncs/"+id,404);
        assertEquals("CONSENT_REQUIRED",error(send(p02,"/syncs","foreign",Map.of("consentIds",ids),409)));
        String p02Id=start(p02,all(p02),"initial");
        var p02Sync=data(read(p02,"/syncs/"+p02Id,200));
        assertEquals("EMPTY",scope(p02Sync,"BANK:LOAN").get("status"));
        assertEquals("EMPTY",scope(p02Sync,"SECURITIES:ACCOUNT").get("status"));
        assertEquals(0,scope(p02Sync,"BANK:LOAN").get("itemCount"));
        assertEquals("SETUP_INCOMPLETE",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    void partialRetryAndRevocation() throws Exception {
        Customer p04=customer("P04"),p05=customer("P05");
        String p04Id=start(p04,all(p04),"initial");
        var s04=data(read(p04,"/syncs/"+p04Id,200));
        assertEquals("NOT_CONNECTED",scope(s04,"SECURITIES:ACCOUNT").get("status"));
        List<String> ids=all(p05);
        String parent=start(p05,ids,"initial");
        var s05=data(read(p05,"/syncs/"+parent,200));
        assertEquals("PARTIAL",s05.get("state"));
        assertEquals("FAILED",scope(s05,"BANK:LOAN").get("status"));
        assertNull(scope(s05,"BANK:LOAN").get("itemCount"));
        assertEquals("PARTIAL",scope(s05,"CARD:TRANSACTION").get("status"));
        assertNull(data(read(p05,"/assets",200)).get("debtKrw"));
        assertEquals("INVALID_SCOPE",error(send(p05,"/syncs","bad-retry",
                Map.of("consentIds",ids,"retryOfSyncId",parent,"retryScopes",List.of("BANK:ACCOUNT")),422)));
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='SUCCESS',data_as_of=requested_at,result_count=0,all_pages_fetched=true,response_code='MOCK_SUCCESS',error_code=NULL WHERE user_id=? AND endpoint_code='BANK-008'",p05.id()));
        em.clear();
        var retry=Map.of("consentIds",ids,"retryOfSyncId",parent,"retryScopes",List.of("BANK:LOAN"));
        String child=(String)data(send(p05,"/syncs","retry",retry,202)).get("syncId");
        var result=data(read(p05,"/syncs/"+child,200));
        assertEquals("EMPTY",scope(result,"BANK:LOAN").get("status"));
        assertEquals(scope(s05,"BANK:ACCOUNT"),scope(result,"BANK:ACCOUNT"));
        assertEquals(child,data(send(p05,"/syncs","retry",retry,200)).get("syncId"));
        assertEquals("SYNC_CONFLICT",error(send(p05,"/syncs","fork",retry,409)));
        send(p05,"/consents","revoke",consent("BANK",bank(),false),201);
        assertEquals("CONSENT_REQUIRED",error(read(p05,"/syncs/"+child,409)));
        send(p05,"/consents","bank",consent("BANK",bank(),true),201);
        assertEquals("CONSENT_REQUIRED",error(read(p05,"/assets",409)));
    }

    @Test
    void invalidScopeAndStaleSourceNeverComplete() throws Exception {
        Customer p03=customer("P03");
        mvc.perform(post("/api/v1/consents").header("Authorization",p03.token())
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(consent("BANK",bank(),true))))
                .andExpect(status().isBadRequest());
        assertEquals("INVALID_SCOPE",error(send(p03,"/consents","invalid",consent("BANK",List.of("HOLDING"),true),422)));
        String id=start(p03,all(p03),"initial");
        assertEquals("COMPLETED",data(read(p03,"/syncs/"+id,200)).get("state"));
        assertTrue(jdbc.update("UPDATE bank_account SET balance=balance+1 WHERE user_id=?",p03.id())>0);
        em.clear();
        var invalidated=data(read(p03,"/syncs/"+id,200));
        assertEquals("UNKNOWN",scope(invalidated,"BANK:ACCOUNT").get("status"));
        assertEquals("CONNECT",data(read(p03,"/entry",200)).get("next"));
        assertEquals("SETUP_INCOMPLETE",error(send(p03,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    void expiredConsentAndForeignRetryCannotReuseEvidence() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        List<String> ids=all(p01);
        String id=start(p01,ids,"initial");
        List<String> otherIds=all(p02);
        assertEquals("NOT_FOUND",error(send(p02,"/syncs","foreign-parent",
                Map.of("consentIds",otherIds,"retryOfSyncId",id,"retryScopes",List.of("BANK:LOAN")),404)));
        // 만료 조건을 실제 DB 시각 기준으로 재현한다. 금융 원천은 수정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_connection SET consented_at=clock_timestamp()-interval '2 days', consent_expires_at=clock_timestamp()-interval '1 day' WHERE user_id=? AND institution_code='0010001'",p01.id()));
        em.clear();
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/syncs/"+id,409)));
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/assets",409)));
        assertEquals("CONSENT_REQUIRED",error(send(p01,"/syncs","initial",Map.of("consentIds",ids),409)));
        assertEquals("CONSENT_REQUIRED",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    void invalidatedListProofDoesNotConfirmAssetOrDebtTotals() throws Exception {
        Customer p01=customer("P01");
        String id=start(p01,all(p01),"initial");
        var original=data(read(p01,"/assets",200));
        assertNotNull(original.get("financialAssetsKrw"));
        assertNotNull(original.get("debtKrw"));
        // 대출 목록만 무효화한다. 상세 근거가 그대로 있어도 부채를 확정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='FAILED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code='MOCK_FAILED',error_code='MOCK_FAILED' WHERE user_id=? AND endpoint_code='BANK-008'",p01.id()));
        em.clear();
        var sync=data(read(p01,"/syncs/"+id,200));
        assertEquals("UNKNOWN",scope(sync,"BANK:LOAN").get("status"));
        assertTrue(Set.of("SUCCESS","EMPTY").contains(scope(sync,"BANK:LOAN_DETAIL").get("status")));
        var afterDebt=data(read(p01,"/assets",200));
        assertNull(afterDebt.get("debtKrw"));
        assertNull(afterDebt.get("netAssetsKrw"));
        assertEquals(original.get("financialAssetsKrw"),afterDebt.get("financialAssetsKrw"));
        // 은행 계좌 목록만 무효화할 경우에도 상세 조회만으로 은행 자산을 확정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='FAILED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code='MOCK_FAILED',error_code='MOCK_FAILED' WHERE user_id=? AND endpoint_code='BANK-001'",p01.id()));
        em.clear();
        var afterAccount=data(read(p01,"/assets",200));
        assertNull(afterAccount.get("financialAssetsKrw"));
        assertNull(afterAccount.get("netAssetsKrw"));
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
    }
}
