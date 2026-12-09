package com.won.payday.transaction.service;

import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchType;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** 같은 고객·조회 버전으로 정규화한 원천을 소비와 계좌 현금흐름으로 분리한다. */
@Component
public class TransactionClassificationPolicy {
    public enum Source { BANK, CARD }
    public record Ref(Source source, long id) {
        public Ref {
            Objects.requireNonNull(source);
            if (id <= 0) throw new IllegalStateException("거래 ID 오류");
        }
    }
    public record Row(Ref ref, long scopeId, String sourceRowKey, LocalDate day, long amount,
                      TransactionDirection direction, TransactionCategory category,
                      ClassificationStatus classificationStatus, DedupStatus dedupStatus,
                      Boolean sourceConsumption, Long reversalOfId, String rawType,
                      CardUsageStatus cardStatus) {
        public Row {
            Objects.requireNonNull(ref);
            Objects.requireNonNull(day);
            Objects.requireNonNull(direction);
            Objects.requireNonNull(category);
            Objects.requireNonNull(classificationStatus);
            Objects.requireNonNull(dedupStatus);
            if (scopeId <= 0 || sourceRowKey == null || sourceRowKey.isBlank() || amount < 0) {
                throw new IllegalStateException("정규화 거래 오류");
            }
            if ((ref.source() == Source.CARD) != (cardStatus != null)) {
                throw new IllegalStateException("거래 원천 오류");
            }
        }
    }
    public record Link(long bankId, long targetId, TransactionMatchType type,
                       TransactionMatchStatus status, Long amount) {}
    public record Bill(long id, Long settlementAccountId, Long paidAmount) {}
    private record SourceKey(Source source, long scopeId, String key) {}
    private record Scope(Source source, long id) {}

    /** null: 미확인, 0: 검증된 제외/실제 0. 소비는 지출 양수·환불 음수, 이동은 입금 양수·출금 음수. */
    public record Decision(Ref ref, long scopeId, LocalDate day, TransactionCategory category,
                           ClassificationStatus status, Boolean consumptionIncluded,
                           Long forecastConsumptionKrw, Long accountMovementKrw,
                           Long externalMovementKrw, boolean reviewRequired, boolean salaryEligible) {}

    /** 동일 키 반복 수집은 한 번만, 상충 본문은 조용히 선택하지 않고 실패시킨다. */
    public List<Decision> classify(List<Row> rows, List<Link> links, List<Bill> bills) {
        Map<SourceKey, Row> unique = new LinkedHashMap<>();
        Map<Ref, Row> byRef = new HashMap<>();
        for (Row row : rows) {
            var key = new SourceKey(row.ref().source(), row.scopeId(), row.sourceRowKey());
            var previous = unique.putIfAbsent(key, row);
            if (previous != null && !previous.equals(row)) {
                throw new IllegalStateException("동일 원천 키의 거래 내용 충돌");
            }
            var previousRef = byRef.putIfAbsent(row.ref(), row);
            if (previousRef != null && !previousRef.equals(row)) {
                throw new IllegalStateException("동일 거래 ID의 내용 충돌");
            }
        }
        Map<Long, Bill> billIndex = new HashMap<>();
        for (Bill bill : bills) {
            var previous = billIndex.putIfAbsent(bill.id(), bill);
            if (previous != null && !previous.equals(bill)) {
                throw new IllegalStateException("동일 청구 ID의 내용 충돌");
            }
        }
        var confirmed = links.stream().filter(l -> l.status() == TransactionMatchStatus.CONFIRMED)
            .filter(l -> l.type() == TransactionMatchType.INTERNAL_TRANSFER
                || l.type() == TransactionMatchType.CARD_SETTLEMENT || l.type() == TransactionMatchType.DEBIT_CARD)
            .distinct().toList();
        Map<Ref, List<Link>> linkIndex = new HashMap<>();
        for (Link link : confirmed) {
            addLink(linkIndex, new Ref(Source.BANK, link.bankId()), link);
            if (link.type() == TransactionMatchType.INTERNAL_TRANSFER) {
                addLink(linkIndex, new Ref(Source.BANK, link.targetId()), link);
            } else if (link.type() == TransactionMatchType.DEBIT_CARD) {
                addLink(linkIndex, new Ref(Source.CARD, link.targetId()), link);
            }
        }
        Map<Ref, Decision> decisions = new LinkedHashMap<>();
        for (Row row : unique.values()) {
            if (row.dedupStatus() == DedupStatus.DUPLICATE || row.reversalOfId() != null) continue;
            decisions.put(row.ref(), normal(row, linkIndex, byRef, billIndex, confirmed));
        }
        // 원거래가 뒤에 조회되어도 먼저 분류하고, 복수 환불의 합이 원거래를 넘지 않는지 확인한다.
        Map<Ref, Long> reversed = new HashMap<>();
        for (Row row : unique.values()) {
            if (row.dedupStatus() == DedupStatus.DUPLICATE || row.reversalOfId() == null) continue;
            var originalRef = new Ref(row.ref().source(), row.reversalOfId());
            reversed.merge(originalRef, row.amount(), Math::addExact);
        }
        for (Row row : unique.values()) {
            if (row.dedupStatus() == DedupStatus.DUPLICATE || row.reversalOfId() == null) continue;
            var originalRef = new Ref(row.ref().source(), row.reversalOfId());
            decisions.put(row.ref(), reverse(row, byRef.get(originalRef),
                decisions.get(originalRef), reversed.get(originalRef)));
        }
        return List.copyOf(decisions.values());
    }

