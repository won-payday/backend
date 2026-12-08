package com.won.payday.ai.service;

import com.won.payday.ai.domain.AnalysisSession;
import com.won.payday.ai.repository.AnalysisSessionRepository;
import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalysisRunStoreRecoveryTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final OffsetDateTime NOW=OffsetDateTime.parse("2026-12-07T09:00:00+09:00");
    private static final OffsetDateTime SOURCE=NOW.minusMinutes(5);
    private final AnalysisSessionRepository sessions=mock(AnalysisSessionRepository.class);
    private final PaydayUserRepository users=mock(PaydayUserRepository.class);
    private final MockMydataService mydata=mock(MockMydataService.class);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AnalysisRunStore store=new AnalysisRunStore(sessions,users,null,null,null,jdbc,mydata,
            Duration.ofMinutes(30),Duration.ofHours(2),Duration.ofMinutes(3));

    private AnalysisSession session(int rejects, boolean liveWork) {
        var entity=AnalysisSession.create(1,1,200_000,SOURCE,NOW.plusMinutes(20),NOW.plusHours(1));
        entity.setWorkToken(UUID.randomUUID());
        entity.setWorkExpiresAt(liveWork?NOW.plusMinutes(1):NOW);
        var draft=new AnalysisWorkflow.Draft("sync",1,SOURCE,List.of(Map.of("candidate",Map.of("agent_type","pudding","plan_id","saved"))),
                List.of(),List.of(),Map.of(),true,Map.of("dooji.prepare",rejects,"wibee.prepare",1));
        var state=AnalysisRunState.draft(new AnalysisRunState.Input("salary",0),null).withMeeting(null,draft);
        state.startReceipts().put(SetupReceipts.keyHash("original"),new AnalysisRunState.Receipt(
                SetupReceipts.hash(List.of(entity.getId(),0)),1));
        entity.setSessionData(JSON.writeValueAsString(state));
        when(sessions.lockOwnedById(entity.getId(),1L)).thenReturn(Optional.of(entity));
        when(users.lockAuthenticatedCustomer(1L)).thenReturn(Optional.of(mock(PaydayUser.class)));
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any())).thenReturn(NOW);
        when(mydata.findVerifiedSync(1L)).thenReturn(Optional.of(new MockMydataService.VerifiedSync(1L,"sync",SOURCE,Map.of())));
        return entity;
    }

    @Test
    @DisplayName("만료된 소진 작업의 동일 접수 키는 모델 인계 없이 FAILED를 복구하고 정상 후보·한도를 유지")
    void sameKeyRepairsFailureWithoutNewLease() {
        var entity=session(3,false);
        var expires=entity.getExpiresAt();
        var before=JSON.readValue(entity.getSessionData(),AnalysisRunState.class);
        var recovered=store.start(1,entity.getId(),"original",new RunInput(0,1L));
        assertNull(recovered.lease());
        assertEquals("FAILED",recovered.response().state());
        assertEquals(ErrorCode.AI_CALL_FAILED.getCode(),recovered.response().issues().getFirst().code());
        assertTrue(recovered.response().issues().getFirst().retryable());
        assertNull(entity.getWorkToken());
        assertNull(entity.getWorkExpiresAt());
        assertEquals(expires,entity.getExpiresAt());
        var after=JSON.readValue(entity.getSessionData(),AnalysisRunState.class);
        assertEquals(before.meeting().validated(),after.meeting().validated());
        assertEquals(before.meeting().planRejections(),after.meeting().planRejections());
        assertEquals(before.startReceipts(),after.startReceipts());
        assertEquals("FAILED",store.get(1,entity.getId()).state());
        verify(sessions,times(1)).flush();
    }

    @Test
    @DisplayName("구 원금 정책 세션은 동일 금액이라도 조회·재개·늦은 작업 저장을 차단한다")
    void legacyPrincipalPolicyFencesSessionAndWorker() {
        var entity = session(2,true);
        var json = JSON.readValue(entity.getSessionData(),Map.class);
        ((Map<?,?>)json.get("input")).remove("principalPolicy");
        entity.setSessionData(JSON.writeValueAsString(json));
        String before = entity.getSessionData();
        org.springframework.test.util.ReflectionTestUtils.setField(entity,"lockVersion",0L);
        var lease = new AnalysisRunStore.Lease(1,entity.getId(),1,0,entity.getWorkToken());
        when(sessions.findOwnedById(entity.getId(),1L)).thenReturn(Optional.of(entity));
        assertEquals("NEEDS_REANALYSIS",store.get(1,entity.getId()).state());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                () -> store.start(1,entity.getId(),"original",new RunInput(0,1L))).getErrorCode());
        assertNull(store.work(lease));
        assertNull(store.checkpoint(lease,null,null));
        assertFalse(store.stop(lease,new com.won.payday.ai.dto.AnalysisRunDtos.Issue("LATE","late",false),
                AnalysisSessionStatus.BLOCKED));
        assertEquals(before,entity.getSessionData());
    }

    @Test
    @DisplayName("이전 공개 표현 정책의 임시 세션은 기존 서버 발언과 작업권을 재사용하지 않는다")
    void legacyPresentationPolicyFencesSessionAndWorker() {
        var entity = session(2,true);
        var json = JSON.readValue(entity.getSessionData(),Map.class);
        ((Map<?,?>)json.get("input")).remove("presentationPolicy");
        entity.setSessionData(JSON.writeValueAsString(json));
        String before = entity.getSessionData();
        org.springframework.test.util.ReflectionTestUtils.setField(entity,"lockVersion",0L);
        var lease = new AnalysisRunStore.Lease(1,entity.getId(),1,0,entity.getWorkToken());
        when(sessions.findOwnedById(entity.getId(),1L)).thenReturn(Optional.of(entity));
        var response=store.get(1,entity.getId());
        assertEquals("NEEDS_REANALYSIS",response.state());
        assertTrue(response.speeches().isEmpty());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                () -> store.start(1,entity.getId(),"original",new RunInput(0,1L))).getErrorCode());
        assertNull(store.work(lease));
        assertNull(store.checkpoint(lease,null,null));
        assertFalse(store.stop(lease,new com.won.payday.ai.dto.AnalysisRunDtos.Issue("LATE","late",false),
                AnalysisSessionStatus.BLOCKED));
        assertEquals(before,entity.getSessionData());
        verify(sessions,never()).flush();
    }

    @Test
    @DisplayName("하한 미달 구 세션은 기존 접수 키와 작업권으로 재개하거나 저장할 수 없다")
    void belowMinimumSessionFencesRetryAndWorker() {
        var entity = session(2,true);
        entity.setPrincipalAmount(199_999L);
        org.springframework.test.util.ReflectionTestUtils.setField(entity,"lockVersion",0L);
        var lease = new AnalysisRunStore.Lease(1,entity.getId(),1,0,entity.getWorkToken());
        String before = entity.getSessionData();
        var response = store.get(1,entity.getId());
        assertEquals("NEEDS_REANALYSIS",response.state());
        assertEquals(ErrorCode.BELOW_MIN_PRINCIPAL.getCode(),response.issues().getFirst().code());
        assertFalse(response.issues().getFirst().retryable());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                () -> store.start(1,entity.getId(),"original",new RunInput(0,1L))).getErrorCode());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                () -> store.start(1,entity.getId(),"new-retry",new RunInput(0,1L))).getErrorCode());
        assertNull(store.work(lease));
        assertNull(store.checkpoint(lease,null,null));
        assertFalse(store.stop(lease,new com.won.payday.ai.dto.AnalysisRunDtos.Issue("LATE","late",false),
                AnalysisSessionStatus.BLOCKED));
        assertEquals(before,entity.getSessionData());
        verify(sessions,never()).flush();
    }

    @Test
    @DisplayName("소진되지 않은 인계·활성 작업·변경된 원천·만료 세션은 실패 복구로 변경하지 않는다")
    void doesNotRecoverOtherStates() {
        var active=session(3,true);
        assertEquals("RUNNING",store.get(1,active.getId()).state());
        assertNotNull(active.getWorkToken());
        var unfinished=session(2,false);
        assertEquals("RUNNING",store.get(1,unfinished.getId()).state());
        assertNotNull(unfinished.getWorkToken());
        var invalid=session(3,false);
        when(mydata.findVerifiedSync(1L)).thenReturn(Optional.empty());
        assertEquals("NEEDS_REANALYSIS",store.get(1,invalid.getId()).state());
        assertEquals(AnalysisSessionStatus.RUNNING,invalid.getStatus());
        var expired=session(3,false);
        expired.setExpiresAt(NOW);
        assertEquals(ErrorCode.RUN_NOT_AVAILABLE,assertThrows(BusinessException.class,()->store.get(1,expired.getId())).getErrorCode());
        verify(sessions,never()).flush();
    }

    @Test
    @DisplayName("분석·수정 공급자 호출은 만료 전 작업권을 갱신하되 절대 기한과 이전 토큰을 보호한다")
    void providerLeaseRenewalCoversFourCallsAndFencesExpiredWork() {
        for(boolean revision:List.of(false,true)) {
            var entity=session(2,true);
            org.springframework.test.util.ReflectionTestUtils.setField(entity,"lockVersion",0L);
            if(revision) {
                var state=JSON.readValue(entity.getSessionData(),AnalysisRunState.class);
                var edit=new com.won.payday.ai.dto.AnalysisRunDtos.EditInput(0,1,1,List.of(
                        new com.won.payday.ai.dto.AnalysisRunDtos.EditLine("line",100L,null)));
                var selected=state.selection().select(1,UUID.randomUUID()).accept(2,edit,"key","hash");
                entity.setSessionData(JSON.writeValueAsString(state.withSelection(selected,null)));
            }
            var lease=new AnalysisRunStore.Lease(1L,entity.getId(),1L,0L,entity.getWorkToken());
            var absolute=NOW.plusSeconds(240);
            entity.setExpiresAt(absolute);
            entity.setAbsoluteExpiresAt(absolute);
            for(int seconds:List.of(0,50,100,150)) {
                var time=NOW.plusSeconds(seconds);
                when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any()))
                        .thenReturn(time);
                assertNotNull(store.renewProviderWork(lease,revision));
                var expected=time.plusMinutes(3).isBefore(absolute)?time.plusMinutes(3):absolute;
                assertEquals(expected,entity.getWorkExpiresAt());
                assertEquals(absolute,entity.getExpiresAt());
            }
            var old=new AnalysisRunStore.Lease(1L,entity.getId(),1L,0L,UUID.randomUUID());
            assertNull(store.renewProviderWork(old,revision));
            when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any()))
                    .thenReturn(absolute);
            assertNull(store.renewProviderWork(lease,revision));
            assertEquals(absolute,entity.getWorkExpiresAt());
        }
    }

    @Test
    @DisplayName("견적 만료 정각부터 동일 원천·활성 작업도 재분석이 필요하고 재개·저장을 차단한다")
    void quoteExpiryFencesSameSnapshotAndActiveLease() {
        var entity=session(2,true);
        var state=JSON.readValue(entity.getSessionData(),AnalysisRunState.class);
        var refs=new V5References(1L,entity.getId(),1L,SOURCE);
        String quote=refs.register("quote",42L);
        var deadline=NOW.plusSeconds(10);
        refs.liveQuote(quote,deadline);
        var saved=refs.save();
        entity.setSessionData(JSON.writeValueAsString(state.withMeeting(saved,state.meeting())));
        when(sessions.findOwnedById(entity.getId(),1L)).thenReturn(Optional.of(entity));
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"),eq(Boolean.class),eq(1L),eq(42L),
                argThat((OffsetDateTime t)->t!=null && SOURCE.isEqual(t)),
                argThat((OffsetDateTime t)->t!=null && deadline.isEqual(t)),any(OffsetDateTime.class))).thenReturn(true);
        assertTrue(store.freshQuotes(entity,saved,deadline.minusNanos(1000)));
        assertFalse(store.freshQuotes(entity,saved,deadline));
        assertFalse(store.freshQuotes(entity,saved,deadline.plusNanos(1000)));
        var legacy=new V5References.Saved(1L,entity.getId(),1L,SOURCE,saved.aliases());
        assertFalse(store.freshQuotes(entity,legacy,NOW));
        assertTrue(store.freshQuotes(entity,new V5References(1L,entity.getId(),1L,SOURCE).save(),NOW));
        org.springframework.test.util.ReflectionTestUtils.setField(entity,"lockVersion",0L);
        var lease=new AnalysisRunStore.Lease(1L,entity.getId(),1L,0L,entity.getWorkToken());
        assertEquals("RUNNING",store.get(1L,entity.getId()).state());
        assertNotNull(store.work(lease));
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"),eq(Boolean.class),eq(1L),eq(42L),
                argThat((OffsetDateTime t)->t!=null && SOURCE.isEqual(t)),
                argThat((OffsetDateTime t)->t!=null && deadline.isEqual(t)),any(OffsetDateTime.class))).thenReturn(false);
        assertFalse(store.freshQuotes(entity,saved,NOW));
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"),eq(Boolean.class),eq(1L),eq(42L),
                argThat((OffsetDateTime t)->t!=null && SOURCE.isEqual(t)),
                argThat((OffsetDateTime t)->t!=null && deadline.isEqual(t)),any(OffsetDateTime.class))).thenReturn(true);
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any()))
                .thenReturn(deadline);
        var expires=entity.getExpiresAt();
        assertEquals("NEEDS_REANALYSIS",store.get(1L,entity.getId()).state());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                ()->store.start(1L,entity.getId(),"original",new RunInput(0,1L))).getErrorCode());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,()->store.work(lease)).getErrorCode());
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,
                ()->store.checkpoint(lease,saved,state.meeting())).getErrorCode());
        assertEquals(ErrorCode.RUN_NOT_READY,assertThrows(BusinessException.class,
                ()->store.candidates(1L,entity.getId())).getErrorCode());
        assertEquals(expires,entity.getExpiresAt());
        verify(sessions,never()).flush();
    }
}
