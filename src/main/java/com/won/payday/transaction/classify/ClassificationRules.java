package com.won.payday.transaction.classify;

import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.transaction.classify.ClassifyInput.BankTxn;
import com.won.payday.transaction.classify.ClassifyInput.CardTxn;
import com.won.payday.transaction.classify.ClassifyInput.ExpenseLink;
import com.won.payday.transaction.classify.ClassifyInput.PlannedCashflowInfo;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 거래 자동 분류 규칙(설계 5.2~5.4). 순수 함수이며 입력 목록 순서와 무관하게 같은 결과를 낸다.
 * 판정 순서: ① 확정 연결 ② 고객 등록 생활 정기지출 ③ 승인 카드 ④ 패턴(월급 → 대출 → 적금 → 고정생활비) ⑤ 나머지.
 * 고객 확정 행, 원천 확정 행, 분류 제외 행(취소·중복 의심·원거래 없는 취소·승인 아닌 카드)은 결과에 넣지 않는다.
 */
public final class ClassificationRules {
    private ClassificationRules() {}

    /** 한 거래에 붙일 분류. VARIABLE_EXCLUDED는 서버가 추정하지 않으므로(설계 7.2) 만들지 않는다. */
    public record Proposal(TransactionCategory category, ClassificationStatus status, ClassificationSource source) {}

    static final Proposal REMAINDER_OUT = new Proposal(TransactionCategory.NEEDS_CONFIRMATION,
            ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.PATTERN);
    static final Proposal REMAINDER_IN = new Proposal(TransactionCategory.OTHER_INCOME,
            ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);

    private static final Comparator<Ref> REF_ORDER = Comparator.comparing(Ref::source).thenComparingLong(Ref::id);

    public static Map<Ref, Proposal> classify(ClassifyInput in, List<MatchProposal> matches, LocalDate today) {
        Map<Ref, Proposal> result = new HashMap<>();
        for (CardTxn card : in.card()) {
            if (usableCard(card) && !isProtected(card.category(), card.classificationSource(), card.classificationStatus())) {
                result.put(card.ref(), rule(TransactionCategory.VARIABLE_INCLUDED));
            }
        }

        var rows = in.bank().stream().filter(ClassificationRules::usableBank)
                .sorted(Comparator.comparingLong(BankTxn::id)).toList();
        var facts = Facts.of(in, matches);
        var expenses = in.expenses().stream().collect(Collectors.toMap(ExpenseLink::id, Function.identity(), (a, b) -> a));

        // 패턴 근거로 쓸 이미 알려진 분류: 보호 행의 기존 분류, ①②에서 확정한 분류
        Map<Long, TransactionCategory> known = new HashMap<>();
        List<BankTxn> open = new ArrayList<>();
        List<BankTxn> remainder = new ArrayList<>();
        for (BankTxn row : rows) {
            if (isProtected(row.category(), row.classificationSource(), row.classificationStatus())) {
                known.put(row.id(), row.category());
                continue;
            }
            if (facts.ambiguous.contains(row.id())) {
                remainder.add(row);
                continue;
            }
            var categories = facts.categories.getOrDefault(row.id(), Set.of());
            if (categories.size() > 1) { // 서로 다른 사실이 겹치면 확정하지 않는다
                remainder.add(row);
            } else if (categories.size() == 1) {
                known.put(row.id(), categories.iterator().next());
                result.put(row.ref(), rule(categories.iterator().next()));
            } else if (row.direction() == TransactionDirection.OUT && livingSchedule(row, facts, expenses)) {
                known.put(row.id(), TransactionCategory.FIXED_LIVING);
                result.put(row.ref(), rule(TransactionCategory.FIXED_LIVING));
            } else {
                open.add(row);
            }
        }

        var patterns = PatternClassifier.classify(in, rows, open, known, today);
        for (BankTxn row : open) {
            var category = patterns.get(row.id());
            if (category != null) {
                result.put(row.ref(), new Proposal(category, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN));
            } else {
                remainder.add(row);
            }
        }
        for (BankTxn row : remainder) {
            result.put(row.ref(), row.direction() == TransactionDirection.IN ? REMAINDER_IN : REMAINDER_OUT);
        }

        var sorted = new TreeMap<Ref, Proposal>(REF_ORDER);
        sorted.putAll(result);
        return Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
    }

    private static Proposal rule(TransactionCategory category) {
        return new Proposal(category, ClassificationStatus.CONFIRMED, ClassificationSource.RULE);
    }

