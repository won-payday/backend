package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard.AllowedOptionRange;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 학생 체험용 결정론적 제안. 금융 정답/계좌/날짜를 상수로 복제하지 않는다.
 * 기존 AnalysisWorkflow의 실제 검산, 효과 연결, 공개 카드, 작업권 및 저장을 그대로 사용한다.
 * 실모델, 공급자 등록표 및 모델 예산과 별개이며 허용되지 않은 단계는 중단한다.
 */
final class StudentFixedAnalysis {
    private StudentFixedAnalysis() {}

    static V5ModelGateway.WireResult respond(AnalysisWorkflow.Prepared input, V5RequestAssembler.Request request) {
        if (!input.scope().runId().toString().equals(request.runId())
                || input.scope().dataVersion() != request.dataVersion())
            throw new BusinessException(ErrorCode.STALE_VERSION);
        String[] key = request.key().split("\\.");
        if (key.length != 2) throw denied();
        String role = key[0], stage = key[1];
        Map<String,Object> response;
        if ("common.analyze".equals(request.key())) {
            response = row("type","FACT_PACK","payload",request.payload().get("server_fact_pack"));
        } else if (AnalysisWorkflow.SEATS.contains(role) && "prepare".equals(stage)) {
            response = plan(input, role);
        } else if (AnalysisWorkflow.SEATS.contains(role) && "open".equals(stage)) {
            // 고정 표지 문장. 공개 첫 발표와 카드 설명은 AnalysisWorkflow가 검산된 카드 금액으로 script()에서 만든다.
            response = row("text",marker(role),"responds_to",null,"evidence_ids",List.of());
        } else {
            // 선택형 의견·수정은 기존 검산 서버 경로만 사용한다. 실모델로 우회하지 않는다.
            throw denied();
        }
        return new V5ModelGateway.WireResult(UUID.randomUUID().toString(),role,stage,response);
    }

    private static Map<String,Object> plan(AnalysisWorkflow.Prepared input, String role) {
        var items = new ArrayList<Map<String,Object>>();
        long remaining = input.budget();
        for (var rule : input.rules()) {
            if (!rule.required() || rule.limits() == null) continue;
            var limit = rule.limits();
            if (limit.minKrw() != limit.maxKrw() || limit.minKrw() > remaining)
                throw new IllegalStateException("학생 필수 배정 범위 오류");
            items.add(item(limit,limit.minKrw()));
            remaining = Math.subtractExact(remaining,limit.minKrw());
        }
        // 역할별 고정 전략(학생 체험 Mock 시나리오 기준). 정확히 검산된 당일 선택 옵션 한 개만 사용한다.
        // 푸딩은 남은 원금을 모두 급여통장 여유금으로, 위비는 자유적금 추가 납입, 두지는 증권계좌 입금.
        // 해당 옵션이 없으면 나머지는 여유금으로 남긴다.
        String category = switch (role) {
            case "pudding" -> null;
            case "wibee" -> "SAVING_DEPOSIT";
            case "dooji" -> "SECURITIES_DEPOSIT";
            default -> throw denied();
        };
        final long available = remaining;
        var optional = category == null ? null : input.rules().stream().filter(r -> !r.required() && r.limits()!=null
                && category.equals(r.limits().category()) && Objects.equals(r.limits().executionDay(),0L)
                && r.limits().minKrw()==r.limits().maxKrw()
                && r.limits().maxKrw()<=available
                && (!"SECURITIES_DEPOSIT".equals(category) || r.option().get("obligation_ref")==null))
                .findFirst().orElse(null);
        if (optional != null) {
            var limit = optional.limits();
            items.add(item(limit,limit.maxKrw()));
            remaining = Math.subtractExact(remaining,limit.maxKrw());
        }
        if (remaining > 0) {
            var holds = input.rules().stream().filter(r -> !r.required() && r.limits()!=null
                    && "EXTRA_CASH_RESERVE".equals(r.limits().category())).toList();
            if (holds.size()!=1) throw new IllegalStateException("학생 추가 현금 옵션 미확인");
            var hold=holds.getFirst().limits();
            if (remaining < hold.minKrw() || remaining > hold.maxKrw()
                    || (remaining-hold.minKrw())%hold.stepKrw()!=0)
                throw new IllegalStateException("학생 추가 현금 범위 오류");
            items.add(item(hold,remaining));
        }
        var evidence=new TreeSet<String>();
        items.forEach(i -> evidence.addAll(AnalysisCandidateVerifier.strings(i.get("evidence_ids"))));
        return row("type","PLAN","payload",row("items",items,"premises",List.of(),
                "benefit","검산된 필수 배정과 선택 원금을 지켜요.",
                "tradeoff","직접 실행 전에 최신 조건을 다시 확인해요.","evidence_ids",List.copyOf(evidence)));
    }

    private static Map<String,Object> item(AllowedOptionRange limit,long amount) {
        return row("category",limit.category(),"amount_krw",amount,"account_ref",limit.accountRef(),
                "execution_day",limit.executionDay(),"evidence_ids",limit.evidenceIds().stream().sorted().toList());
    }

