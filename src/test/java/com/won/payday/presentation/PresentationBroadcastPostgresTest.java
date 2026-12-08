package com.won.payday.presentation;

import com.won.payday.admin.service.AdminAccess;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.presentation.dto.PresentationDtos.*;
import com.won.payday.presentation.service.PresentationAccess;
import com.won.payday.presentation.service.PresentationBroadcastService;
import com.won.payday.support.ReviewDatabase;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 격리 PG17, 두 서비스 인스턴스와 동일 DB. 외부 금융/AI/푸시 호출 없음. */
@SpringBootTest(properties={"spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never",
        "spring.ai.model.chat=none","app.signup.enabled=false","app.push.enabled=false","app.push.in-app-enabled=false"})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_PRESENTATION_POSTGRES_TEST",matches="true")
class PresentationBroadcastPostgresTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String TOKEN=key(),SIGN=key(),JWT=key(),ORIGIN="https://demo.example.invalid";
    private static final UUID EVENT=UUID.randomUUID();
    private static final long BASE=Instant.now().getEpochSecond();
    private static final String START=Instant.ofEpochSecond(BASE-60).toString(),END=Instant.ofEpochSecond(BASE+1200).toString();
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired AdminAccess admin;
    @Autowired PresentationBroadcastService one;
    @Autowired WebApplicationContext context;

    private static String key(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",ReviewDatabase::url);
        r.add("spring.datasource.username",()->System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        r.add("spring.datasource.password",()->System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        r.add("app.jwt.secret",()->JWT);r.add("app.admin.enabled",()->true);r.add("app.admin.access-controls-approved",()->true);
        r.add("app.admin.token",()->TOKEN);r.add("app.admin.ticket-key",()->SIGN);r.add("app.admin.origin",()->ORIGIN);
        r.add("app.admin.starts-at",()->START);r.add("app.admin.ends-at",()->END);r.add("app.admin.targets",()->"");
        r.add("app.presentation.enabled",()->true);r.add("app.presentation.access-controls-approved",()->true);
        r.add("app.presentation.event-id",EVENT::toString);
    }
    private long count(String table){return jdbc.queryForObject("SELECT count(*) FROM public."+table,Long.class);}
    private Map<String,Long> financeCounts(){
        var counts=new LinkedHashMap<String,Long>();
        for(String t:List.of("users","bank_account","bank_transaction","finance_sync","allocation_plan","analysis_session","payday_notification","push_device","push_client","push_delivery"))
            counts.put(t,count(t));
        return counts;
    }
    private Command command(Kind kind,Long when){
        return new Command(UUID.randomUUID(),kind,kind==Kind.ANNOUNCEMENT?"발표 안내":null,
                kind==Kind.ANNOUNCEMENT?"잠시 후 체험을 시작합니다.":null,when,kind==Kind.ANNOUNCEMENT?30:null);
    }
    private Heartbeat beat(UUID d,Ack... acks){return new Heartbeat(d,EVENT,List.of(acks));}
    private MockHttpServletRequestBuilder guest(String body){
        return post("/api/v1/presentation/heartbeat").secure(true).header("X-Payday-Guest","1")
                .header("Origin",ORIGIN).header("Sec-Fetch-Site","same-origin")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }
    private MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder req){
        return req.secure(true).header("X-Payday-Admin","1").header("Origin",ORIGIN)
                .header("Sec-Fetch-Site","same-origin").header("Authorization","Bearer "+TOKEN);
    }
    private EventStatus statusOf(AdminView view,int id){return view.events().stream().filter(e->e.id()==id).findFirst().orElseThrow();}
    @Test void hundredGuestsSharedStateSchedulingAcknowledgementResetExpiryAndSecurity()throws Exception{
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(17L,jdbc.queryForObject("SELECT current_setting('server_version_num')::int / 10000",Long.class));
        assertEquals(0,count("presentation_state"));
        var before=financeCounts();
        var time=new AtomicLong(BASE+2);
        doAnswer(inv->OffsetDateTime.ofInstant(Instant.ofEpochSecond(time.get()),ZoneOffset.UTC))
                .when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
        // 두 인스턴스에 각각 독립된 접근 gate와 transaction template, 공유 DB.
        var otherAdmin=new AdminAccess(Clock.systemUTC(),true,true,TOKEN,SIGN,ORIGIN,START,END,"",JWT,"","","");
        var two=new PresentationBroadcastService(jdbc,manager,new PresentationAccess(otherAdmin,true,true,EVENT.toString()),otherAdmin);
        var devices=java.util.stream.IntStream.range(0,100).mapToObj(i->UUID.randomUUID()).toList();
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        try{
            String body=JSON.writeValueAsString(new Heartbeat(devices.getFirst(),null,List.of()));
            mvc.perform(guest(body).header("Authorization","Bearer "+TOKEN)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/presentation/heartbeat").secure(true).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
            mvc.perform(guest(body.replace("\"acks\":[]","\"acks\":[],\"userId\":1"))).andExpect(status().isBadRequest());
            mvc.perform(get("/api/v1/internal/admin/presentation").secure(true)).andExpect(status().isUnauthorized());
            mvc.perform(operator(get("/api/v1/internal/admin/presentation"))).andExpect(status().isOk());
            mvc.perform(guest(body)).andExpect(status().isOk());
            // 100 익명 기기, 20개씩 병행 요청(서버의 40/s 행사 예산 안에서 관측 시각을 진행).
            try(var executor=Executors.newFixedThreadPool(8)){
                for(int wave=0;wave<5;wave++){
                    time.incrementAndGet();
                    var calls=new ArrayList<Callable<GuestView>>();
                    for(int i=wave*20;i<(wave+1)*20;i++){
                        if(i==0)continue;
                        int index=i;calls.add(()->(index%2==0?one:two).heartbeat(beat(devices.get(index))));
                    }
                    for(var future:executor.invokeAll(calls,20,TimeUnit.SECONDS))
                        assertEquals(EVENT,future.get().eventId());
                }
            }
            assertEquals(100,two.status().onlineSessions());assertEquals(100,one.status().retainedSessions());
            var listed=one.status().students();
            assertEquals(100,listed.size());
            assertTrue(listed.stream().allMatch(StudentPresence::online));
            assertEquals(100,listed.stream().map(StudentPresence::studentId).distinct().count());
            assertTrue(listed.stream().allMatch(g->g.studentId().matches("[0-9a-f]{24}")));
            assertTrue(devices.stream().noneMatch(d0->listed.stream().anyMatch(g->g.studentId().equals(d0.toString()))));
            assertThrows(BusinessException.class,()->two.heartbeat(beat(devices.getLast())));
            var cmd=command(Kind.SALARY_START,null);
            var preview=one.preview(cmd);
            assertEquals(100,preview.onlineEstimate());
            var paid=two.confirm(preview.ticket());
            assertEquals(100,paid.event().targets());assertEquals("PUBLISHED",paid.event().state());
            assertEquals(paid.event().id(),one.confirm(preview.ticket()).event().id());
            var tampered=(preview.ticket().charAt(0)=='A'?"B":"A")+preview.ticket().substring(1);
            assertThrows(BusinessException.class,()->one.confirm(tampered));
            var conflicting=new Command(cmd.requestId(),Kind.RESET,null,null,null,null);
            assertEquals(ErrorCode.PRESENTATION_CONFLICT,assertThrows(BusinessException.class,()->one.preview(conflicting)).getErrorCode());

            time.addAndGet(3);
            UUID d=devices.getFirst(),other=devices.get(1),late=UUID.randomUUID();
            var guest=one.heartbeat(beat(d,new Ack(paid.event().id(),Outcome.APPLIED)));
            assertTrue(guest.acceptedAckIds().isEmpty(),"offered 이전 ACK 거절");
            assertEquals(paid.event().id(),guest.salarySignal().id());
            assertEquals(paid.event().id(),two.heartbeat(beat(late)).salarySignal().id());
            time.addAndGet(3);
            assertEquals(List.of(paid.event().id()),two.heartbeat(beat(d,new Ack(paid.event().id(),Outcome.DISPLAYED))).acceptedAckIds());
            assertEquals(List.of(paid.event().id()),one.heartbeat(beat(late,new Ack(paid.event().id(),Outcome.APPLIED))).acceptedAckIds());
            var salary=statusOf(two.status(),paid.event().id());
            assertEquals(1,salary.acknowledged());assertEquals(1,salary.displayed());assertEquals(1,salary.lateAcknowledged());
            assertEquals(99,salary.unconfirmed());

            long scheduled=time.get()+5;
            var notice=two.confirm(one.preview(command(Kind.ANNOUNCEMENT,scheduled)).ticket()).event();
            assertEquals("SCHEDULED",notice.state());
            assertTrue(one.heartbeat(beat(other)).announcements().isEmpty());
            time.set(scheduled);
            assertEquals(notice.id(),two.heartbeat(beat(other)).announcements().getFirst().id());
            time.addAndGet(3);
            two.heartbeat(beat(other,new Ack(notice.id(),Outcome.SUPPRESSED)));
            assertEquals(1,statusOf(one.status(),notice.id()).suppressed());

            var reset=one.confirm(two.preview(command(Kind.RESET,null)).ticket()).event();
            time.addAndGet(3);
            var current=two.heartbeat(beat(d));
            assertEquals(reset.id(),current.reset().id());assertNull(current.salarySignal());
            // Reset 이후 새 신호와 만료 공지는 재접속 시 현재 행사 상태만 반환.
            var next=one.confirm(two.preview(command(Kind.SALARY_START,null)).ticket()).event();
            time.set(scheduled+31);
            var resumed=two.heartbeat(beat(d,new Ack(reset.id(),Outcome.APPLIED)));
            assertEquals(reset.id(),resumed.reset().id());assertEquals(next.id(),resumed.salarySignal().id());
            assertTrue(resumed.announcements().isEmpty());
            assertEquals("EXPIRED",statusOf(one.status(),notice.id()).state());
            assertEquals(1,one.status().onlineSessions());
            String selected=one.status().students().stream().filter(StudentPresence::online).findFirst().orElseThrow().studentId();
            var chosen=new Command(UUID.randomUUID(),Kind.ANNOUNCEMENT,"개별 안내","선택 학생만",null,30,List.of(selected));
            var targeted=two.preview(chosen);
            assertEquals(1,targeted.onlineEstimate());
            var targetEvent=one.confirm(targeted.ticket()).event();
            assertEquals(1,targetEvent.targets());
            time.addAndGet(3);
            assertEquals(List.of(targetEvent.id()),two.heartbeat(beat(d)).announcements().stream().map(PublicEvent::id).toList());
            var unselected=one.heartbeat(beat(other,new Ack(targetEvent.id(),Outcome.DISPLAYED)));
            assertTrue(unselected.announcements().isEmpty());
            assertTrue(unselected.acceptedAckIds().isEmpty());
            var unknown=new Command(UUID.randomUUID(),Kind.ANNOUNCEMENT,"개별 안내","미등록",null,30,List.of("000000000000000000000000"));
            assertThrows(BusinessException.class,()->one.preview(unknown));
            assertEquals(before,financeCounts());

            // 잘못된 행사 설정의 인스턴스가 기존 행을 덮어쓰지 않는다.
            var wrong=new PresentationBroadcastService(jdbc,manager,new PresentationAccess(otherAdmin,true,true,UUID.randomUUID().toString()),otherAdmin);
            assertThrows(BusinessException.class,wrong::status);
            assertEquals(EVENT,two.status().eventId());
            assertEquals(1,count("presentation_state"));
            String persisted=jdbc.queryForObject("SELECT state_json::text FROM presentation_state WHERE id=1",String.class);
            assertTrue(devices.stream().noneMatch(id->persisted.contains(id.toString())));
            // 격리 전용 expiry: 전용 운영 행만 삭제, 고객 DB 및 다른 도메인 불변.
            jdbc.update("UPDATE presentation_state SET expires_at=clock_timestamp()-interval '1 second' WHERE id=1 AND event_id=?",EVENT);
            two.purgeExpired();assertEquals(0,count("presentation_state"));assertEquals(before,financeCounts());
        }finally{
            jdbc.update("DELETE FROM public.presentation_state WHERE id=1 AND event_id=?",EVENT);
        }
    }
}