    private static void addLink(Map<Ref, List<Link>> index, Ref ref, Link link) {
        index.computeIfAbsent(ref, ignored -> new ArrayList<>()).add(link);
    }

    private Decision normal(Row row, Map<Ref, List<Link>> index, Map<Ref, Row> rows,
                            Map<Long, Bill> bills, List<Link> confirmed) {
        if (row.dedupStatus() != DedupStatus.CONFIRMED) return unknown(row, null);
        Long account = accountMovement(row);
        if (row.ref().source() == Source.BANK && ("06".equals(row.rawType()) || "07".equals(row.rawType()))) {
            return unknown(row, account); // 원거래 없는 취소는 신규 급여/소비로 추정하지 않는다.
        }
        if (row.ref().source() == Source.CARD) {
            if (row.cardStatus() == CardUsageStatus.CANCELLED && Boolean.FALSE.equals(row.sourceConsumption())) {
                return decision(row, TransactionCategory.TRANSFER_DUPLICATE, ClassificationStatus.CONFIRMED,
                    false, 0L, 0L, 0L, false, false);
            }
            if (row.cardStatus() != CardUsageStatus.APPROVED) return unknown(row, account);
        }
        var matches = index.getOrDefault(row.ref(), List.of());
        if (!matches.isEmpty()) {
            if (matches.size() != 1 || !validLink(matches.getFirst(), index, rows, bills, confirmed)) {
                return unknown(row, account);
            }
            if (row.ref().source() == Source.BANK) {
                boolean internal = matches.getFirst().type() == TransactionMatchType.INTERNAL_TRANSFER;
                return decision(row, TransactionCategory.TRANSFER_DUPLICATE, ClassificationStatus.CONFIRMED,
                    false, 0L, account, internal ? 0L : account, false, false);
            }
        }
        // 고객이 명시적으로 모른다고 답한 지출만 예측에서 제외한다. 금융 원금/현금흐름은 보존한다.
        // 미확인 원천(null)과 고객 답변(false)을 구분한다.
        if (row.direction() == TransactionDirection.OUT && row.category() == TransactionCategory.UNKNOWN
                && row.classificationStatus() == ClassificationStatus.UNKNOWN && Boolean.FALSE.equals(row.sourceConsumption())) {
            return decision(row, TransactionCategory.UNKNOWN, ClassificationStatus.UNKNOWN,
                false, 0L, account, row.ref().source() == Source.CARD ? 0L : null, false, false);
        }
        if (row.direction() == TransactionDirection.UNKNOWN || row.classificationStatus() != ClassificationStatus.CONFIRMED) {
            return unknown(row, account);
        }
        return switch (row.category()) {
            case FIXED_LIVING, VARIABLE_INCLUDED -> row.direction() == TransactionDirection.OUT
                && !Boolean.FALSE.equals(row.sourceConsumption())
                    ? decision(row, row.category(), ClassificationStatus.CONFIRMED, true, row.amount(),
                        account, account, false, false)
                    : unknown(row, account);
            case FIXED_SAVING, FIXED_DEBT, VARIABLE_EXCLUDED -> row.direction() == TransactionDirection.OUT
                ? decision(row, row.category(), ClassificationStatus.CONFIRMED, false, 0L, account, account, false, false)
                : unknown(row, account);
            case SALARY, OTHER_INCOME -> row.ref().source() == Source.BANK && row.direction() == TransactionDirection.IN
                ? decision(row, row.category(), ClassificationStatus.CONFIRMED, false, 0L, account, account,
                    false, row.category() == TransactionCategory.SALARY && row.amount() > 0)
                : unknown(row, account);
            case TRANSFER_DUPLICATE -> decision(row, row.category(), ClassificationStatus.CONFIRMED,
                false, 0L, account, row.ref().source() == Source.CARD ? 0L : null, true, false);
            default -> unknown(row, account);
        };
    }