    /** 학생 고정 분석의 OPEN 응답 표지. 실모델 응답과 구분하는 용도이며 화면에 그대로 노출하지 않는다. */
    static String marker(String role) {
        return switch (role) {
            case "pudding" -> "필수 생활비와 안전한 여유 자금을 먼저 확보해요.";
            case "wibee" -> "약정된 상환액을 먼저 확보하고 남는 원금을 비교해요.";
            case "dooji" -> "검산된 선택 범위 안에서 저축과 투자 가능성을 비교해요.";
            default -> throw denied();
        };
    }

    record Script(String opening, List<String> premises, List<String> advantages, List<String> drawbacks) {}

    /**
     * 학생 체험 Mock(우리WON 페이데이 · 학생 체험) 시나리오 톤의 첫 발표·카드 설명.
     * 금액은 검산을 통과한 공개 카드의 배정 항목에서만 가져오고, 기존 잔액·이사 견적 등
     * 서버 자료에 없는 사실이나 금액은 만들지 않는다.
     */
    static Script script(Map<String,Object> card) {
        var lines = AnalysisCandidateVerifier.rows(card.get("lines"));
        long living = sum(lines, "LIVING", null), debt = sum(lines, "REQUIRED_DEBT", null),
                autoSaving = sum(lines, "SAVING", "KEEP"), saving = sum(lines, "SAVING", "NOW"),
                investment = sum(lines, "INVESTMENT", "NOW"), cash = sum(lines, "EXTRA_CASH", null);
        var premises = List.of("생활비·카드값과 예정된 적금·상환 금액을 먼저 확보해요.");
        return switch ((String) card.get("role")) {
            case "PUDDING" -> new Script(
                    "생활비 " + won(living) + "을 먼저 챙기고, " + (cash > 0
                            ? "남은 " + won(cash) + "은 급여통장에 여유금으로 둬요. 갑자기 돈 쓸 일이 생겨도 바로 꺼내 쓸 수 있어요."
                            : "예정된 납부액까지 모두 확보했어요. 이번에는 따로 옮길 여유금이 없어요."),
                    premises,
                    List.of(cash > 0 ? "필요할 때 바로 꺼내 쓸 수 있는 여유금을 넉넉히 남겨요." : "예정된 납부액을 모두 확보해요."),
                    List.of(cash > 0 ? "여유금을 적금이나 투자에 더 보태지는 않아요." : "선택한 원금에는 추가로 옮길 여유금이 없어요."));
            case "WIBEE" -> saving > 0 ? new Script(
                    "자동적금 " + won(autoSaving) + "은 그대로 두고, 오늘 " + won(saving) + "을 자유적금에 더 넣어봐요."
                            + (cash > 0 ? " 만기 전에 꺼낼 일이 없도록 " + won(cash) + "은 급여통장에 남겨요." : ""),
                    premises,
                    List.of("기존 자동납입은 살려 두고, 당장 쓰지 않을 돈을 적금 만기까지 모을 수 있어요."),
                    List.of("적금에 더 넣은 돈은 필요할 때 바로 쓰기 어려워요."))
                    : new Script(
                    "상환금 " + won(debt) + "과 자동적금 " + won(autoSaving) + "을 먼저 챙겨요."
                            + (cash > 0 ? " 이번에는 추가 납입 없이 " + won(cash) + "을 급여통장에 남겨요." : ""),
                    premises,
                    List.of("예정된 납부액을 모두 확보해요."),
                    List.of("이번에는 적금에 더 모으는 돈이 없어요."));
            case "DOOJI" -> investment > 0 ? new Script(
                    "상환금 " + won(debt) + "과 생활비는 먼저 챙겼어요. "
                            + (cash > 0 ? "남은 돈 중 " + won(cash) + "은 바로 쓸 수 있게 두고, " + won(investment) + "만 증권계좌로 옮겨요."
                                    : won(investment) + "을 증권계좌로 옮겨요.")
                            + " 오늘은 예수금으로 두고 매수 여부는 나중에 결정해도 돼요.",
                    premises,
                    List.of("생활비와 여유금은 남기고, 나중에 투자할 원금을 분리해 둘 수 있어요."),
                    List.of("예수금 입금까지만 진행해요. 어떤 상품을 살지는 따로 결정해야 해요."))
                    : new Script(
                    "이번에 선택한 금액에서는 투자금을 따로 옮기지 않을게요."
                            + (cash > 0 ? " " + won(cash) + "은 급여통장에 남겨요." : ""),
                    premises,
                    List.of("예정된 납부액을 모두 확보해요."),
                    List.of("선택한 원금에는 증권계좌로 옮길 여유금이 없어요."));
            default -> throw denied();
        };
    }

    private static long sum(List<Map<String,Object>> lines, String category, String timing) {
        return lines.stream().filter(l -> category.equals(l.get("category"))
                        && (timing == null || timing.equals(l.get("timing"))))
                .mapToLong(l -> AnalysisCandidateVerifier.amount(l.get("amountKrw"))).sum();
    }

    /** Mock과 같은 만 원 표기. 만 원 단위가 아니면 원 단위로 정확히 쓴다. */
    static String won(long amount) {
        if (amount % 10_000 == 0) return String.format(java.util.Locale.KOREA, "%,d만 원", amount / 10_000);
        return String.format(java.util.Locale.KOREA, "%,d원", amount);
    }

    private static BusinessException denied() {
        return new BusinessException(ErrorCode.AI_ACCESS_DENIED);
    }
}
