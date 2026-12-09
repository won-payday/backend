package com.won.payday.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AnalysisRunServiceTest {
    @Test
    @DisplayName("OFF 의견은 검산 서버 발언으로 저장하고 같은 접수는 다시 실행하지 않는다")
    void opinionReuseAndDisabled() {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var model = mock(V5ModelGateway.class);
        var workflow = mock(AnalysisWorkflow.class);
        var id = UUID.randomUUID();
        var input = new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput("candidate","WIBEE",1,1,0);
        var lease = new AnalysisRunStore.OpinionLease(1,id,1,UUID.randomUUID(),"candidate","WIBEE",UUID.randomUUID());
        var entry = new AnalysisOpinionState.Entry("candidate","WIBEE",lease.token(),null,null,null,null,null);
        var first = new AnalysisRunStore.OpinionWork(lease,null,null,entry);
        var second = new AnalysisRunStore.OpinionWork(lease,null,null,entry.accept(
                java.util.Map.of("messageId","challenge"),"topic",AnalysisOpinionProjection.Source.SERVER_MODEL_OFF,null));
        var proposed = new AnalysisOpinionProjection.Proposed(java.util.Map.of(),"topic","summary",
                AnalysisOpinionProjection.Source.SERVER_MODEL_OFF);
        when(store.requestOpinion(1,id,"key",input)).thenReturn(new AnalysisRunStore.OpinionStarted(null,lease),
                new AnalysisRunStore.OpinionStarted(null,null));
        when(store.opinionWork(lease)).thenReturn(first,second);
        when(workflow.opinion(any(),any(),any())).thenAnswer(invocation -> {
            java.util.function.BooleanSupplier enabled = invocation.getArgument(1);
            assertEquals(false,enabled.getAsBoolean());
            return proposed;
        });
        when(store.publishOpinion(lease,proposed)).thenReturn(true);
        var service = new AnalysisRunService(store,prompts,Runnable::run,null,workflow,model, mock(StudentAnalysisAccess.class));
        assertEquals(true,service.opinion(1,id,"key",input).accepted());
        assertEquals(false,service.opinion(1,id,"key",input).accepted());
        verify(store,times(2)).publishOpinion(lease,proposed);
        verify(store,never()).failOpinion(any(),any());
        verify(model).admitRequest(1L); // 동일 접수 재사용은 차감하지 않는다.
        verify(model,times(2)).opinionEnabled();
        verify(model,never()).invoke(anyLong(),any(V5RequestAssembler.Request.class),any(Runnable.class));
        verifyNoInteractions(prompts);
        verify(store,never()).stop(any(),any(),any());
    }

    @Test
    @DisplayName("수정 접수 후 실행기 거절은 요청 한도를 유지하고 수정 작업만 실패 처리한다")
    void revisionExecutorRejectionKeepsAnalysis() {
        var store = mock(AnalysisRunStore.class);
        var id = UUID.randomUUID();
        var input = new com.won.payday.ai.dto.AnalysisRunDtos.EditInput(0,1,1,java.util.List.of(
                new com.won.payday.ai.dto.AnalysisRunDtos.EditLine("line",100L,null)));
        var lease = new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
        var stopped = mock(com.won.payday.ai.dto.AnalysisRunDtos.Run.class);
        when(store.revise(1,id,"key",input)).thenReturn(new AnalysisRunStore.Started(null,lease));
        when(store.get(1,id)).thenReturn(stopped);
        var model = mock(V5ModelGateway.class);
        var service = new AnalysisRunService(store,null, task -> {
            throw new org.springframework.core.task.TaskRejectedException("busy");
        },null,null,model, mock(StudentAnalysisAccess.class));
        assertEquals(stopped,service.revise(1,id,"key",input));
        verify(model).admitRequest(1L);
        verifyNoMoreInteractions(model);
        verify(store).failRevision(eq(lease),any(),eq(AnalysisSessionStatus.FAILED));
        verify(store,never()).stop(any(),any(),any());
    }

    @Test
    @DisplayName("수정 작업의 중복 입력 방어 오류는 AI 실패가 아닌 INVALID_EDIT 차단으로 분류한다")
    void revisionInvalidEditIsBlocked() {
        var store = mock(AnalysisRunStore.class);
        var financial = mock(AnalysisFinancialInputs.class);
        var workflow = mock(AnalysisWorkflow.class);
        var prompts = mock(V5PromptRegistry.class);
        var model = mock(V5ModelGateway.class);
        var id = UUID.randomUUID();
        var input = new com.won.payday.ai.dto.AnalysisRunDtos.EditInput(0,1,1,java.util.List.of(
                new com.won.payday.ai.dto.AnalysisRunDtos.EditLine("line",100L,null)));
        var lease = new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
        var meeting = mock(AnalysisWorkflow.Draft.class);
        when(meeting.syncId()).thenReturn("sync");
        var work = new AnalysisRunStore.Work(lease,1,100L,UUID.randomUUID(),null,meeting);
        var revision = new AnalysisRunStore.RevisionWork(work,2,UUID.randomUUID(),input,java.util.Map.of(),java.util.List.of());
        var aliases = new V5References.Saved(1,id,1,java.time.OffsetDateTime.parse("2026-12-03T09:00:00+09:00"),java.util.List.of());
        var prepared = mock(AnalysisWorkflow.Prepared.class);
        when(store.revise(1,id,"key",input)).thenReturn(new AnalysisRunStore.Started(null,lease));
        when(store.revisionWork(lease)).thenReturn(revision);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(aliases,prepared,"sync"));
        when(workflow.revise(eq(prepared),eq(revision),any(),any())).thenThrow(new BusinessException(ErrorCode.INVALID_EDIT));
        new AnalysisRunService(store,prompts,Runnable::run,financial,workflow,model, mock(StudentAnalysisAccess.class)).revise(1,id,"key",input);
        var issue = ArgumentCaptor.forClass(Issue.class);
        verify(store).failRevision(eq(lease),issue.capture(),eq(AnalysisSessionStatus.BLOCKED));
        assertEquals(ErrorCode.INVALID_EDIT.getCode(),issue.getValue().code());
        assertEquals(false,issue.getValue().retryable());
        verify(store,never()).finishRevision(any(),anyLong(),any(),any());
        verify(model).admitRequest(1L);
        verifyNoMoreInteractions(model);
        verifyNoInteractions(prompts);
    }

    @Test
    @DisplayName("수정 비교 서비스는 ON/OFF를 게이트웨이에 위임하고 현재 작업권만 저장한다")
    void optionalComparisonUsesConfiguredModelAndCurrentLease() {
        for (boolean enabled : java.util.List.of(false, true)) {
            var store = mock(AnalysisRunStore.class);
            var financial = mock(AnalysisFinancialInputs.class);
            var workflow = mock(AnalysisWorkflow.class);
            var prompts = mock(V5PromptRegistry.class);
            var model = mock(V5ModelGateway.class);
            var id = UUID.randomUUID();
            var input = new com.won.payday.ai.dto.AnalysisRunDtos.EditInput(0,1,1,java.util.List.of(
                    new com.won.payday.ai.dto.AnalysisRunDtos.EditLine("line",100L,null)));
            var lease = new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
            var meeting = mock(AnalysisWorkflow.Draft.class);
            when(meeting.syncId()).thenReturn("sync");
            var work = new AnalysisRunStore.Work(lease,1,100L,UUID.randomUUID(),null,meeting);
            var revision = new AnalysisRunStore.RevisionWork(work,2,UUID.randomUUID(),input,java.util.Map.of(),java.util.List.of());
            var aliases = new V5References.Saved(1,id,1,java.time.OffsetDateTime.parse("2026-12-03T09:00:00+09:00"),java.util.List.of());
            var prepared = mock(AnalysisWorkflow.Prepared.class);
            var result = mock(AnalysisRevisionWorkflow.Result.class);
            var request = new V5RequestAssembler.Request("common.compare",id.toString(),1,
                    java.util.Map.of(),java.util.Set.of());
            when(store.revise(1,id,"key",input)).thenReturn(new AnalysisRunStore.Started(null,lease));
            when(store.revisionWork(lease)).thenReturn(revision);
            when(store.renewProviderWork(lease,true)).thenReturn(lease);
            when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(aliases,prepared,"sync"));
            when(model.comparisonEnabled()).thenReturn(enabled);
            when(model.invoke(eq(1L),eq(request),any(Runnable.class))).thenAnswer(invocation -> {
                Runnable guard=invocation.getArgument(2);
                for(int i=0;i<4;i++) guard.run(); // 생성·검토 거절·교정 생성·재검토
                return null;
            });
            when(workflow.revise(eq(prepared),eq(revision),any(),any())).thenAnswer(invocation -> {
                java.util.function.BooleanSupplier available = invocation.getArgument(2);
                java.util.function.Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke = invocation.getArgument(3);
                if (available.getAsBoolean()) invoke.apply(request);
                return result;
            });
            var service = new AnalysisRunService(store,prompts,Runnable::run,financial,workflow,model, mock(StudentAnalysisAccess.class));
            service.revise(1,id,"key",input);
            verify(model).admitRequest(1L);
            verify(model).comparisonEnabled();
            verify(model,times(enabled ? 1 : 0)).invoke(eq(1L),eq(request),any(Runnable.class));
            verify(store,times(enabled ? 5 : 0)).renewProviderWork(lease,true);
            verify(store).finishRevision(lease,2,"sync",result);
            verify(store,never()).failRevision(any(),any(),any());
            verifyNoInteractions(prompts);

            if (enabled) {
                // 이미 인계된 작업은 모델 호출조차 하지 않으며 실패/성공도 기록하지 않는다.
                clearInvocations(model,store);
                when(store.renewProviderWork(lease,true)).thenReturn(null);
                service.revise(1,id,"key",input);
                verify(model,never()).invoke(anyLong(),any(V5RequestAssembler.Request.class),any(Runnable.class));
                verify(store,never()).finishRevision(any(),anyLong(),any(),any());
                verify(store,never()).failRevision(any(),any(),any());
            }
        }
    }

    @Test
    @DisplayName("신규 접수 후 실행기 거절은 요청 한도를 유지하고 저장된 중단 상태를 반환한다")
    void returnsStoredStatusOnRejection() {
        var store = mock(AnalysisRunStore.class);
        var id = UUID.randomUUID();
        var input = new RunInput(0, 1L);
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        var stopped = mock(com.won.payday.ai.dto.AnalysisRunDtos.Run.class);
        when(store.start(1, id, "key", input)).thenReturn(new AnalysisRunStore.Started(null, lease));
        when(store.get(1, id)).thenReturn(stopped);
        var model = mock(V5ModelGateway.class);
        var service = new AnalysisRunService(store, null, task -> {
            throw new org.springframework.core.task.TaskRejectedException("busy");
        }, null, null, model, mock(StudentAnalysisAccess.class));
        assertEquals(stopped, service.start(1, id, "key", input));
        verify(model).admitRequest(1L);
        verifyNoMoreInteractions(model);
        verify(store).stop(eq(lease), any(), eq(AnalysisSessionStatus.FAILED));
    }

    @Test
    @DisplayName("선택 원금 부족은 신규 접수 검사 후 공급자 호출 없이 부족액으로 저장한다")
    void verifiedShortfallDoesNotCallModel() throws Exception {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var model = mock(V5ModelGateway.class);
        var financial = mock(AnalysisFinancialInputs.class);
        var id = UUID.randomUUID();
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        var renewed = new AnalysisRunStore.Lease(1, id, 1, 2, lease.token());
        var input = new RunInput(0, 1L);
        var schema = new com.won.payday.ai.contract.V5JsonSchemaValidator();
        java.util.Map<String,Object> fixture;
        try (var stream = getClass().getResourceAsStream("/fixtures/verification/v2.1/selected-principal-expected.json")) {
            fixture = schema.readObject(new String(java.util.Objects.requireNonNull(stream).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8));
        }
        var p03 = V5RequestAssembler.object(V5RequestAssembler.object(fixture.get("exceptionCases")).get("P03"));
        long selected = ((Number)p03.get("selected")).longValue(), mandatory = ((Number)p03.get("mandatory")).longValue();
        var shortfall = new AnalysisFinancialInputs.BudgetShortfall(selected, mandatory);
        assertEquals(((Number)p03.get("shortfall")).longValue(), shortfall.amountKrw());
        var aliases = new V5References.Saved(1, id, 1, java.time.OffsetDateTime.parse("2026-11-25T12:00:00+09:00"), java.util.List.of());
        var work = new AnalysisRunStore.Work(lease, 1, selected, UUID.randomUUID(), null, null);
        when(store.work(lease)).thenReturn(work);
        when(store.checkpoint(lease, aliases, null)).thenReturn(renewed);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(aliases, null, "sync", shortfall));
        when(store.start(1, id, "key", input)).thenReturn(new AnalysisRunStore.Started(null, lease));
        var workflow = mock(AnalysisWorkflow.class);
        new AnalysisRunService(store, prompts, Runnable::run, financial, workflow, model, mock(StudentAnalysisAccess.class)).start(1, id, "key", input);
        verify(store).stopShortfall(renewed, "sync", aliases, shortfall);
        verify(model).admitRequest(1L);
        verifyNoMoreInteractions(model);
        verifyNoInteractions(prompts, workflow);
    }

    @Test
    @DisplayName("분석 공급자 호출 직전 갱신된 작업권 버전만 결과 저장에 사용한다")
    void analysisProviderRenewalPropagatesLatestVersion() {
        var store=mock(AnalysisRunStore.class);
        var prompts=mock(V5PromptRegistry.class);
        var financial=mock(AnalysisFinancialInputs.class);
        var workflow=mock(AnalysisWorkflow.class);
        var model=mock(V5ModelGateway.class);
        var id=UUID.randomUUID();
        var input=new RunInput(0,1L);
        var initial=new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
        var second=new AnalysisRunStore.Lease(1,id,1,2,initial.token());
        var third=new AnalysisRunStore.Lease(1,id,1,3,initial.token());
        var work=new AnalysisRunStore.Work(initial,1,1,UUID.randomUUID(),null,null);
        var prepared=mock(AnalysisWorkflow.Prepared.class);
        var result=mock(AnalysisWorkflow.Published.class);
        when(store.start(1,id,"key",input)).thenReturn(new AnalysisRunStore.Started(null,initial));
        when(store.work(initial)).thenReturn(work);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null,prepared,"sync"));
        when(prompts.activationAllowed()).thenReturn(true);
        when(store.renewProviderWork(initial,false)).thenReturn(second);
        when(store.renewProviderWork(second,false)).thenReturn(third);
        when(workflow.run(eq(prepared),eq("sync"),isNull(),any(),any(),any())).thenAnswer(invocation -> {
            Runnable guard=invocation.getArgument(3 + 1);
            guard.run();
            guard.run();
            return result;
        });
        new AnalysisRunService(store,prompts,Runnable::run,financial,workflow,model,mock(StudentAnalysisAccess.class)).start(1,id,"key",input);
        verify(store).publish(third,"sync",null,result);
        verify(store,never()).publish(eq(initial),any(),any(),any());
    }

    @Test
    @DisplayName("CALC 실패는 API-16에 재시도 가능한 AI 작업 실패로 저장한다")
    void recordsRetryableCalculationFailure() {
        assertWorkflowFailure(ErrorCode.AI_CALL_FAILED, AnalysisSessionStatus.FAILED,
                ErrorCode.AI_CALL_FAILED.getCode(), true);
    }

    @Test
    @DisplayName("명시적 자료 미확인 차단은 재시도 불가 상태를 유지한다")
    void recordsNonRetryableInputsBlocked() {
        assertWorkflowFailure(ErrorCode.INVALID_INPUT, AnalysisSessionStatus.BLOCKED,
                "ANALYSIS_INPUTS_UNVERIFIED", false);
    }

    @Test
    @DisplayName("현재 작업의 첫 발표 저장 조건 불일치는 재시도 가능한 작업 실패로 분류한다")
    void recordsRetryablePublicationFailure() {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var financial = mock(AnalysisFinancialInputs.class);
        var workflow = mock(AnalysisWorkflow.class);
        var id = UUID.randomUUID();
        var input = new RunInput(0, 1L);
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        var work = new AnalysisRunStore.Work(lease, 1, 1, UUID.randomUUID(), null, null);
        var prepared = mock(AnalysisWorkflow.Prepared.class);
        var result = mock(AnalysisWorkflow.Published.class);
        when(store.start(1, id, "key", input)).thenReturn(new AnalysisRunStore.Started(null, lease));
        when(store.work(lease)).thenReturn(work);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null, prepared, "sync"));
        when(prompts.activationAllowed()).thenReturn(true);
        when(workflow.run(eq(prepared), eq("sync"), isNull(), any(), any(), any())).thenReturn(result);
        doThrow(new IllegalStateException("첫 발표 완료 결과 저장 조건 불일치"))
                .when(store).publish(lease, "sync", null, result);
        new AnalysisRunService(store, prompts, Runnable::run, financial, workflow, mock(V5ModelGateway.class), mock(StudentAnalysisAccess.class))
                .start(1, id, "key", input);
        var issue = ArgumentCaptor.forClass(Issue.class);
        verify(store).stop(eq(lease), issue.capture(), eq(AnalysisSessionStatus.FAILED));
        assertEquals(ErrorCode.AI_CALL_FAILED.getCode(), issue.getValue().code());
        assertEquals(true, issue.getValue().retryable());
        verify(store, never()).stop(any(), any(), eq(AnalysisSessionStatus.BLOCKED));
    }

    @Test
    @DisplayName("일시 공급자 장애는 같은 분석의 체크포인트 재시도 안내로 저장")
    void recordsTemporaryProviderFailureAsResume() {
        var store=mock(AnalysisRunStore.class);
        var prompts=mock(V5PromptRegistry.class);
        var financial=mock(AnalysisFinancialInputs.class);
        var workflow=mock(AnalysisWorkflow.class);
        var id=UUID.randomUUID();
        var input=new RunInput(0,1L);
        var lease=new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
        var work=new AnalysisRunStore.Work(lease,1,1,UUID.randomUUID(),null,null);
        var prepared=mock(AnalysisWorkflow.Prepared.class);
        when(store.start(1,id,"key",input)).thenReturn(new AnalysisRunStore.Started(null,lease));
        when(store.work(lease)).thenReturn(work);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null,prepared,"sync"));
        when(prompts.activationAllowed()).thenReturn(true);
        when(workflow.run(eq(prepared),eq("sync"),isNull(),any(),any(),any()))
                .thenThrow(new com.won.payday.ai.client.LlmProviderException(503,false));
        new AnalysisRunService(store,prompts,Runnable::run,financial,workflow,mock(V5ModelGateway.class),mock(StudentAnalysisAccess.class))
                .start(1,id,"key",input);
        var issue=ArgumentCaptor.forClass(Issue.class);
        verify(store).stop(eq(lease),issue.capture(),eq(AnalysisSessionStatus.FAILED));
        assertEquals(ErrorCode.AI_CALL_FAILED.getCode(),issue.getValue().code());
        assertTrue(issue.getValue().retryable());
        assertTrue(issue.getValue().message().contains("저장된 검산·발표"));
        verify(store,never()).publish(any(),any(),any(),any());
    }

    private void assertWorkflowFailure(ErrorCode failure, AnalysisSessionStatus status, String code, boolean retryable) {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var financial = mock(AnalysisFinancialInputs.class);
        var workflow = mock(AnalysisWorkflow.class);
        var id = UUID.randomUUID();
        var input = new RunInput(0, 1L);
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        var work = new AnalysisRunStore.Work(lease, 1, 1, UUID.randomUUID(), null, null);
        var prepared = mock(AnalysisWorkflow.Prepared.class);
        when(store.start(1, id, "key", input)).thenReturn(new AnalysisRunStore.Started(null, lease));
        when(store.work(lease)).thenReturn(work);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null, prepared, "sync"));
        when(prompts.activationAllowed()).thenReturn(true);
        when(workflow.run(eq(prepared), eq("sync"), isNull(), any(), any(), any()))
                .thenThrow(new BusinessException(failure));
        new AnalysisRunService(store, prompts, Runnable::run, financial, workflow, mock(V5ModelGateway.class), mock(StudentAnalysisAccess.class))
                .start(1, id, "key", input);
        var issue = ArgumentCaptor.forClass(Issue.class);
        verify(store).stop(eq(lease), issue.capture(), eq(status));
        assertEquals(code, issue.getValue().code());
        assertEquals(retryable, issue.getValue().retryable());
        verify(store, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("비활성 v5는 신규 접수만 검사하고 동일 접수와 공급자 호출은 실행하지 않는다")
    void recordsDisabledModelOnce() {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var id = UUID.randomUUID();
        var input = new RunInput(0, 1L);
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        var financial = mock(AnalysisFinancialInputs.class);
        var work = new AnalysisRunStore.Work(lease, 1, 1, UUID.randomUUID(), null, null);
        when(store.work(lease)).thenReturn(work);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null, null, null));
        when(store.start(1, id, "key", input))
                .thenReturn(new AnalysisRunStore.Started(null, lease), new AnalysisRunStore.Started(null, null));
        var model = mock(V5ModelGateway.class);
        var service = new AnalysisRunService(store, prompts, Runnable::run, financial, mock(AnalysisWorkflow.class), model, mock(StudentAnalysisAccess.class));
        service.start(1, id, "key", input);
        service.start(1, id, "key", input);
        var issue = ArgumentCaptor.forClass(Issue.class);
        verify(store).stop(eq(lease), issue.capture(), eq(AnalysisSessionStatus.BLOCKED));
        verify(prompts).activationAllowed();
        verify(model).admitRequest(1L);
        verifyNoMoreInteractions(model);
        assertEquals(ErrorCode.AI_DISABLED.getCode(), issue.getValue().code());
    }

    @Test
    @DisplayName("권한·예산·장부·중단 오류는 신규 분석의 작업권을 차단하고 실행기에 전달하지 않는다")
    void rejectsAdmissionWithoutProviderDispatch() {
        for (var code : java.util.List.of(ErrorCode.AI_ACCESS_DENIED, ErrorCode.AI_BUDGET_EXHAUSTED,
                ErrorCode.AI_BUDGET_UNAVAILABLE, ErrorCode.AI_DISABLED)) {
            var store = mock(AnalysisRunStore.class);
            var executor = mock(org.springframework.core.task.TaskExecutor.class);
            var model = mock(V5ModelGateway.class);
            var prompts = mock(V5PromptRegistry.class);
            var financial = mock(AnalysisFinancialInputs.class);
            var workflow = mock(AnalysisWorkflow.class);
            var id = UUID.randomUUID();
            var input = new RunInput(0, 1L);
            var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
            when(store.start(1, id, "key", input)).thenReturn(new AnalysisRunStore.Started(null, lease));
            doThrow(new BusinessException(code)).when(model).admitRequest(1L);
            var service = new AnalysisRunService(store, prompts, executor, financial, workflow, model, mock(StudentAnalysisAccess.class));
            assertEquals(code, assertThrows(BusinessException.class,
                    () -> service.start(1, id, "key", input)).getErrorCode());
            var issue = ArgumentCaptor.forClass(Issue.class);
            verify(store).stop(eq(lease), issue.capture(), eq(AnalysisSessionStatus.BLOCKED));
            assertEquals(code.getCode(), issue.getValue().code());
            assertEquals(false, issue.getValue().retryable());
            verify(model).admitRequest(1L);
            verifyNoMoreInteractions(model);
            verifyNoInteractions(executor, prompts, financial, workflow);
        }
    }

    @Test
    @DisplayName("학생 분석은 등록표 OFF에서도 검산 작업으로 진행하며 실제 모델 접수와 전송은 0회")
    void studentFixedRouteNeverCallsProvider() throws Exception {
        var store=mock(AnalysisRunStore.class);
        var prompts=mock(V5PromptRegistry.class);
        var model=mock(V5ModelGateway.class);
        var students=mock(StudentAnalysisAccess.class);
        var financial=mock(AnalysisFinancialInputs.class);
        var workflow=mock(AnalysisWorkflow.class);
        var prepared=LiveAiComparisonFixture.prepared(new com.won.payday.ai.contract.V5JsonSchemaValidator());
        var id=prepared.scope().runId();
        var input=new RunInput(0,1L);
        var lease=new AnalysisRunStore.Lease(1,id,1,1,UUID.randomUUID());
        var work=new AnalysisRunStore.Work(lease,1,1000L,UUID.randomUUID(),null,null);
        var published=mock(AnalysisWorkflow.Published.class);
        when(students.fixedMode(1L)).thenReturn(true);
        when(store.start(1,id,"student",input)).thenReturn(new AnalysisRunStore.Started(null,lease));
        when(store.work(lease)).thenReturn(work);
        // #150: 각 호출 직전 작업권은 renewProviderWork로 갱신 확인한다.
        when(store.renewProviderWork(lease,false)).thenReturn(lease);
        when(financial.load(work)).thenReturn(new AnalysisFinancialInputs.Loaded(null,prepared,"sync"));
        when(workflow.run(eq(prepared),eq("sync"),isNull(),any(),any(),any())).thenAnswer(call -> {
            java.util.function.Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke=call.getArgument(3);
            assertEquals("FACT_PACK",invoke.apply(prepared.analyze()).response().get("type"));
            return published;
        });
        new AnalysisRunService(store,prompts,Runnable::run,financial,workflow,model,students).start(1,id,"student",input);
        verify(store).publish(lease,"sync",null,published);
        verifyNoInteractions(model,prompts);
    }
}