    private boolean validLink(Link link, Map<Ref, List<Link>> index, Map<Ref, Row> rows,
                              Map<Long, Bill> bills, List<Link> confirmed) {
        var bankRef = new Ref(Source.BANK, link.bankId());
        Row bank = rows.get(bankRef);
        if (!usable(bank) || bank.reversalOfId() != null || bank.direction() != TransactionDirection.OUT
            || link.amount() == null || link.amount() <= 0 || link.amount() != bank.amount()
            || index.getOrDefault(bankRef, List.of()).size() != 1) return false;
        return switch (link.type()) {
            case INTERNAL_TRANSFER -> {
                var otherRef = new Ref(Source.BANK, link.targetId());
                Row other = rows.get(otherRef);
                yield usable(other) && other.reversalOfId() == null && other.scopeId() != bank.scopeId()
                    && other.direction() == TransactionDirection.IN && other.amount() == bank.amount()
                    && index.getOrDefault(otherRef, List.of()).size() == 1;
            }
            case DEBIT_CARD -> {
                var cardRef = new Ref(Source.CARD, link.targetId());
                Row card = rows.get(cardRef);
                yield usable(card) && card.reversalOfId() == null && card.cardStatus() == CardUsageStatus.APPROVED
                    && card.amount() == bank.amount() && index.getOrDefault(cardRef, List.of()).size() == 1;
            }
            case CARD_SETTLEMENT -> {
                Bill bill = bills.get(link.targetId());
                if (bill == null || !Objects.equals(bill.settlementAccountId(), bank.scopeId()) || bill.paidAmount() == null) {
                    yield false;
                }
                long matched = 0;
                boolean valid = true;
                for (Link candidate : confirmed) {
                    if (candidate.type() != TransactionMatchType.CARD_SETTLEMENT || candidate.targetId() != bill.id()) continue;
                    if (candidate.amount() == null || candidate.amount() <= 0) { valid = false; break; }
                    matched = Math.addExact(matched, candidate.amount());
                }
                yield valid && matched <= bill.paidAmount();
            }
            default -> false;
        };
    }

    private static boolean usable(Row row) {
        return row != null && row.dedupStatus() == DedupStatus.CONFIRMED;
    }