    /**
     * 고객 답(CUSTOMER), 원천이 확정한 분류(SOURCE+CONFIRMED), 급여 이벤트로 승격된 월급(SALARY+CONFIRMED+RULE)은
     * 다시 분류하지 않는다. 분류기는 SALARY를 RULE로 내지 않으므로 그 밖의 RULE 행은 계속 다시 판단한다.
     */
    static boolean isProtected(TransactionCategory category, ClassificationSource source, ClassificationStatus status) {
        return source == ClassificationSource.CUSTOMER
                || source == ClassificationSource.SOURCE && status == ClassificationStatus.CONFIRMED
                || source == ClassificationSource.RULE && status == ClassificationStatus.CONFIRMED
                    && category == TransactionCategory.SALARY;
    }

    /** 취소·중복 의심·원거래 없는 취소(06/07)·방향 미상 행은 분류하지 않는다. */
    static boolean usableBank(BankTxn row) {
        return row.dedupStatus() == DedupStatus.CONFIRMED && row.reversalOfId() == null
                && !"06".equals(row.rawType()) && !"07".equals(row.rawType())
                && (row.direction() == TransactionDirection.IN || row.direction() == TransactionDirection.OUT)
                && row.date() != null;
    }

    /** 승인 취소 등 승인 아닌 카드는 기존 정책 로직에 맡긴다. */
    private static boolean usableCard(CardTxn card) {
        return card.dedupStatus() == DedupStatus.CONFIRMED && card.reversalOfId() == null
                && card.status() == CardUsageStatus.APPROVED;
    }

    /** 은행 거래에 연결된 고객 등록 정기지출이 생활 목적·확정인지. 확정된 SCHEDULE_PAYMENT 연결의 정기지출도 본다. */
    private static boolean livingSchedule(BankTxn row, Facts facts, Map<Long, ExpenseLink> expenses) {
        Set<Long> scheduleIds = new HashSet<>(facts.scheduleExpenses.getOrDefault(row.id(), Set.of()));
        if (row.expenseScheduleId() != null) scheduleIds.add(row.expenseScheduleId());
        return !scheduleIds.isEmpty() && scheduleIds.stream().map(expenses::get).allMatch(e -> e != null
                && e.purpose() == ExpensePurpose.LIVING && e.confirmationStatus() == ExpenseConfirmationStatus.CONFIRMED);
    }

    /** 확정 연결에서 나온 사실 분류와 모호 연결 행. 이번 실행 제안과 기존 연결을 함께 본다. */
    private static final class Facts {
        final Map<Long, Set<TransactionCategory>> categories = new HashMap<>();
        final Map<Long, Set<Long>> scheduleExpenses = new HashMap<>();
        final Set<Long> ambiguous = new HashSet<>();

        static Facts of(ClassifyInput in, List<MatchProposal> matches) {
            var facts = new Facts();
            var cashflows = in.cashflows().stream()
                    .collect(Collectors.toMap(PlannedCashflowInfo::id, Function.identity(), (a, b) -> a));
            for (MatchProposal m : matches) {
                facts.add(m.bankTransactionId(), m.type(), m.targetId(), m.status(), cashflows);
            }
            for (var e : in.existing()) {
                facts.add(e.bankTransactionId(), e.type(), e.targetId(), e.status(), cashflows);
            }
            return facts;
        }

        private void add(long bankId, TransactionMatchType type, Long targetId, TransactionMatchStatus status,
                         Map<Long, PlannedCashflowInfo> cashflows) {
            if (status == TransactionMatchStatus.AMBIGUOUS) {
                ambiguous.add(bankId);
                return;
            }
            if (status != TransactionMatchStatus.CONFIRMED || type == null) return;
            var category = switch (type) {
                case LOAN_PAYMENT -> TransactionCategory.FIXED_DEBT;
                case SAVING_PAYMENT, SECURITIES_TRANSFER -> TransactionCategory.FIXED_SAVING;
                // 체크카드 출금은 카드 이용(VARIABLE_INCLUDED)과 같은 돈이라 은행 쪽은 중복으로 본다
                case CARD_SETTLEMENT, INTERNAL_TRANSFER, DEBIT_CARD -> TransactionCategory.TRANSFER_DUPLICATE;
                case SCHEDULE_PAYMENT -> null; // 일정 연결은 정기지출 목적으로만 판단(②)
            };
            if (category != null) categories.computeIfAbsent(bankId, k -> EnumSet.noneOf(TransactionCategory.class)).add(category);
            if (type == TransactionMatchType.INTERNAL_TRANSFER && targetId != null) {
                categories.computeIfAbsent(targetId, k -> EnumSet.noneOf(TransactionCategory.class))
                        .add(TransactionCategory.TRANSFER_DUPLICATE); // 본인 계좌 입금 쪽
            }
            if (type == TransactionMatchType.SCHEDULE_PAYMENT && targetId != null) {
                var flow = cashflows.get(targetId);
                if (flow != null && flow.expenseScheduleId() != null) {
                    scheduleExpenses.computeIfAbsent(bankId, k -> new HashSet<>()).add(flow.expenseScheduleId());
                }
            }
        }
    }
}
