package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 결정적 공개 설명 투영. 역할은 설명의 초점이지 새로운 검산/배분 규칙이 아니다. */
final class AnalysisCandidateExplanation {
    private AnalysisCandidateExplanation() {}

    record Summary(List<String> premises, List<String> advantages, List<String> drawbacks, String finalReason) {}

    static Summary from(String role, List<Map<String,Object>> lines, List<String> serverConditions) {
        var positive = lines.stream().filter(l -> amount(l.get("amountKrw")) > 0).toList();
        long living = total(positive,"LIVING",false);
        long cash = total(positive,"EXTRA_CASH",false);
        long debt = total(positive,"REQUIRED_DEBT",false);
        long extraDebt = total(positive,"EXTRA_DEBT",true);
        long saving = total(positive,"SAVING",true);
        long investment = total(positive,"INVESTMENT",true);
        long savingKeep = total(positive,"SAVING",false)-saving;
        long investmentKeep = total(positive,"INVESTMENT",false)-investment;
        var premises = new LinkedHashSet<String>();
        var advantages = new LinkedHashSet<String>();
        var drawbacks = new LinkedHashSet<String>();
        premises.add("이번 급여에서 선택한 원금의 배분 계획이며, 아직 실제 거래가 완료된 것은 아닙니다.");
        // 두지의 절감 전제는 역할별 검산/답변에서 서버가 작성한 기존 문장이다.
        premises.addAll(serverConditions);
        boolean conditionalLiving = positive.stream().anyMatch(l -> "LIVING".equals(l.get("category"))
                && "CONDITIONAL".equals(l.get("certainty")));
        if (living>0) advantages.add((conditionalLiving?"절감 조건부 생활비 ":"이번 주기 생활비 ")+money(living)+"을 배정합니다.");
        if (debt>0) advantages.add("약정 상환에 "+money(debt)+"을 배정합니다.");
        if (savingKeep>0) advantages.add("예정된 적금 자동납입에 "+money(savingKeep)+"을 배정합니다.");
        if (investmentKeep>0) advantages.add("예정된 증권 정기이체에 "+money(investmentKeep)+"을 배정합니다.");
        if (cash>0) {
            advantages.add("생활비 외 추가 여유금으로 "+money(cash)+"을 남기는 계획입니다.");
            drawbacks.add("여유금으로 남기는 몫은 이번 안의 추가 상환·저축·투자에 배정되지 않습니다.");
        }
        if (extraDebt>0) advantages.add("추가 대출 상환에 "+money(extraDebt)+"을 배정합니다.");
        if (saving>0) advantages.add("직접 적금 납입에 "+money(saving)+"을 배정합니다.");
        if (investment>0) advantages.add("직접 증권계좌 입금에 "+money(investment)+"을 배정합니다.");
        if (positive.stream().anyMatch(l -> "KEEP".equals(l.get("timing"))
                && List.of("REQUIRED_DEBT","SAVING","INVESTMENT").contains(l.get("category"))))
            premises.add("기관의 예정 자동처리 금액은 직접 실행 금액과 구분합니다.");
        if (positive.stream().anyMatch(l -> "ESTIMATED".equals(l.get("certainty"))))
            premises.add("예상 금액과 조건은 실제 적용·실행 전 최신 자료를 다시 확인합니다.");
        if (extraDebt>0 || saving>0 || investment>0)
            drawbacks.add("직접 상환·납입·입금에 사용하는 몫은 같은 원금에서 즉시 쓸 수 있는 여유금으로 남지 않습니다.");
        if (investment>0 || investmentKeep>0)
            premises.add("증권계좌 입금·정기이체는 실제 매수나 투자 수익이 아닙니다.");
        if (conditionalLiving)
            drawbacks.add("생활비 절감은 확정된 지출 결과가 아니므로 계획대로 지출하지 못하면 여유금이 부족할 수 있습니다.");

        // 효과를 합산하지 않는다. 정확한 수치·기간·세금·근거는 해당 행 effects에서 확인한다.
        boolean verifiedBenefit=false;
        for (var line:positive) for (var effect:rows(line.get("effects"))) {
            String metric=(String)effect.get("metric");
            if ("POST_DEPOSIT_SCORE".equals(metric)) {
                premises.add("입금 직후 구성 지표는 조회된 분류 자산과 예수금 입금만 반영하며 다른 거래·매수는 반영하지 않습니다.");
                continue;
            }
            if (!(effect.get("amountKrw") instanceof Number n)) continue;
            long value=n.longValue();
            switch (metric) {
                case "WAIT_COST_ADVANTAGE" -> {
                    if (value>0) {
                        advantages.add("일부 추가 상환 행은 같은 비교 종료일 기준 오늘보다 대기할 때 모의 비용이 줄어듭니다. 세후 순효과는 아닙니다.");
                        verifiedBenefit=true;
                    } else if (value<0)
                        drawbacks.add("일부 추가 상환 행은 같은 비교 종료일 기준 대기 비용이 오늘보다 큽니다.");
                    else premises.add("일부 추가 상환 행은 동일 비교 기간에서 오늘과 대기의 모의 비용 차이가 없습니다.");
                }
                case "FEE" -> {
                    if (value>0) drawbacks.add("일부 추가 상환 행에 모의 중도상환 수수료가 포함됩니다. 실행 전 견적을 다시 확인합니다.");
                }
                case "GENERAL_INTEREST" -> {
                    if (value>0) {
                        advantages.add("일부 적금 납입 행은 만기 유지 가정에서 해당 회차의 예상 기본이자(세전)가 있습니다.");
                        verifiedBenefit=true;
                    }
                }
                case "OTHER" -> {
                    if (value>0 && "AFTER_TAX".equals(effect.get("taxBasis"))) {
                        advantages.add("일부 적금 납입 행은 확인된 과세 기준으로 세후 기본이자를 추정할 수 있습니다.");
                        verifiedBenefit=true;
                    }
                }
                case "BONUS_INTEREST" -> {
                    if (value>0) {
                        advantages.add("해당 회차 인정과 만기 유지를 가정한 계약 전체의 조건부 우대이자 차액(세전)이 있습니다.");
                        verifiedBenefit=true;
                    }
                }
                default -> { /* 공개 효과 검증은 상위 #134 투영에서 수행한다. */ }
            }
        }
        if (saving>0 || savingKeep>0)
            premises.add("만기 기본이자·조건부 우대 차액 및 세전·세후 효과는 합산하지 않습니다. 확인되지 않은 효과는 확정 수익이 아닙니다.");
        if (cash==0 && extraDebt==0 && saving==0 && investment==0)
            drawbacks.add("생활비·약정·예정 처리 외 추가 여유금이나 직접 선택 배정은 없습니다.");
        if (advantages.isEmpty()) advantages.add("검산된 배분 금액과 용도를 확인할 수 있습니다.");

        String reason = switch (role) {
            case "PUDDING" -> cash>0 ? "추가 여유금 "+money(cash)+"을 남기는 배정에 초점을 둡니다." : null;
            case "WIBEE" -> verifiedBenefit
                    ? "행별 검산으로 확인된 모의 비용·이자 조건을 중심으로 선택을 비교할 수 있습니다."
                    : extraDebt>0 ? "추가 상환 "+money(extraDebt)+"의 배정 및 견적 조건을 중심으로 살펴볼 수 있습니다."
                    : saving>0 ? "직접 적금 납입 "+money(saving)+"의 배정과 조건을 중심으로 살펴볼 수 있습니다." : null;
            case "DOOJI" -> investment>0 ? "직접 증권계좌 입금 "+money(investment)+"의 자산 형성 목적에 초점을 둡니다. 실제 매수는 아닙니다."
                    : saving>0 ? "직접 적금 납입 "+money(saving)+"의 자산 형성 목적에 초점을 둡니다." : null;
            default -> null;
        };
        if (reason==null) {
            // 역할별 선택 근거가 없으면 공통 사실만 제시한다. 동일 후보도 허용한다.
            reason = living>0 ? (conditionalLiving?"절감 조건부 생활비 ":"생활비 ")+money(living)+" 등 검산된 배정을 기준으로 확인할 수 있습니다."
                    : "검산된 배분 금액과 조건을 기준으로 확인할 수 있습니다.";
        }
        return new Summary(List.copyOf(premises),List.copyOf(advantages),List.copyOf(drawbacks),reason);
    }

    private static long total(List<Map<String,Object>> lines,String category,boolean directOnly) {
        return lines.stream().filter(l -> category.equals(l.get("category")))
                .filter(l -> !directOnly || !"KEEP".equals(l.get("timing")))
                .mapToLong(l -> amount(l.get("amountKrw"))).sum();
    }

    private static String money(long amount) { return String.format(Locale.KOREA,"%,d원",amount); }
}