    private Decision reverse(Row row, Row original, Decision previous, long totalReversed) {
        Long account = usable(row) ? accountMovement(row) : null;
        if (!isReversalUsable(row, original, previous, totalReversed)) {
            return unknown(row, account);
        }
        boolean consumed = Boolean.TRUE.equals(previous.consumptionIncluded());
        Long external = row.ref().source() == Source.BANK
            && previous.category() == TransactionCategory.TRANSFER_DUPLICATE ? null : account;
        return decision(row, TransactionCategory.TRANSFER_DUPLICATE, ClassificationStatus.CONFIRMED,
            consumed, consumed ? -row.amount() : 0L, account, external, external == null, false);
    }

    private static boolean isReversalUsable(Row row, Row original, Decision previous, long totalReversed) {
        if (!usable(row) || !usable(original) || previous == null) return false;
        if (original.reversalOfId() != null || original.scopeId() != row.scopeId()) return false;
        if (!hasOppositeKnownDirections(row, original)) return false;
        if (row.day().isBefore(original.day()) || totalReversed > original.amount()) return false;
        if (previous.forecastConsumptionKrw() == null) return false;
        return row.ref().source() != Source.CARD || row.cardStatus() == CardUsageStatus.CANCELLED;
    }

    private static boolean hasOppositeKnownDirections(Row row, Row original) {
        return row.direction() != TransactionDirection.UNKNOWN
            && original.direction() != TransactionDirection.UNKNOWN
            && row.direction() != original.direction();
    }

    private static Long accountMovement(Row row) {
        if (row.ref().source() == Source.CARD) return 0L;
        return switch (row.direction()) {
            case IN -> row.amount();
            case OUT -> -row.amount();
            case UNKNOWN -> null;
        };
    }

    private static Decision unknown(Row row, Long account) {
        // 고객이 모른다고 답한 UNKNOWN과 아직 질문 후보인 NEEDS_CONFIRMATION은 구분한다.
        boolean unanswered = row.category() != TransactionCategory.UNKNOWN
            || row.classificationStatus() != ClassificationStatus.UNKNOWN
            || !Boolean.FALSE.equals(row.sourceConsumption());
        return decision(row, unanswered ? TransactionCategory.NEEDS_CONFIRMATION : TransactionCategory.UNKNOWN,
            unanswered ? ClassificationStatus.NEEDS_CONFIRMATION : ClassificationStatus.UNKNOWN,
            null, null, account, row.ref().source() == Source.CARD ? 0L : null, true, false);
    }

    private static Decision decision(Row row, TransactionCategory category, ClassificationStatus status,
                                     Boolean included, Long consumption, Long account, Long external,
                                     boolean review, boolean salary) {
        return new Decision(row.ref(), row.scopeId(), row.day(), category, status, included,
            consumption, account, external, review, salary);
    }

    public record Confirmation(Row updated, boolean invalidateFactPack) {}

