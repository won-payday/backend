package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class V5ModelGatewayTest {
    private final V5PromptRegistry registry = mock(V5PromptRegistry.class);
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = mock(V5WireGuard.class);
    private final LlmClient client = mock(LlmClient.class);
    private final V5ModelGateway gateway = new V5ModelGateway(registry, schema, guard, client);

    @Test
    @DisplayName("선택적 의견은 등록표와 실제 공급자 두 조건이 모두 ON일 때만 활성화")
    void optionalOpinionGate() {
        assertFalse(gateway.opinionEnabled());
        verifyNoInteractions(client);
        when(registry.activationAllowed()).thenReturn(true);
        assertFalse(gateway.opinionEnabled());
        when(client.enabled()).thenReturn(true);
        assertTrue(gateway.opinionEnabled());
        verify(client,never()).generate(anyString(),anyString());
    }

    private void registered() {
        when(registry.loadForInspection("common.analyze")).thenReturn(
                new V5PromptRegistry.PromptEntry("common.analyze", "system", "request", "response"));
    }

    @Test
    @DisplayName("선택적 비교 사용 가능 여부는 등록표 승인과 공급자 설정이 모두 필요하다")
    void comparisonRequiresApprovedRegistryAndEnabledProvider() {
        assertFalse(gateway.comparisonEnabled());
        verifyNoInteractions(client);
        when(registry.activationAllowed()).thenReturn(true);
        when(client.enabled()).thenReturn(false);
        assertFalse(gateway.comparisonEnabled());
        var disabled = new com.won.payday.ai.client.DisabledLlmClient();
        assertFalse(new V5ModelGateway(registry,schema,guard,disabled).comparisonEnabled());
        when(client.enabled()).thenReturn(true);
        assertTrue(gateway.comparisonEnabled());
        verify(client,never()).generate(anyString(),anyString());
        verify(registry,never()).loadForInspection(anyString());
    }

    @Test
    @DisplayName("503은 같은 요청으로 지연 재시도하되 총 두 전송으로 제한한다")
    void backsOffOnTransientProviderFailure() {
        registered();
        when(client.generate(anyString(),anyString())).thenThrow(
                new com.won.payday.ai.client.LlmProviderException(503,false));
        long start=System.nanoTime();
        var failure=assertThrows(com.won.payday.ai.client.LlmProviderException.class,()->
                gateway.invoke("common.analyze","run",1,Map.of(),Set.of()));
        assertEquals(ErrorCode.AI_CALL_FAILED,failure.getErrorCode());
        assertTrue(failure.retryable());
        assertEquals(503,failure.httpStatus());
        assertTrue(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)>=2_000L);
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(2)).generate(system.capture(),user.capture());
        assertEquals(system.getAllValues().getFirst(),system.getAllValues().getLast());
        assertEquals(user.getAllValues().getFirst(),user.getAllValues().getLast());
    }

    @Test
    @DisplayName("영구 HTTP 및 미확인 공급자 장애를 재전송하지 않는다")
    void doesNotRetryPermanentOrUnknownProviderFailure() {
        registered();
        for (Integer status : java.util.Arrays.asList(401,403,400,null)) {
            clearInvocations(client);
            doThrow(new com.won.payday.ai.client.LlmProviderException(status,false))
                    .when(client).generate(anyString(),anyString());
            assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->
                    gateway.invoke("common.analyze","run",1,Map.of(),Set.of())).getErrorCode());
            verify(client,times(1)).generate(anyString(),anyString());
        }
    }

    @Test
    @DisplayName("Gateway 동시 공급자 전송은 두 개 이하이며 대기 후 작업권을 검사한다")
    void boundsConcurrentTransmissionsAndChecksQueuedLease() throws Exception {
        registered();
        var inFlight=new java.util.concurrent.atomic.AtomicInteger();
        var peak=new java.util.concurrent.atomic.AtomicInteger();
        var entered=new java.util.concurrent.CountDownLatch(2);
        var release=new java.util.concurrent.CountDownLatch(1);
        var thirdStarted=new java.util.concurrent.CountDownLatch(1);
        var valid=new java.util.concurrent.atomic.AtomicBoolean(true);
        when(client.generate(anyString(),anyString())).thenAnswer(invocation->{
            int n=inFlight.incrementAndGet();
            peak.accumulateAndGet(n,Math::max);
            entered.countDown();
            try {
                assertTrue(release.await(5,java.util.concurrent.TimeUnit.SECONDS));
                return new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}",null,null,null,1);
            } finally { inFlight.decrementAndGet(); }
        });
        var executor=java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            var req=new V5RequestAssembler.Request("common.analyze","run",1,Map.of(),Set.of());
            var first=executor.submit(()->gateway.invoke(req));
            var second=executor.submit(()->gateway.invoke(req));
            assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));
            var lost=new IllegalStateException("작업권 상실");
            var third=executor.submit(()->{
                thirdStarted.countDown();
                return gateway.invoke(req,()->{ if (!valid.get()) throw lost; });
            });
            assertTrue(thirdStarted.await(5,java.util.concurrent.TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    ()->third.get(150,java.util.concurrent.TimeUnit.MILLISECONDS));
            assertEquals(2,peak.get());
            valid.set(false);
            release.countDown();
            first.get(5,java.util.concurrent.TimeUnit.SECONDS);
            second.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertSame(lost,assertThrows(java.util.concurrent.ExecutionException.class,
                    ()->third.get(5,java.util.concurrent.TimeUnit.SECONDS)).getCause());
            assertEquals(2,peak.get());
            verify(client,times(2)).generate(anyString(),anyString());
            // 만료 검사에서도 슬롯 반환이 보장된다.
            assertEquals("BLOCKED",gateway.invoke(req).response().get("type"));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("503 지연 후 작업권 상실이면 재전송하지 않는다")
    void rechecksLeaseAfterTransientDelay() {
        registered();
        when(client.generate(anyString(),anyString())).thenThrow(
                new com.won.payday.ai.client.LlmProviderException(503,false));
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        var lost=new IllegalStateException("작업권 상실");
        var req=new V5RequestAssembler.Request("common.analyze","run",1,Map.of(),Set.of());
        assertSame(lost,assertThrows(IllegalStateException.class,()->gateway.invoke(req,()->{
            if (checks.incrementAndGet()==2) throw lost;
        })));
        verify(client,times(1)).generate(anyString(),anyString());
    }

    @Test
    @DisplayName("모델 호출이 비활성화되어 있으면 공급자를 호출하지 않는다")
    void disabledRegistryNeverCallsProvider() {
        doThrow(new IllegalStateException("disabled")).when(registry).requireActivationAllowed();
        assertThrows(IllegalStateException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("잘못된 요청은 공급자 호출 전에 차단한다")
    void invalidRequestNeverCallsProvider() {
        registered();
        doThrow(new IllegalStateException("invalid request")).when(guard)
                .validateRequestAgainstSession(anyString(), anyMap(), anyString(), anyLong(), anyMap());
        assertThrows(IllegalStateException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("응답 형식 오류 시 동일한 요청에 서버 고정 교정만 추가해 한 번 재시도한다")
    void retriesMalformedResponseWithSameEnvelope() {
        registered();
        when(client.generate(anyString(), anyString()))
                .thenReturn(new LlmResult("{}", null, null, null, 1))
                .thenReturn(new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}", null, null, null, 1));
        // 첫 응답은 실제 스키마 검증 실패, 두 번째는 모의 검증을 통과시켜 재시도만 확인한다.
        doAnswer(inv -> {
            Map<?,?> response = inv.getArgument(1);
            if (response.isEmpty()) schema.validate("wire-analyze-response", Map.of());
            return null;
        }).when(guard).validateResponse(eq("analyze"), anyMap(), isNull(), anySet());
        var result = gateway.invoke("common.analyze", "run", 1, Map.of(), Set.of());
        assertEquals("BLOCKED", result.response().get("type"));
        var captured = org.mockito.ArgumentCaptor.forClass(String.class);
        var system = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client, times(2)).generate(system.capture(), captured.capture());
        assertEquals("system",system.getAllValues().getFirst());
        assertTrue(system.getAllValues().getLast().contains("필수 키, 자료형, 허용 코드"));
        assertEquals(captured.getAllValues().get(0), captured.getAllValues().get(1));
        assertEquals(result.requestId(), schema.readObject(captured.getValue()).get("request_id"));
    }

    @Test
    @DisplayName("OPEN 후보 설명 누락은 동일 envelope의 기존 1회 교정으로만 재호출하고 실제 모델 문장을 보존한다")
    void openExplanationUsesExistingBoundedCorrection() {
        when(registry.loadForInspection("pudding.open")).thenReturn(
                new V5PromptRegistry.PromptEntry("pudding.open","system","request","response"));
        var card=V5ReservationProjection.row("candidateId","candidate-1","totalNewAllocationKrw",1000L,"lines",java.util.List.of(
                V5ReservationProjection.row("category","LIVING","amountKrw",1000L,"timing","KEEP","certainty","CONFIRMED","effects",java.util.List.of())));
        var payload=V5ReservationProjection.row("speaker","pudding","public_cards",java.util.List.of(
                V5ReservationProjection.row("role","pudding","plan_ref","candidate-1")),"public_evidence",java.util.List.of(),
                "candidate_explanation_facts",AnalysisCandidateExplanation.catalog(card));
        var request=new V5RequestAssembler.Request("pudding.open","run",1L,payload,Set.of());
        var valid=AnalysisCandidateExplanationTest.syntheticOpening(request);
        var missing=new java.util.LinkedHashMap<>(valid);
        missing.remove("candidate_explanation");
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) return reviewVerdict(user,"ALLOW");
            return new LlmResult(schema.writeJson(system.contains("CORRECTION")?valid:missing),null,null,null,1);
        });
        var result=gateway.invoke(request);
        assertEquals(valid,result.response());
        var captured=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(3)).generate(anyString(),captured.capture());
        assertEquals(captured.getAllValues().get(0),captured.getAllValues().get(1));
        assertEquals(valid.get("text"),V5RequestAssembler.object(schema.readObject(captured.getAllValues().get(2)).get("input")).get("proposed_text"));
    }

    @Test
    @DisplayName("발언 의미 위반은 기존 Gateway 교정 한도에서만 재요청하고 검증된 모델 문장을 보존한다")
    void meetingSpeechUsesExistingCorrection() {
        String key="wibee.challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        String id="opinion-v3-topic-1-challenge", fact="추가 여유금 250,000원 유지 계획(추가 상환·저축·투자에 미배정)";
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary",fact)));
        // 같은 금액·근거라도 반대 의미의 문장은 검토 모델이 REJECT하는 합성 경계.
        var bad=Map.<String,Object>of("text","25만 원을 이미 투자했어.","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var valid=Map.<String,Object>of("text","여유금 25만 원을 남긴다면, 다른 선택에 쓸 돈이 줄어들지 않을까?","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) return reviewVerdict(user,user.contains("이미 투자")?"REJECT":"ALLOW");
            return new LlmResult(schema.writeJson(system.contains("CORRECTION")?valid:bad),null,null,null,1);
        });
        var result=gateway.invoke(key,"run",1L,payload,Set.of(id));
        assertEquals(valid,result.response());
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(4)).generate(system.capture(),user.capture());
        assertEquals(user.getAllValues().get(0),user.getAllValues().get(2));
        assertTrue(system.getAllValues().get(2).contains("배정 계획과 실제 거래 완료"));
        assertFalse(system.getAllValues().get(2).contains("이미 투자"));
        assertEquals(valid.get("text"),V5RequestAssembler.object(schema.readObject(user.getAllValues().get(3)).get("input")).get("proposed_text"));
    }

    @Test
    @DisplayName("재반박의 다른 논점 금액 거절 시 고정 수치 경계 교정만 보내고 모델 원문을 유지한다")
    void replyAmountBoundaryUsesSpecificCorrection() {
        String key="pudding.reply",topic="opinion-v3-topic-1";
        String id=topic+"-reply",fact="추가 여유금 250,000원 유지 계획";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var payload=V5ReservationProjection.row("referenced_speech",Map.of(
                "speech_id","challenge-1","evidence_ids",java.util.List.of(topic+"-challenge")),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary",fact)));
        var invalid=Map.<String,Object>of("text","다른 몫 260,000원까지 언급할게.","responds_to","challenge-1",
                "evidence_ids",java.util.List.of(id));
        var valid=Map.<String,Object>of("text","여유금을 남겨야 갑작스러운 지출에도 대응할 수 있어.","responds_to","challenge-1",
                "evidence_ids",java.util.List.of(id));
        var failure=assertThrows(AnalysisMeetingSpeech.Rejected.class,
                ()->AnalysisMeetingSpeech.validateForRequest("reply",payload,invalid));
        assertEquals(AnalysisMeetingSpeech.Failure.TEXT_AMOUNT,failure.reason());
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) return reviewVerdict(user,"ALLOW");
            return new LlmResult(schema.writeJson(system.contains("SERVER SPEECH CORRECTION")?valid:invalid),null,null,null,1);
        });
        assertEquals(valid,gateway.invoke(key,"run",1L,payload,Set.of(id)).response());
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(3)).generate(system.capture(),user.capture());
        assertEquals(user.getAllValues().get(0),user.getAllValues().get(1));
        assertTrue(system.getAllValues().get(1).contains("선택한 단일 evidence의 summary"));
        assertFalse(system.getAllValues().get(1).contains("260,000"));
        assertEquals(valid.get("text"),V5RequestAssembler.object(schema.readObject(user.getAllValues().get(2)).get("input")).get("proposed_text"));
    }

    @Test
    void publicTextCanUseThirdGenerationAndRetainsAllFixedCorrectionHints() {
        String key="wibee.challenge",id="opinion-v3-topic-1-challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary","추가 여유금 250,000원 유지 계획")));
        var bad=Map.<String,Object>of("text","25만 원을 이미 투자했어.","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var good=Map.<String,Object>of("text","25만 원을 여유금으로 남기는 건 어때?","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var generated=new java.util.concurrent.atomic.AtomicInteger();
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) return reviewVerdict(user,user.contains("이미 투자")?"REJECT":"ALLOW");
            return switch(generated.incrementAndGet()) {
                case 1 -> new LlmResult("not-json",null,null,null,1);
                case 2 -> new LlmResult(schema.writeJson(bad),null,null,null,1);
                default -> new LlmResult(schema.writeJson(good),null,null,null,1);
            };
        });
        assertEquals(good,gateway.invoke(key,"run",1L,payload,Set.of(id)).response());
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(5)).generate(system.capture(),user.capture());
        assertEquals(user.getAllValues().get(0),user.getAllValues().get(1));
        assertEquals(user.getAllValues().get(0),user.getAllValues().get(3));
        assertTrue(system.getAllValues().get(3).contains("JSON 문법"));
        assertTrue(system.getAllValues().get(3).contains("배정 계획과 실제 거래 완료"));
        assertFalse(system.getAllValues().get(3).contains("이미 투자"));
    }

    @Test
    @DisplayName("ANALYZE는 기존 두 전송, PREPARE는 교정 안내 포함 세 전송만 허용")
    void financialWireStagesStillStopAtTwoAttempts() {
        for(String key:java.util.List.of("common.analyze","pudding.prepare","wibee.prepare","dooji.prepare")) {
            when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
            for(boolean secondIsProviderFailure:java.util.List.of(false,true)) {
                reset(client);
                var first=new LlmResult("not-json",null,null,null,1);
                var third=new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}",null,null,null,1);
                var stubbing=when(client.generate(anyString(),anyString())).thenReturn(first);
                if(secondIsProviderFailure) stubbing.thenThrow(new com.won.payday.ai.client.LlmProviderException(503,false)).thenReturn(third);
                else stubbing.thenReturn(new LlmResult("{}",null,null,null,1,LlmResult.FinishReason.LENGTH),third);
                var request=new V5RequestAssembler.Request(key,"run",1L,Map.of(),Set.of());
                boolean prepare=key.endsWith(".prepare");
                if(prepare) assertDoesNotThrow(()->gateway.invoke(request),key);
                else assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->gateway.invoke(request)).getErrorCode(),key);
                var user=org.mockito.ArgumentCaptor.forClass(String.class);
                var system=org.mockito.ArgumentCaptor.forClass(String.class);
                verify(client,times(prepare?3:2)).generate(system.capture(),user.capture());
                assertEquals(user.getAllValues().get(0),user.getAllValues().get(1),key);
                assertTrue(system.getAllValues().get(1).contains("JSON 문법"),key);
                assertTrue(system.getAllValues().stream().noneMatch(v->v.contains("SERVER PUBLIC TEXT REVIEW")),key);
            }
        }
    }

    @Test
    @DisplayName("공개 단계 세 생성·세 거절과 일시적 검토 장애 재전송 한 번으로 최대 7회 후 안전 종료")
    void publicTextExhaustsAtSevenWithoutReviewBypass() {
        String key="wibee.challenge",id="opinion-v3-topic-1-challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary","추가 여유금 250,000원 유지 계획")));
        var rejected=Map.<String,Object>of("text","25만 원을 이미 투자했어.","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var generated=new java.util.concurrent.atomic.AtomicInteger();
        var reviewed=new java.util.concurrent.atomic.AtomicInteger();
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) {
                if(reviewed.incrementAndGet()==1) throw new com.won.payday.ai.client.LlmProviderException(503,false);
                return reviewVerdict(user,"REJECT");
            }
            generated.incrementAndGet();
            return new LlmResult(schema.writeJson(rejected),null,null,null,1);
        });
        assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->
                gateway.invoke(key,"run",1L,payload,Set.of(id))).getErrorCode());
        assertEquals(3,generated.get());
        assertEquals(4,reviewed.get());
        verify(client,times(7)).generate(anyString(),anyString());
    }

    @Test
    void transientReviewFailureRetriesOnlyReviewAndPreservesOriginalText() {
        String key="wibee.challenge",id="opinion-v3-topic-1-challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary","추가 여유금 250,000원 유지 계획")));
        var good=Map.<String,Object>of("text","25만 원을 여유금으로 남기는 건 어때?","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var reviews=new java.util.concurrent.atomic.AtomicInteger();
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(!system.contains("SERVER PUBLIC TEXT REVIEW")) return new LlmResult(schema.writeJson(good),null,null,null,1);
            if(reviews.incrementAndGet()==1) throw new com.won.payday.ai.client.LlmProviderException(503,false);
            return reviewVerdict(user,"ALLOW");
        });
        assertEquals(good,gateway.invoke(key,"run",1L,payload,Set.of(id)).response());
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(3)).generate(system.capture(),user.capture());
        var first=schema.readObject(user.getAllValues().get(1));
        var second=schema.readObject(user.getAllValues().get(2));
        assertNotEquals(first.get("review_id"),second.get("review_id"));
        assertEquals(first.get("input"),second.get("input"));
        assertTrue(system.getAllValues().get(1).contains("SERVER PUBLIC TEXT REVIEW"));
        assertEquals(system.getAllValues().get(1),system.getAllValues().get(2));
    }

    private LlmResult reviewVerdict(String user,String decision) {
        return new LlmResult(schema.writeJson(Map.of("review_id",schema.readObject(user).get("review_id"),
                "decision",decision,"reason_code","ALLOW".equals(decision)?"NONE":"EXECUTION")),null,null,null,1);
    }

    @Test
    void lostLeaseAfterTransientReviewFailurePreventsFurtherTransmission() {
        String key="wibee.challenge",id="opinion-v3-topic-1-challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary","추가 여유금 250,000원 유지 계획")));
        var good=Map.<String,Object>of("text","25만 원을 여유금으로 남기는 건 어때?","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) throw new com.won.payday.ai.client.LlmProviderException(503,false);
            return new LlmResult(schema.writeJson(good),null,null,null,1);
        });
        var request=new V5RequestAssembler.Request(key,"run",1L,payload,Set.of(id));
        var lost=new IllegalStateException("lease lost");
        assertSame(lost,assertThrows(IllegalStateException.class,()->gateway.invoke(request,()->{
            if(checks.incrementAndGet()==3) throw lost;
        })));
        assertEquals(3,checks.get());
        verify(client,times(2)).generate(anyString(),anyString());
    }

    @Test
    void invalidReviewCannotPublishAndLeaseIsCheckedBeforeSecondCall() {
        String key="wibee.challenge";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        String id="opinion-v3-topic-1-challenge";
        var payload=V5ReservationProjection.row("referenced_speech",Map.of("speech_id","opening-1"),
                "public_evidence",java.util.List.of(Map.of("evidence_id",id,"summary","추가 여유금 250,000원 유지 계획")));
        var valid=Map.<String,Object>of("text","여유금으로 남겨 두는 건 어때?","responds_to","opening-1","evidence_ids",java.util.List.of(id));
        when(client.generate(anyString(),anyString())).thenReturn(new LlmResult(schema.writeJson(valid),null,null,null,1),
                new LlmResult("{\"review_id\":\"wrong\",\"decision\":\"ALLOW\",\"reason_code\":\"NONE\"}",null,null,null,1));
        var request=new V5RequestAssembler.Request(key,"run",1L,payload,Set.of(id));
        assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->gateway.invoke(request)).getErrorCode());
        verify(client,times(2)).generate(anyString(),anyString());
        clearInvocations(client);
        when(client.generate(anyString(),anyString())).thenReturn(new LlmResult(schema.writeJson(valid),null,null,null,1));
        var count=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class,()->gateway.invoke(request,()->{
            if(count.incrementAndGet()==2) throw new IllegalStateException("lease lost");
        }));
        verify(client,times(1)).generate(anyString(),anyString());
    }

    @Test
    void compareReviewRejectsFalseCompletionAndPreservesNaturalExplanation() {
        String key="common.compare";
        when(registry.loadForInspection(key)).thenReturn(new V5PromptRegistry.PromptEntry(key,"system","request","response"));
        var row=V5ReservationProjection.row("fact_id","f1","kind","choice","phrases",java.util.List.of("직접 증권계좌 입금 200,000원 계획(실제 매수 아님)"));
        var catalog=V5ReservationProjection.row("plan_ref","plan","facts",java.util.List.of(row));
        var side=V5ReservationProjection.row("total_new_allocation_krw",200000L,
                "items",java.util.List.of(V5ReservationProjection.row("item_ref","item-1","purpose","SECURITIES_DEPOSIT",
                        "new_allocation_krw",200000L,"execution_total_krw",200000L)));
        var payload=V5ReservationProjection.row("selected_original",side,"edited",side,
                "comparison_facts",Map.of("original",catalog,"edited",catalog),
                "changes",java.util.List.of(),"validation",Map.of("blockers",java.util.List.of()));
        var bad=V5ReservationProjection.row("changes",java.util.List.of(),"benefits",java.util.List.of(
                Map.of("text","20만 원어치 매수가 끝났어.","evidence_ids",java.util.List.of("e1"))),
                "tradeoffs",java.util.List.of(),"execution_issues",java.util.List.of(),"evidence_ids",java.util.List.of("e1"));
        var good=V5ReservationProjection.row("changes",java.util.List.of(),"benefits",java.util.List.of(
                Map.of("text","20만 원을 증권계좌에 넣어 둘 계획이야. 아직 매수하지 않았어.","evidence_ids",java.util.List.of("e1"))),
                "tradeoffs",java.util.List.of(),"execution_issues",java.util.List.of(),"evidence_ids",java.util.List.of("e1"));
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0),user=inv.getArgument(1);
            if(system.contains("SERVER PUBLIC TEXT REVIEW")) return reviewVerdict(user,user.contains("매수가 끝났어")?"REJECT":"ALLOW");
            return new LlmResult(schema.writeJson(system.contains("CORRECTION")?good:bad),null,null,null,1);
        });
        var result=gateway.invoke(key,"run",1L,payload,Set.of("e1"));
        assertEquals(good,result.response());
        verify(client,times(4)).generate(anyString(),anyString());
    }

    private Map<String,Object> shape(String name) throws Exception {
        return schema.readObject(new org.springframework.core.io.ClassPathResource(
                "fixtures/ai/personas-v5/shape/"+name).getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("실제 가드의 짧은 완료 응답을 현재 요청에 결합해 기존 내부 FACT_PACK으로 정규화")
    void commonAckNormalizesWithoutEchoingFinancialData() throws Exception {
        registered();
        var input = shape("analyze-input.json");
        @SuppressWarnings("unchecked")
        var facts = (Map<String,Object>)shape("wire-fact-pack-response.json").get("payload");
        input.put("server_fact_pack",facts);
        var real = new V5ModelGateway(registry,schema,new V5WireGuard(schema),client);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        when(client.generate(anyString(),anyString())).thenAnswer(invocation -> {
            var envelope = schema.readObject(invocation.getArgument(1));
            String id = (String)envelope.get("request_id");
            // 첫 호출은 유효한 JSON이라도 현재 요청 ID와 다르므로 거절해야 한다.
            var ack = Map.of("type","FACT_PACK_ACK","payload",Map.of("request_id",
                    calls.getAndIncrement()==0?"stale-request":id));
            return new LlmResult(schema.writeJson(ack),null,null,null,1,LlmResult.FinishReason.STOP);
        });
        var result = real.invoke("common.analyze","shape-run",1,input,Set.of("e1"));
        assertEquals(Map.of("type","FACT_PACK","payload",facts),result.response());
        assertNotSame(facts,result.response().get("payload"));
        verify(client,times(2)).generate(anyString(),anyString());
    }

    @Test
    @DisplayName("서버 확정 사실이 없으면 완료 응답을 수락하지 않고 기존 오류로 종료")
    void commonAckWithoutFactsFailsClosed() throws Exception {
        registered();
        var input = shape("analyze-input.json");
        input.put("server_fact_pack",null);
        when(client.generate(anyString(),anyString())).thenAnswer(invocation ->
                new LlmResult(schema.writeJson(Map.of("type","FACT_PACK_ACK","payload",
                        Map.of("request_id",schema.readObject(invocation.getArgument(1)).get("request_id")))),
                        null,null,null,1,LlmResult.FinishReason.STOP));
        var real = new V5ModelGateway(registry,schema,new V5WireGuard(schema),client);
        assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,
                ()->real.invoke("common.analyze","shape-run",1,input,Set.of("e1"))).getErrorCode());
        verify(client,times(2)).generate(anyString(),anyString());
    }

    @Test
    @DisplayName("종료 사유가 길이 제한이면 유효해 보이는 JSON도 수락하지 않는다")
    void incompleteFinishIsRetriedWithoutTrustingPartialJson() {
        registered();
        String content="{\"type\":\"BLOCKED\",\"payload\":{}}";
        when(client.generate(anyString(),anyString()))
                .thenReturn(new LlmResult(content,null,null,null,1,LlmResult.FinishReason.LENGTH))
                .thenReturn(new LlmResult(content,null,null,null,1,LlmResult.FinishReason.FILTERED));
        assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,
                ()->gateway.invoke("common.analyze","run",1,Map.of(),Set.of())).getErrorCode());
        verify(guard,never()).validateResponse(anyString(),anyMap(),any(),anySet());
        verify(client,times(2)).generate(anyString(),anyString());
    }

    @Test
    @DisplayName("서버 교정 안내만 PREPARE 시스템 프롬프트에 붙이고 wire payload는 변경하지 않는다")
    void planCorrectionUsesOnlyTrustedHint() {
        when(registry.loadForInspection("dooji.prepare")).thenReturn(
                new V5PromptRegistry.PromptEntry("dooji.prepare","system","request","response"));
        when(client.generate(anyString(),anyString()))
                .thenReturn(new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}",null,null,null,1));
        var request=new V5RequestAssembler.Request("dooji.prepare","run",1,Map.of(),Set.of());
        gateway.invoke(request);
        gateway.invoke(request.forPlanCorrection(V5WireGuard.PlanRejected.Reason.EVIDENCE));
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(2)).generate(system.capture(),user.capture());
        assertEquals("system",system.getAllValues().getFirst());
        assertTrue(system.getAllValues().getLast().startsWith("system"+V5ModelGateway.PLAN_CORRECTION));
        assertTrue(system.getAllValues().getLast().contains("선택한 동일 options 항목의 evidence_ids를 빠짐없이 그대로 복사한다"));
        assertTrue(V5ModelGateway.PLAN_CORRECTION.contains("QUESTION"));
        assertTrue(V5ModelGateway.PLAN_CORRECTION.contains("견적 또는 대출이 존재한다는 사실만으로 질문하지 마라"));
        var original=schema.readObject(user.getAllValues().getFirst());
        var corrected=schema.readObject(user.getAllValues().getLast());
        original.remove("request_id");
        corrected.remove("request_id");
        assertEquals(original,corrected);
        assertThrows(IllegalArgumentException.class,()->new V5RequestAssembler.Request(
                "common.analyze","run",1,Map.of(),Set.of()).forPlanCorrection());
    }

    @Test
    @DisplayName("PREPARE wire 계약 오류는 더 명확한 스키마 교정으로 한 번 더 재시도한다")
    void prepareContractFailureGetsSpecificHintAndExtraAttempt() {
        when(registry.loadForInspection("wibee.prepare")).thenReturn(
                new V5PromptRegistry.PromptEntry("wibee.prepare","system","request","response"));
        when(client.generate(anyString(),anyString())).thenReturn(
                new LlmResult("{\"type\":\"PLAN\",\"payload\":{}}",null,null,null,1));
        org.mockito.Mockito.doThrow(new BusinessException(ErrorCode.INVALID_INPUT))
                .when(guard).validateResponse(eq("prepare"),anyMap(),any(),anySet());
        assertThrows(BusinessException.class,()->gateway.invoke(
                new V5RequestAssembler.Request("wibee.prepare","run",1,Map.of(),Set.of())));
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(3)).generate(system.capture(),anyString());
        assertTrue(system.getAllValues().getLast().contains("PLAN payload는 items,premises,benefit,tradeoff,evidence_ids만 포함한다"));
        assertTrue(system.getAllValues().getLast().contains("category 허용값은 LIVING_RESERVE"));
    }

    @Test
    @DisplayName("CALC 오류는 계산 재개 경계에서 교정하며 공급자 재시도를 소모하지 않는다")
    void parsedCalculationIsPassedToContinuation() {
        registered();
        when(client.generate(eq("system"), anyString()))
                .thenReturn(new LlmResult("{\"type\":\"CALC\",\"payload\":{}}", null, null, null, 1));
        var result = gateway.invoke("common.analyze", "run", 1, Map.of(), Set.of());
        assertEquals("CALC", result.response().get("type"));
        verify(guard, never()).validateResponse(eq("analyze"), anyMap(), isNull(), anySet());
        verify(client, times(1)).generate(eq("system"), anyString());
    }

    @Test
    @DisplayName("응답 검증 및 공급자 오류 후 작업권을 잃으면 두 번째 공급자 전송 금지")
    void checksLeaseBeforeEveryAttempt() {
        registered();
        var request = new V5RequestAssembler.Request("common.analyze","run",1,Map.of(),Set.of());
        for (boolean providerFailure : java.util.List.of(false,true)) {
            reset(client);
            if (providerFailure) {
                when(client.generate(anyString(),anyString()))
                        .thenThrow(new BusinessException(ErrorCode.AI_CALL_FAILED));
            } else {
                when(client.generate(anyString(),anyString()))
                        .thenReturn(new LlmResult("not-json",null,null,null,1));
            }
            var checks = new java.util.concurrent.atomic.AtomicInteger();
            var lost = new IllegalStateException("작업권 상실");
            assertSame(lost,assertThrows(IllegalStateException.class,()->gateway.invoke(request,()->{
                if (checks.incrementAndGet() == 2) throw lost;
            })));
            assertEquals(2,checks.get());
            verify(client,times(1)).generate(anyString(),anyString());
        }
    }

    @Test
    @DisplayName("JSON 문법 오류와 다른 비정상 종료는 안전하게 분류하며 실패한 원문을 교정 프롬프트에 반사하지 않는다")
    void correctsMalformedJsonWithoutEchoingRejectedText() {
        registered();
        String privateResponse="not-json-synthetic-private-response";
        when(client.generate(anyString(),anyString()))
                .thenReturn(new LlmResult(privateResponse,12,3,15,1,LlmResult.FinishReason.STOP))
                .thenReturn(new LlmResult("{}",12,0,12,1,LlmResult.FinishReason.OTHER));
        assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->gateway.invoke(
                "common.analyze","run",1,Map.of(),Set.of())).getErrorCode());
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(2)).generate(system.capture(),user.capture());
        assertEquals("system",system.getAllValues().getFirst());
        assertTrue(system.getAllValues().getLast().contains("JSON 문법과 문자열 이스케이프"));
        assertFalse(system.getAllValues().getLast().contains(privateResponse));
        assertEquals(user.getAllValues().getFirst(),user.getAllValues().getLast());
        verify(guard,never()).validateResponse(anyString(),anyMap(),any(),anySet());
    }

    @Test
    @DisplayName("명시적 필터/거부 종료는 부분 JSON을 수락하거나 재전송하지 않는다")
    void filteredAndRefusedNeverRetry() {
        registered();
        for(var finish:java.util.List.of(LlmResult.FinishReason.FILTERED,LlmResult.FinishReason.REFUSED)) {
            reset(client);
            when(client.generate(anyString(),anyString()))
                    .thenReturn(new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}",12,0,12,1,finish));
            assertEquals(ErrorCode.AI_CALL_FAILED,assertThrows(BusinessException.class,()->gateway.invoke(
                    "common.analyze","run",1,Map.of(),Set.of())).getErrorCode());
            verify(client,times(1)).generate(anyString(),anyString());
        }
        verify(guard,never()).validateResponse(anyString(),anyMap(),any(),anySet());
    }

    @Test
    @DisplayName("OPEN 필터/거부는 재요청하지 않고 검산 후보용 서버 대체 경로로만 분류한다")
    void filteredAndRefusedOpeningCanUseGroundedFallback() {
        for(var finish:java.util.List.of(LlmResult.FinishReason.FILTERED,LlmResult.FinishReason.REFUSED)) {
            reset(client);
            when(registry.loadForInspection("wibee.open")).thenReturn(
                    new V5PromptRegistry.PromptEntry("wibee.open", "system", "request", "response"));
            when(client.generate(anyString(),anyString()))
                    .thenReturn(new LlmResult("{}",12,0,12,1,finish));
            assertThrows(V5ModelGateway.OpenResponseUnavailable.class,()->gateway.invoke(
                    "wibee.open","run",1,Map.of("public_evidence",java.util.List.of()),Set.of()));
            verify(client,times(1)).generate(anyString(),anyString());
        }
    }

    @Test
    @DisplayName("OPEN 빈 응답 재시도 소진·실호출 예산 소진은 서버 대체 경로로 분류한다")
    void emptyResponseAndCallBudgetExhaustionOpeningUseFallback() {
        when(registry.loadForInspection("wibee.open")).thenReturn(
                new V5PromptRegistry.PromptEntry("wibee.open", "system", "request", "response"));
        var request=new V5RequestAssembler.Request("wibee.open","run",1L,
                Map.of("public_evidence",java.util.List.of(),"candidate_explanation_facts",
                        Map.of("plan_ref","plan-1","facts",java.util.List.of())),Set.of());
        when(client.generate(anyString(),anyString())).thenThrow(new BusinessException(ErrorCode.AI_EMPTY_RESPONSE));
        assertThrows(V5ModelGateway.OpenResponseUnavailable.class,()->gateway.invoke(request));
        verify(client,times(3)).generate(anyString(),anyString());

        reset(client);
        when(client.generate(anyString(),anyString())).thenThrow(new BusinessException(ErrorCode.AI_BUDGET_EXHAUSTED));
        assertThrows(V5ModelGateway.OpenResponseUnavailable.class,()->gateway.invoke(request));
        verify(client,times(1)).generate(anyString(),anyString());
    }

    @Test
    @DisplayName("OPEN 공개 문구 검토 장애 재시도 소진은 검산 사실 대체 경로로 분류한다")
    void publicReviewTransportExhaustionOpeningUsesFallback() {
        when(registry.loadForInspection("pudding.open")).thenReturn(
                new V5PromptRegistry.PromptEntry("pudding.open","system","request","response"));
        var card=V5ReservationProjection.row("candidateId","candidate-1","totalNewAllocationKrw",1000L,"lines",java.util.List.of(
                V5ReservationProjection.row("category","LIVING","amountKrw",1000L,"timing","KEEP","certainty","CONFIRMED","effects",java.util.List.of())));
        var payload=V5ReservationProjection.row("speaker","pudding","public_cards",java.util.List.of(
                V5ReservationProjection.row("role","pudding","plan_ref","candidate-1")),"public_evidence",java.util.List.of(),
                "candidate_explanation_facts",AnalysisCandidateExplanation.catalog(card));
        var request=new V5RequestAssembler.Request("pudding.open","run",1L,payload,Set.of());
        var valid=AnalysisCandidateExplanationTest.syntheticOpening(request);
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0);
            if(system.contains("SERVER PUBLIC TEXT REVIEW"))
                throw new com.won.payday.ai.client.LlmProviderException(503,false);
            return new LlmResult(schema.writeJson(valid),null,null,null,1);
        });

        assertThrows(V5ModelGateway.OpenResponseUnavailable.class,()->gateway.invoke(request));
        verify(client,times(1)).generate(argThat(s->!s.contains("SERVER PUBLIC TEXT REVIEW")),anyString());
        verify(client,times(2)).generate(argThat(s->s.contains("SERVER PUBLIC TEXT REVIEW")),anyString());

        reset(client);
        when(client.generate(anyString(),anyString())).thenAnswer(inv->{
            String system=inv.getArgument(0);
            if(system.contains("SERVER PUBLIC TEXT REVIEW"))
                throw new BusinessException(ErrorCode.AI_BUDGET_EXHAUSTED);
            return new LlmResult(schema.writeJson(valid),null,null,null,1);
        });
        assertThrows(V5ModelGateway.OpenResponseUnavailable.class,()->gateway.invoke(request));
        verify(client,times(1)).generate(argThat(s->!s.contains("SERVER PUBLIC TEXT REVIEW")),anyString());
        verify(client,times(1)).generate(argThat(s->s.contains("SERVER PUBLIC TEXT REVIEW")),anyString());
    }

    @Test
    @DisplayName("빈 응답은 안전 안내를 붙여 재요청하고 정상 종료의 사용량 0은 단독 거절 조건이 아니다")
    void retriesEmptyResponseWithoutRejectingValidZeroReportedUsage() {
        registered();
        when(client.generate(anyString(),anyString()))
                .thenThrow(new BusinessException(ErrorCode.AI_EMPTY_RESPONSE))
                .thenReturn(new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}",12,0,12,1,LlmResult.FinishReason.STOP));
        assertEquals("BLOCKED",gateway.invoke("common.analyze","run",1,Map.of(),Set.of()).response().get("type"));
        var system=org.mockito.ArgumentCaptor.forClass(String.class);
        var user=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client,times(2)).generate(system.capture(),user.capture());
        assertTrue(system.getAllValues().getLast().contains("불필요한 설명 없이"));
        assertEquals(user.getAllValues().getFirst(),user.getAllValues().getLast());
    }

    @Test
    @DisplayName("중복 JSON 키를 거절하고 최대 두 번 호출 후 중단한다")
    void rejectsDuplicateJsonAndStopsAfterTwoAttempts() {
        registered();
        when(client.generate(anyString(), anyString()))
                .thenReturn(new LlmResult("{\"type\":1,\"type\":2}", null, null, null, 1));
        assertThrows(BusinessException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verify(client, times(2)).generate(anyString(), anyString());
    }
    @Test
    @DisplayName("A01/A02 독립 입력의 잘못된 JSON·필수 필드 누락은 제한 재시도 후 거절한다")
    void malformedIndependentInputsFailClosed() throws Exception {
        var inputs = schema.readObject(new org.springframework.core.io.ClassPathResource(
                "fixtures/verification/v1/case-inputs.json")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        var expected = schema.readObject(new org.springframework.core.io.ClassPathResource(
                "fixtures/verification/v1/expected-results.json")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        for (String id:java.util.List.of("A01","A02")) {
            var input = ((java.util.List<?>)inputs.get("cases")).stream().map(v->(Map<?,?>)v)
                    .filter(v->id.equals(v.get("id"))).findFirst().orElseThrow();
            var expectation = ((java.util.List<?>)expected.get("cases")).stream().map(v->(Map<?,?>)v)
                    .filter(v->id.equals(v.get("id"))).findFirst().orElseThrow();
            assertEquals(Boolean.TRUE,((Map<?,?>)expectation.get("expected")).get("reject"),id);
            String raw = (String)((Map<?,?>)input.get("inputs")).get("rawResponse");
            registered();
            when(client.generate(anyString(),anyString())).thenReturn(new LlmResult(raw,null,null,null,1));
            doAnswer(inv->{
                schema.validate("wire-analyze-response",inv.getArgument(1));
                return null;
            }).when(guard).validateResponse(eq("analyze"),anyMap(),isNull(),anySet());
            clearInvocations(client);
            var failure=assertThrows(BusinessException.class,()->gateway.invoke(
                    "common.analyze","run",1,Map.of(),Set.of()),id);
            assertEquals(ErrorCode.AI_CALL_FAILED,failure.getErrorCode(),id);
            verify(client,times(2)).generate(anyString(),anyString());
        }
    }

    @Test
    @DisplayName("공급자 호출 입력 오류는 재시도하지 않는다")
    void providerInputErrorIsNotRetried() {
        registered();
        when(client.generate(anyString(), anyString()))
                .thenThrow(new BusinessException(ErrorCode.INVALID_INPUT, "AI 입력이 비어 있습니다."));
        assertThrows(IllegalStateException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verify(client, times(1)).generate(anyString(), anyString());
    }
}
