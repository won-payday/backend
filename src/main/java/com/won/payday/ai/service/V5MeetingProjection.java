package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5ContractGuard;
import com.won.payday.ai.contract.V5WireGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5RequestAssembler.object;

/** 서버 고정안으로부터 공개 카드만 생성한다. 개인 답변 및 후보 원문은 전달하지 않는다. */
@Component
@RequiredArgsConstructor
public class V5MeetingProjection {
    private final V5ContractGuard contract;
    private final V5WireGuard guard;
    private final V5RequestAssembler assembler;
    public V5RequestAssembler.Request next(V5RequestAssembler.Scope scope,
            List<Map<String,Object>> validated,List<String> seats,List<Map<String,Object>> publicHistory,
            List<Map<String,Object>> publicEvidence) {
        validateCandidates(scope,validated);
        require(seats.equals(AnalysisWorkflow.SEATS),"고정 좌석 오류");
        require(publicHistory.size()<AnalysisWorkflow.OPENING_COUNT,"첫 발표 완료");
        Set<String> evidence=new HashSet<>();
        for(var e:publicEvidence) require(evidence.add((String)e.get("evidence_id")),"공개 근거 중복");
        List<Map<String,Object>> cards=new ArrayList<>();
        for(var result:validated) {
            var c=object(result.get("candidate"));
            var items=new ArrayList<Map<String,Object>>();
            for(Object raw:(List<?>)c.get("items")) {
                var i=object(raw);
                items.add(row("label",i.get("purpose"),"amount_krw",i.get("new_allocation_krw"),
                        "execution_day",i.get("execution_day")));
            }
            // 자유 텍스트는 private 답변을 재서술할 수 있어 카드에는 넣지 않는다.
            var ids=((List<?>)c.get("evidence_refs")).stream().filter(evidence::contains).toList();
            cards.add(row("plan_ref",c.get("plan_id"),"version",scope.dataVersion(),"role",c.get("agent_type"),
                    "total_new_allocation_krw",c.get("total_new_allocation_krw"),"items",items,
                    "advantages",List.of(),"downsides",List.of(),"conditions",List.of(),"public_evidence_ids",ids));
        }
        for(int i=0;i<Math.min(3,publicHistory.size());i++)
            require(seats.get(i).equals(publicHistory.get(i).get("speaker")),"고정 좌석 불일치");
        int turn=publicHistory.size()+1;
        String speaker=seats.get(turn-1);
        return assembler.checked(speaker+".open",scope,row("speaker",speaker,"addressed_to",null,
                "turn_no",turn,"referenced_speech",null,"public_cards",cards,
                "public_evidence",publicEvidence,"public_history",publicHistory),evidence);
    }

    void validateCandidates(V5RequestAssembler.Scope scope,List<Map<String,Object>> validated) {
        contract.validateMeetingGate(validated,scope.runId().toString(),scope.dataVersion());
    }

    /** 형식 확인 후 별도의 공개 의미 검증을 통과한 발언만 서버 ID로 고정한다. */
    public Map<String,Object> freeze(V5RequestAssembler.Request request,V5ModelGateway.WireResult result,
                                    boolean publicMeaningVerified) {
        require(publicMeaningVerified,"공개 발언 의미 검증 미완료");
        require(request.key().equals(result.role()+"."+result.stage()),"발언 단계 불일치");
        return freezeResponse(request,result.stage(),result.response());
    }

    /** 서버 검산 논점의 결정적 발언. 실제 모델 응답 객체를 만들지 않는다. */
    Map<String,Object> freezeServerOpinion(V5RequestAssembler.Request request,Map<String,Object> response) {
        String stage = request.key().split("\\.")[1];
        require(Set.of("challenge","reply").contains(stage),"서버 의견 단계 오류");
        return freezeResponse(request,stage,response);
    }

    private Map<String,Object> freezeResponse(V5RequestAssembler.Request request,String stage,Map<String,Object> response) {
        var p=request.payload();
        Object reference=p.get("referenced_speech") instanceof Map<?,?> s?s.get("speech_id"):null;
        guard.validateResponse(stage,response,reference,request.evidenceIds());
        return row("speech_id",UUID.randomUUID().toString(),"turn_no",p.get("turn_no"),
                "speaker",p.get("speaker"),"stage",stage,"text",response.get("text"),
                "responds_to",response.get("responds_to"),"evidence_ids",response.get("evidence_ids"));
    }
}