    /** API-10의 고객 답변을 원거래에 연결한다. 저장·버전 갱신은 #17/#22에서 같은 트랜잭션으로 처리한다. */
    public Confirmation confirm(Row row, TransactionCategory answer) {
        if (row == null || !isCustomerAnswer(answer)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "선택할 수 없는 거래 분류입니다.");
        }
        if (!isConfirmableRow(row)) {
            throw new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT);
        }
        if (row.classificationStatus() == ClassificationStatus.CONFIRMED && row.category() != answer) {
            // 확정 거래의 재분류 허용 범위는 #17에서 팀 합의 후 결정한다.
            throw new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT, "이미 확정된 거래 분류입니다.");
        }
        if (!isAnswerCompatibleWithDirection(row, answer)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "입출금 방향과 분류가 일치하지 않습니다.");
        }
        ClassificationStatus status = answer == TransactionCategory.UNKNOWN
            ? ClassificationStatus.UNKNOWN : ClassificationStatus.CONFIRMED;
        if (row.category() == answer && row.classificationStatus() == status
                && (answer != TransactionCategory.UNKNOWN || Boolean.FALSE.equals(row.sourceConsumption())))
            return new Confirmation(row, false);
        return new Confirmation(new Row(row.ref(), row.scopeId(), row.sourceRowKey(), row.day(), row.amount(),
            row.direction(), answer, status, row.dedupStatus(),
            answer == TransactionCategory.FIXED_LIVING || answer == TransactionCategory.VARIABLE_INCLUDED,
            row.reversalOfId(), row.rawType(), row.cardStatus()), true);
    }

    private static boolean isCustomerAnswer(TransactionCategory answer) {
        return answer != null && switch (answer) {
            case FIXED_LIVING, FIXED_SAVING, FIXED_DEBT, VARIABLE_INCLUDED,
                 VARIABLE_EXCLUDED, TRANSFER_DUPLICATE, UNKNOWN, SALARY, OTHER_INCOME -> true;
            default -> false;
        };
    }

    private static boolean isConfirmableRow(Row row) {
        if (!usable(row) || row.reversalOfId() != null) return false;
        if ("06".equals(row.rawType()) || "07".equals(row.rawType())) return false;
        if (row.cardStatus() != null && row.cardStatus() != CardUsageStatus.APPROVED) return false;
        // 확정된 월급·기타 수입은 잠그고, 후보(CANDIDATE) 입금은 고객이 확정할 수 있다.
        boolean income = row.category() == TransactionCategory.SALARY || row.category() == TransactionCategory.OTHER_INCOME;
        return !(income && row.classificationStatus() == ClassificationStatus.CONFIRMED);
    }

    private static boolean isAnswerCompatibleWithDirection(Row row, TransactionCategory answer) {
        boolean incomeAnswer = answer == TransactionCategory.SALARY || answer == TransactionCategory.OTHER_INCOME;
        return switch (row.direction()) {
            case OUT -> !incomeAnswer;
            case IN -> incomeAnswer || answer == TransactionCategory.UNKNOWN;
            case UNKNOWN -> answer == TransactionCategory.UNKNOWN || answer == TransactionCategory.TRANSFER_DUPLICATE;
        };
    }

    public record MaskedRow(String transactionRef, String scopeRef, long relativeDay,
                            TransactionCategory category, ClassificationStatus status,
                            Boolean consumptionIncluded, Long forecastConsumptionKrw,
                            Long accountMovementKrw, Long externalMovementKrw) {}
    public record MaskedBatch(List<MaskedRow> rows, Map<Ref, String> serverOnlyRefs) {}

    /**
     * 단일 투영용 임시 토큰. 재호출 및 다른 데이터 조립기와의 토큰 공유를 보장하지 않는다.
     * #24에서 세션 공통 가명표로 교체하기 전 실제 AI 호출에 연결하지 않는다.
     * 서버용 매핑은 외부로 보내지 않는다.
     */
    public MaskedBatch mask(List<Decision> decisions, LocalDate asOf) {
        Map<Scope, String> scopes = new LinkedHashMap<>();
        Map<Ref, String> refs = new LinkedHashMap<>();
        List<MaskedRow> masked = new ArrayList<>();
        for (Decision d : decisions) {
            if (refs.containsKey(d.ref())) throw new IllegalStateException("중복 거래 투영");
            String ref = "txn_" + (refs.size() + 1);
            refs.put(d.ref(), ref);
            String scope = scopes.computeIfAbsent(new Scope(d.ref().source(), d.scopeId()),
                ignored -> (d.ref().source() == Source.BANK ? "account_" : "card_") + (scopes.size() + 1));
            masked.add(new MaskedRow(ref, scope, ChronoUnit.DAYS.between(asOf, d.day()), d.category(),
                d.status(), d.consumptionIncluded(), d.forecastConsumptionKrw(),
                d.accountMovementKrw(), d.externalMovementKrw()));
        }
        return new MaskedBatch(List.copyOf(masked), Map.copyOf(refs));
    }
}
