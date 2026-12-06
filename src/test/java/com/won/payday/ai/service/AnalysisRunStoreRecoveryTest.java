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
        var entity=AnalysisSession.create(1,1,1000,SOURCE,NOW.plusMinutes(20),NOW.plusHours(1));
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
}
