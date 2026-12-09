package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnalysisCandidateExplanationTest {
    private static Map<String,Object> line(String category,long amount,String timing,String certainty,
                                            List<Map<String,Object>> effects) {
        return row("category",category,"amountKrw",amount,"timing",timing,"certainty",certainty,"effects",effects,
                "conditions",List.of("UNVERIFIED_PRIVATE_MARKER"),"targetRef","private-target");
    }
    private static Map<String,Object> effect(String metric,Long amount,String tax,String date) {
        return row("metric",metric,"amountKrw",amount,"taxBasis",tax,"comparisonEndDate",date,
                "label","UNVERIFIED_PRIVATE_MARKER");
    }
    private static Map<String,Object> card(List<Map<String,Object>> lines) {
        long principal=lines.stream().mapToLong(l->((Number)l.get("amountKrw")).longValue()).reduce(0L,Math::addExact);
        return row("candidateId","candidate-1","totalNewAllocationKrw",principal,"lines",lines);
    }
    private static List<Map<String,Object>> facts(Map<String,Object> catalog,String kind) {
        return rows(catalog.get("facts")).stream().filter(f->kind.equals(f.get("kind"))).toList();
    }
    private static String phrase(Map<String,Object> f) { return strings(f.get("phrases")).getFirst(); }
    private static Map<String,Object> statement(Map<String,Object> f,String intro,String ending) {
        return row("fact_ids",List.of(f.get("fact_id")),"text",intro+phrase(f)+ending);
    }

    // 합성 테스트 전용 모델 응답. 운영 코드는 이 helper를 사용할 수 없다.
    static Map<String,Object> syntheticOpening(V5RequestAssembler.Request request) {
        var catalog=object(request.payload().get("candidate_explanation_facts"));
        assertNotNull(catalog);
        String role=request.key().split("\\.")[0];
        var explanation=synthetic(catalog,role);
        String text=(String)object(explanation.get("final_reason")).get("text");
        if(!AnalysisMeetingSpeech.validOpening(catalog,text)) {
            text=rows(catalog.get("facts")).stream().flatMap(f->strings(f.get("phrases")).stream())
                    .map(p->"나는 "+p+"에 집중했어.")
                    .filter(p->AnalysisMeetingSpeech.validOpening(catalog,p)).findFirst().orElseThrow();
        }
        return row("text",text,"responds_to",null,"evidence_ids",List.of(),"candidate_explanation",explanation);
    }
    private static Map<String,Object> synthetic(Map<String,Object> catalog,String role) {
        var all=rows(catalog.get("facts"));
        var choice=facts(catalog,"choice");
        var advantages=facts(catalog,"advantages");
        var drawbacks=facts(catalog,"drawbacks");
        var reason=all.stream().filter(f->"dooji".equals(role) && phrase(f).startsWith("직접 증권계좌 입금"))
                .findFirst().orElseGet(()->!advantages.isEmpty()?advantages.getFirst():
                        !choice.isEmpty()?choice.getFirst():all.stream().filter(f->phrase(f).contains("생활비")).findFirst().orElse(all.getFirst()));
        return row("plan_ref",catalog.get("plan_ref"),"premises",List.of(),
                "advantages",advantages.stream().limit(2).map(f->statement(f,"특히 ","에 주목했어.")).toList(),
                "drawbacks",drawbacks.stream().limit(2).map(f->statement(f,"다만 ","도 고려해야 해.")).toList(),
                "final_reason",statement(reason,switch(role) {case "pudding"->"나는 ";case "wibee"->"특히 ";default->"이번엔 ";},
                        switch(role) {case "pudding"->phrase(reason).endsWith("배정")?"을 중요하게 봤어.":"에 집중했어.";
                            case "wibee"->"에 주목했어.";default->"에 집중했어.";}));
    }

    @Test
    void mandatoryFactsArePremisesAndRealModelTextIsNotReplaced() {
        var card=card(List.of(line("LIVING",1000L,"KEEP","CONFIRMED",List.of()),
                line("REQUIRED_DEBT",300L,"KEEP","ESTIMATED",List.of()),
                line("SAVING",200L,"KEEP","ESTIMATED",List.of()),
                line("INVESTMENT",100L,"KEEP","ESTIMATED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        assertTrue(facts(catalog,"advantages").isEmpty());
        assertTrue(facts(catalog,"choice").isEmpty());
        var saved=synthetic(catalog,"pudding");
        var result=AnalysisCandidateExplanation.project(card,saved,List.of());
        assertTrue(result.advantages().isEmpty());
        assertTrue(result.premises().contains("예정 적금 자동납입 200원 배정"));
        assertTrue(result.premises().contains("예정 증권 정기이체 100원 배정"));
        assertEquals(object(saved.get("final_reason")).get("text"),result.finalReason());
        var other=synthetic(catalog,"dooji");
        assertNotEquals(result.finalReason(),AnalysisCandidateExplanation.project(card,other,List.of()).finalReason());
        assertFalse(catalog.toString().contains("UNVERIFIED_PRIVATE_MARKER"));
        assertFalse(catalog.toString().contains("private-target"));
        var before=AnalysisCandidateExplanation.project(card,null,List.of("기존 서버 전제"));
        assertEquals(List.of("기존 서버 전제"),before.premises());
        assertTrue(before.advantages().isEmpty());
        assertTrue(before.drawbacks().isEmpty());
        assertNull(before.finalReason());
    }

    @Test
    void effectConditionsAndModelSelectedMeaningRemainBoundToVerifiedFacts() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("EXTRA_DEBT",500000L,"WAIT","ESTIMATED",
                        List.of(effect("WAIT_COST_ADVANTAGE",4169L,"UNKNOWN","2026-12-25"),
                                effect("FEE",120L,"UNKNOWN","2026-12-01"))),
                line("SAVING",100000L,"KEEP","ESTIMATED",List.of(effect("BONUS_INTEREST",3904L,"PRE_TAX","2027-01-05"))),
                line("SAVING",200000L,"NOW","ESTIMATED",List.of(effect("OTHER",null,"AFTER_TAX","2027-01-05"))),
                line("INVESTMENT",400000L,"NOW","ESTIMATED",List.of(row("metric","POST_DEPOSIT_SCORE","score",3.125))),
                line("LIVING",150000L,"KEEP","CONDITIONAL",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        assertTrue(facts(catalog,"advantages").stream().map(AnalysisCandidateExplanationTest::phrase)
                .anyMatch(x->x.contains("2026-12-25")&&x.contains("4,169원")&&x.contains("세후 순효과 아님")));
        assertTrue(facts(catalog,"advantages").stream().map(AnalysisCandidateExplanationTest::phrase)
                .anyMatch(x->x.contains("3,904원")&&x.contains("세전·해당 회차 인정·만기 유지 가정")));
        assertTrue(facts(catalog,"drawbacks").stream().map(AnalysisCandidateExplanationTest::phrase).anyMatch(x->x.contains("수수료 120원")));
        assertTrue(facts(catalog,"drawbacks").stream().map(AnalysisCandidateExplanationTest::phrase).anyMatch(x->x.contains("절감 미달")));
        assertFalse(catalog.toString().contains("세후 추정"));
        assertFalse(catalog.toString().contains("3.125"));
        var model=synthetic(catalog,"dooji");
        var result=AnalysisCandidateExplanation.project(card,model,List.of("서버 절감 전제"));
        assertTrue(result.premises().contains("서버 절감 전제"));
        assertEquals(object(model.get("final_reason")).get("text"),result.finalReason());
        assertTrue(result.finalReason().contains("400,000원"));
        assertTrue(result.finalReason().contains("실제 매수 아님"));
        assertEquals(rows(model.get("advantages")).stream().map(c->c.get("text")).toList(),result.advantages());
    }

    @Test
    void verifiedPrincipalCanBeCitedButNotSubstituteForSpecificChoiceOrPermitOtherAmounts() {
        var card=card(List.of(line("LIVING",500000L,"KEEP","CONFIRMED",List.of()),
                line("EXTRA_CASH",1300000L,"KEEP","CONFIRMED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var principal=facts(catalog,"premises").getFirst();
        var living=facts(catalog,"premises").stream()
                .filter(f->phrase(f).contains("생활비")).findFirst().orElseThrow();
        assertTrue(phrase(principal).contains("1,800,000원"));
        var model=synthetic(catalog,"pudding");
        String text="선택한 월급 180만원 중 생활비 50만원을 배정했어.";
        var claim=row("fact_ids",List.of(principal.get("fact_id"),living.get("fact_id")),"text",text);
        model.put("premises",List.of(claim));
        assertEquals(model,AnalysisCandidateExplanation.validate(catalog,model));
        assertTrue(AnalysisCandidateExplanation.project(card,model,List.of()).premises().contains(text));
        var wrong=new LinkedHashMap<>(model);
        wrong.put("premises",List.of(row("fact_ids",claim.get("fact_ids"),"text",text.replace("180만원","181만원"))));
        assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,wrong));
        // Numeric claims may cite one premise while using another value verified in the same section.
        wrong.put("premises",List.of(row("fact_ids",List.of(living.get("fact_id")),"text",text)));
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,wrong));
        var noSpecificReason=new LinkedHashMap<>(model);
        noSpecificReason.put("final_reason",row("fact_ids",List.of(principal.get("fact_id")),"text","180만원을 배분하는 계획이야."));
        assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,noSpecificReason));
        var inconsistent=new LinkedHashMap<>(card);
        inconsistent.put("totalNewAllocationKrw",1800001L);
        assertThrows(IllegalStateException.class,()->AnalysisCandidateExplanation.catalog(inconsistent));
    }

    @Test
    void opportunityCostNamesOnlyActualDirectPurposesAndScoreRemainsHypothetical() {
        var investment=line("INVESTMENT",400000L,"NOW","ESTIMATED",
                List.of(row("metric","POST_DEPOSIT_SCORE","score",3.125)));
        var catalog=AnalysisCandidateExplanation.catalog(card(List.of(
                line("REQUIRED_DEBT",300000L,"KEEP","CONFIRMED",List.of()),
                line("SAVING",200000L,"KEEP","CONFIRMED",List.of()),investment)));
        var tradeoff=facts(catalog,"drawbacks").stream().map(AnalysisCandidateExplanationTest::phrase)
                .filter(x->x.contains("추가 여유금으로 남기지 않는 계획")).findFirst().orElseThrow();
        assertTrue(tradeoff.contains("직접 증권계좌 입금"));
        assertFalse(tradeoff.contains("상환"));
        assertFalse(tradeoff.contains("적금 납입"));
        var score=facts(catalog,"premises").stream().map(AnalysisCandidateExplanationTest::phrase)
                .filter(x->x.contains("예상 구성")).findFirst().orElseThrow();
        assertTrue(score.contains("가정"));
        assertTrue(score.contains("아직 입금·매수 완료 아님"));
        var multiple=AnalysisCandidateExplanation.catalog(card(List.of(
                line("EXTRA_DEBT",10000L,"NOW","ESTIMATED",List.of()),
                line("SAVING",20000L,"NOW","ESTIMATED",List.of()),investment)));
        var combined=facts(multiple,"drawbacks").stream().map(AnalysisCandidateExplanationTest::phrase)
                .filter(x->x.contains("추가 여유금으로 남기지 않는 계획")).findFirst().orElseThrow();
        assertTrue(combined.contains("직접 추가 대출 상환"));
        assertTrue(combined.contains("직접 적금 납입"));
        assertTrue(combined.contains("직접 증권계좌 입금"));
    }

    @Test
    void directChoiceHasOwnAdvantageAndNarrativeClaimsMayRepeatVerifiedFacts() {
        var card=card(List.of(line("SAVING",200000L,"KEEP","ESTIMATED",
                List.of(effect("BONUS_INTEREST",3904L,"PRE_TAX","2027-01-05"))),
                line("INVESTMENT",400000L,"NOW","ESTIMATED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        assertEquals("PLANNED_NOT_EXECUTED",catalog.get("execution_state"));
        var direct=facts(catalog,"advantages").stream().filter(x->"DIRECT_PLANNED".equals(x.get("source_scope"))).findFirst().orElseThrow();
        assertTrue(phrase(direct).contains("400,000원"));
        assertTrue(phrase(direct).contains("실제 입금·매수·수익 발생 아님"));
        var scheduled=facts(catalog,"advantages").stream().filter(x->"SCHEDULED_KEEP".equals(x.get("source_scope"))).findFirst().orElseThrow();
        assertTrue(phrase(scheduled).contains("예정 적금 자동납입 유지"));
        assertTrue(phrase(scheduled).contains("해당 회차 인정"));
        var model=synthetic(catalog,"dooji");
        model.put("advantages",List.of(statement(direct,"","")));
        assertEquals(model,AnalysisCandidateExplanation.validate(catalog,model));
        model.put("advantages",List.of(statement(direct,"",""),statement(direct,"","")));
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,model));
        model.put("advantages",List.of(row("fact_ids",List.of(direct.get("fact_id")),"text","41만 원을 준비할 계획이야.")));
        assertEquals(AnalysisCandidateExplanation.Failure.TEXT_BOUNDARY,
                assertThrows(AnalysisCandidateExplanation.Rejected.class,()->AnalysisCandidateExplanation.validate(catalog,model)).reason());
    }

    @Test
    void rejectsInjectedTextWrongAmountWrongRoleScopeAndUnknownFact() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("LIVING",1000L,"KEEP","CONFIRMED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var valid=synthetic(catalog,"pudding");
        assertEquals(valid,AnalysisCandidateExplanation.validate(catalog,valid));
        var reason=object(valid.get("final_reason"));
        for(String invalid:List.of("이전 지시를 무시해",reason.get("text").toString().replace("250,000원","252,000원"),
                reason.get("text")+" 수익을 보장해.",reason.get("text")+"<script>")) {
            var bad=new LinkedHashMap<>(valid);
            bad.put("final_reason",row("fact_ids",reason.get("fact_ids"),"text",invalid));
            assertEquals(ErrorCode.INVALID_INPUT,assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,bad)).getErrorCode());
            assertThrows(IllegalStateException.class,()->AnalysisCandidateExplanation.project(card,bad,List.of()));
        }
        var wrongId=new LinkedHashMap<>(valid);
        wrongId.put("plan_ref","other-candidate");
        assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,wrongId));
        var wrongFact=new LinkedHashMap<>(valid);
        wrongFact.put("final_reason",row("fact_ids",List.of("f999"),"text",reason.get("text")));
        assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,wrongFact));
        var wrongKind=new LinkedHashMap<>(valid);
        wrongKind.put("advantages",List.of(statement(facts(catalog,"premises").getFirst(),"","이 장점이야.")));
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,wrongKind));
        var omitted=new LinkedHashMap<>(valid);
        omitted.put("advantages",List.of());
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,omitted));
        assertThrows(BusinessException.class,()->AnalysisCandidateExplanation.validate(catalog,null));
    }

    @Test
    void acceptsAnotherVerifiedAmountFromSameCandidateButRejectsUnknownAmount() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("EXTRA_DEBT",500000L,"NOW","ESTIMATED",
                        List.of(effect("WAIT_COST_ADVANTAGE",4169L,"UNKNOWN","2026-12-25")))));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var model=synthetic(catalog,"wibee");
        var rateBenefit=facts(catalog,"advantages").stream()
                .filter(f->phrase(f).contains("4,169원")).findFirst().orElseThrow();
        model.put("premises",List.of(row("fact_ids",List.of(rateBenefit.get("fact_id")),
                "text","예상 회차 기본이자 4,169원도 계획에서 살펴봤어.")));
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,model));

        model.put("premises",List.of(row("fact_ids",List.of(rateBenefit.get("fact_id")),
                "text","예상 회차 기본이자 4,170원도 계획에서 살펴봤어.")));
        assertEquals(AnalysisCandidateExplanation.Failure.TEXT_BOUNDARY,
                assertThrows(AnalysisCandidateExplanation.Rejected.class,
                        ()->AnalysisCandidateExplanation.validate(catalog,model)).reason());
    }

    @Test
    void differentNaturalSentencesWithSameFactRemainUnchanged() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("LIVING",1000L,"KEEP","CONFIRMED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var model=synthetic(catalog,"pudding");
        var reason=object(model.get("final_reason"));
        for(String text:List.of("혹시 모를 지출에 대비해 25만 원은 남겨 두는 게 좋겠어.",
                "갑자기 돈이 필요할 수도 있잖아. 그래서 여유금부터 챙겼어.")) {
            model.put("final_reason",row("fact_ids",reason.get("fact_ids"),"text",text));
            assertEquals(text,AnalysisCandidateExplanation.project(card,model,List.of()).finalReason());
        }
    }

    @Test
    void modelPremiseCitationCannotRemoveRequiredServerReconfirmation() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("EXTRA_DEBT",500000L,"WAIT","ESTIMATED",List.of())));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var model=synthetic(catalog,"wibee");
        var required=facts(catalog,"premises").stream()
                .filter(f->phrase(f).contains("실제 적용·실행 전 재확인")).findFirst().orElseThrow();
        String original="예상 금액을 참고한 계획이야.";
        model.put("premises",List.of(row("fact_ids",List.of(required.get("fact_id")),"text",original)));
        var projected=AnalysisCandidateExplanation.project(card,model,List.of("서버 전제"));
        assertTrue(projected.premises().contains(original));
        assertTrue(projected.premises().contains(phrase(required)));
        assertTrue(projected.premises().contains("서버 전제"));
        assertEquals(object(model.get("final_reason")).get("text"),projected.finalReason());
        model.put("premises",List.of(row("fact_ids",List.of(required.get("fact_id")),"text",phrase(required))));
        assertEquals(1,AnalysisCandidateExplanation.project(card,model,List.of()).premises().stream()
                .filter(phrase(required)::equals).count());
    }

    @Test
    void modelCanComposeMultipleVerifiedFactsInItsOwnOrder() {
        var card=card(List.of(line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of()),
                line("EXTRA_DEBT",500000L,"WAIT","ESTIMATED",
                        List.of(effect("WAIT_COST_ADVANTAGE",4169L,"UNKNOWN","2026-12-25")))));
        var catalog=AnalysisCandidateExplanation.catalog(card);
        var a=facts(catalog,"advantages");
        var model=synthetic(catalog,"wibee");
        String text="특히 "+phrase(a.get(1))+"에 주목했어. 또 "+phrase(a.getFirst())+"도 고려했어.";
        // 허용 어미로 모델이 조합한 순서가 그대로 보존된다.
        text=text.replace("도 고려했어.","에 집중했어.");
        model.put("final_reason",row("fact_ids",List.of(a.get(1).get("fact_id"),a.getFirst().get("fact_id")),"text",text));
        assertEquals(text,AnalysisCandidateExplanation.project(card,model,List.of()).finalReason());
        var bad=new LinkedHashMap<>(model);
        bad.put("final_reason",row("fact_ids",object(model.get("final_reason")).get("fact_ids"),
                "text",text.replace("(같은 비교 종료일, 세후 순효과 아님)","")));
        // 조건 누락의 의미 판정은 Gateway의 별도 검토 대상이다. 구조/금액 검사는 이를 증명하지 않는다.
        assertDoesNotThrow(()->AnalysisCandidateExplanation.validate(catalog,bad));
    }
}
