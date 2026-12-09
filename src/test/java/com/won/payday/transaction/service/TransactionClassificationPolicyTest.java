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
import com.won.payday.global.exception.GlobalExceptionHandler;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Bill;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Link;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Row;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class TransactionClassificationPolicyTest {
    private final TransactionClassificationPolicy policy = new TransactionClassificationPolicy();
    private static final LocalDate DAY = LocalDate.of(2026, 11, 25);

    private static JsonNode fixture(String file, String id, String field) {
        try (var in = TransactionClassificationPolicyTest.class.getResourceAsStream(
                "/fixtures/verification/v1/" + file + ".json")) {
            if (in == null) throw new IllegalStateException("독립 검산 fixture 누락");
            for (var item : JsonMapper.builder().build().readTree(in).get("cases")) {
                if (id.equals(item.get("id").asText())) return item.get(field);
            }
            throw new IllegalStateException("검산 ID 누락");
        } catch (Exception e) {
            throw new IllegalStateException("독립 검산 조회 실패", e);
        }
    }
    private static JsonNode input(String id) { return fixture("case-inputs", id, "inputs"); }
    private static JsonNode expected(String id) { return fixture("expected-results", id, "expected"); }
    private static Row bank(long id, long account, String key, long amount, TransactionDirection direction,
                            TransactionCategory category, ClassificationStatus status) {
        return new Row(new Ref(Source.BANK, id), account, key, DAY, amount, direction, category,
            status, DedupStatus.CONFIRMED, null, null, null, null);
    }
    private static Row card(long id, long amount) {
        return new Row(new Ref(Source.CARD, id), 10, "card-" + id, DAY, amount,
            TransactionDirection.OUT, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED,
            DedupStatus.CONFIRMED, true, null, null, CardUsageStatus.APPROVED);
    }
    private static long consumption(List<Decision> result) {
        return result.stream().mapToLong(d -> d.forecastConsumptionKrw()).sum();
    }

    @Test @DisplayName("T01 카드 사용과 결제 출금은 소비 한 번, 계좌 출금 유지")
    void cardSettlement() {
        long use = input("T01").get("cardUsage").asLong();
        long settlement = input("T01").get("cardSettlement").asLong();
        assertTrue(input("T01").get("matched").asBoolean());
        var bank = bank(1, 1, "B1", settlement, TransactionDirection.OUT,
            TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED);
        var result = policy.classify(List.of(bank, card(1, use)),
            List.of(new Link(1, 11, TransactionMatchType.CARD_SETTLEMENT, TransactionMatchStatus.CONFIRMED, settlement)),
            List.of(new Bill(11, 1L, settlement)));
        assertEquals(expected("T01").get("consumption").asLong(), consumption(result));
        assertEquals(expected("T01").get("not600000").asBoolean(),
            consumption(result) != Math.addExact(use, settlement));
        assertEquals(-settlement, result.getFirst().accountMovementKrw());
        assertEquals(0L, result.getLast().accountMovementKrw());
    }

    @Test @DisplayName("T02 본인 계좌 이동은 생활비가 아니며 개별 잔액 변동은 보존")
    void internalTransfer() {
        long amount = input("T02").get("amount").asLong();
        var out = bank(1, 1, "B1", amount, TransactionDirection.OUT, TransactionCategory.TRANSFER_DUPLICATE, ClassificationStatus.CONFIRMED);
        var in = bank(2, 2, "B2", amount, TransactionDirection.IN, TransactionCategory.TRANSFER_DUPLICATE, ClassificationStatus.CONFIRMED);
        var result = policy.classify(List.of(out, in),
            List.of(new Link(1, 2, TransactionMatchType.INTERNAL_TRANSFER, TransactionMatchStatus.CONFIRMED, amount)), List.of());
        assertEquals(expected("T02").get("livingExpense").asLong(), consumption(result));
        assertEquals(-amount, result.getFirst().accountMovementKrw());
        assertEquals(amount, result.getLast().accountMovementKrw());
        assertTrue(result.stream().allMatch(d -> Long.valueOf(0L).equals(d.externalMovementKrw())));
    }

    @Test @DisplayName("T03 정기 적금과 대출 상환은 생활비에 포함하지 않고 별도 분류")
    void obligations() {
        var saving = bank(1, 1, "S1", input("T03").get("savings").asLong(), TransactionDirection.OUT,
            TransactionCategory.FIXED_SAVING, ClassificationStatus.CONFIRMED);
        var debt = bank(2, 1, "D1", input("T03").get("loan").asLong(), TransactionDirection.OUT,
            TransactionCategory.FIXED_DEBT, ClassificationStatus.CONFIRMED);
        var result = policy.classify(List.of(saving, debt), List.of(), List.of());
        assertEquals(expected("T03").get("livingExpense").asLong(), consumption(result));
        assertEquals(expected("T03").get("separateCategories").asBoolean(),
            result.getFirst().category() != result.getLast().category());
    }

    @Test @DisplayName("T04 목적 미확인 거래는 소비 0원으로 확정하지 않고 고객 확인을 기다림")
    void ambiguous() {
        var row = bank(1, 1, "B1", input("T04").get("amount").asLong(), TransactionDirection.OUT,
            TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION);
        var d = policy.classify(List.of(row), List.of(), List.of()).getFirst();
        assertEquals(expected("T04").get("unknownOrNeedsConfirmation").asBoolean(),
            d.category() == TransactionCategory.NEEDS_CONFIRMATION || d.category() == TransactionCategory.UNKNOWN);
        assertNull(d.forecastConsumptionKrw());
        assertEquals(-row.amount(), d.accountMovementKrw());
        var skipped = policy.confirm(row, TransactionCategory.UNKNOWN);
        assertTrue(skipped.invalidateFactPack());
        assertEquals(row.ref(), skipped.updated().ref());
        assertEquals(row.amount(), skipped.updated().amount());
        assertEquals(TransactionCategory.UNKNOWN, policy.classify(List.of(skipped.updated()), List.of(), List.of()).getFirst().category());
        var skippedDecision=policy.classify(List.of(skipped.updated()), List.of(), List.of()).getFirst();
        assertEquals(0L,skippedDecision.forecastConsumptionKrw()); // 고객이 명시적으로 제외한 예측액; 실제 금액 아님.
        assertEquals(-row.amount(),skippedDecision.accountMovementKrw());
        assertFalse(skippedDecision.reviewRequired());
        assertFalse(policy.confirm(skipped.updated(), TransactionCategory.UNKNOWN).invalidateFactPack());
        var invalid = assertThrows(BusinessException.class, () -> policy.confirm(row, TransactionCategory.SALARY));
        assertEquals(ErrorCode.INVALID_INPUT, invalid.getErrorCode());
        var response = new GlobalExceptionHandler().handleBusiness(invalid);
        assertEquals(400, response.getStatusCode().value());
        assertEquals(ErrorCode.INVALID_INPUT.getCode(), response.getBody().error().code());
    }

    @Test @DisplayName("T05 같은 계좌 원천 키 중복은 한 번만 반영")
    void duplicate() {
        var values = input("T05");
        var row = bank(1, 1, values.get("sourceRowKeys").get(0).asText(), values.get("amount").asLong(),
            TransactionDirection.OUT, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED);
        assertEquals(row.sourceRowKey(), values.get("sourceRowKeys").get(1).asText());
        var result = policy.classify(List.of(row, row), List.of(), List.of());
        assertEquals(expected("T05").get("uniqueCount").asInt(), result.size());
        assertEquals(expected("T05").get("uniqueAmount").asLong(), consumption(result));
        var conflict = bank(2, 1, row.sourceRowKey(), row.amount() + 1, row.direction(), row.category(), row.classificationStatus());
        var duplicate = assertThrows(IllegalStateException.class,
            () -> policy.classify(List.of(row, conflict), List.of(), List.of()));
        assertEquals("동일 원천 키의 거래 내용 충돌", duplicate.getMessage());
        assertInternalErrorResponse(duplicate);
    }

    @Test @DisplayName("내부 데이터 불변식 오류는 업무 예외와 구분하며 공통 500 응답에서 상세 문구를 숨김")
    void internalInvariantErrors() {
        assertInternalErrorResponse(assertThrows(IllegalStateException.class, () -> new Ref(Source.BANK, 0)));
        var row = bank(1, 1, "B1", 100, TransactionDirection.OUT,
            TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED);
        assertInternalErrorResponse(assertThrows(IllegalStateException.class,
            () -> bank(2, 0, "B2", 100, row.direction(), row.category(), row.classificationStatus())));
        assertInternalErrorResponse(assertThrows(IllegalStateException.class,
            () -> new Row(row.ref(), row.scopeId(), row.sourceRowKey(), row.day(), row.amount(),
                row.direction(), row.category(), row.classificationStatus(), row.dedupStatus(),
                row.sourceConsumption(), row.reversalOfId(), row.rawType(), CardUsageStatus.APPROVED)));
        var sameId = bank(1, 1, "B2", row.amount(), row.direction(), row.category(), row.classificationStatus());
        assertInternalErrorResponse(assertThrows(IllegalStateException.class,
            () -> policy.classify(List.of(row, sameId), List.of(), List.of())));
        assertInternalErrorResponse(assertThrows(IllegalStateException.class,
            () -> policy.classify(List.of(row), List.of(), List.of(new Bill(11, 1L, 100L), new Bill(11, 1L, 200L)))));
        var decision = policy.classify(List.of(row), List.of(), List.of()).getFirst();
        assertInternalErrorResponse(assertThrows(IllegalStateException.class,
            () -> policy.mask(List.of(decision, decision), DAY)));
    }

    private static void assertInternalErrorResponse(IllegalStateException exception) {
        // 기존 공통 처리기는 내부 예외를 ERROR 로그에 기록하고 일반 오류 문구만 반환한다.
        var response = new GlobalExceptionHandler().handleUnexpected(exception);
        assertEquals(500, response.getStatusCode().value());
        var body = response.getBody();
        assertNotNull(body);
        assertFalse(body.success());
        assertNull(body.data());
        assertNotNull(body.error());
        assertEquals(ErrorCode.INTERNAL_ERROR.getCode(), body.error().code());
        assertEquals(ErrorCode.INTERNAL_ERROR.getMessage(), body.error().message());
        assertNotEquals(exception.getMessage(), body.error().message());
    }

    // TODO: 아래 추가 경계 사례의 독립 기대값은 팀 확인 필요. 원천 보존·부정 조건에 대한 구조 테스트.
    @Test @DisplayName("확정 거래의 다른 분류 요청은 현재 정책에서 409 충돌로 처리")
    void confirmedClassificationConflict() {
        var row = bank(1, 1, "B1", 100, TransactionDirection.OUT,
            TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED);
        assertFalse(policy.confirm(row, TransactionCategory.FIXED_LIVING).invalidateFactPack());
        var conflict = assertThrows(BusinessException.class,
            () -> policy.confirm(row, TransactionCategory.VARIABLE_EXCLUDED));
        assertEquals(ErrorCode.CLASSIFICATION_CONFLICT, conflict.getErrorCode());
        assertEquals(409, conflict.getErrorCode().getStatus().value());
        var response = new GlobalExceptionHandler().handleBusiness(conflict);
        assertEquals(409, response.getStatusCode().value());
        assertEquals(ErrorCode.CLASSIFICATION_CONFLICT.getCode(), response.getBody().error().code());
    }

    @Test @DisplayName("소비에서 이미 제외된 취소 카드는 중복·취소 분류이며 다시 차감하지 않음")
    void cancelledCard() {
        var row = new Row(new Ref(Source.CARD, 1), 10, "cancelled", DAY, 100,
            TransactionDirection.OUT, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED,
            DedupStatus.CONFIRMED, false, null, null, CardUsageStatus.CANCELLED);
        var decision = policy.classify(List.of(row), List.of(), List.of()).getFirst();
        assertEquals(TransactionCategory.TRANSFER_DUPLICATE, decision.category());
        assertFalse(decision.consumptionIncluded());
        assertEquals(0L, decision.forecastConsumptionKrw());
    }

    @Test @DisplayName("확인된 환불은 원거래를 보정하되 실제 계좌 입금도 보존")
    void reversalAndMask() {
        var original = bank(1, 98765, "PRIVATE-SOURCE", 100, TransactionDirection.OUT,
            TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED);
        var refund = new Row(new Ref(Source.BANK, 2), original.scopeId(), "PRIVATE-REFUND", DAY.plusDays(1),
            30, TransactionDirection.IN, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
            DedupStatus.CONFIRMED, null, 1L, "06", null);
        var result = policy.classify(List.of(refund, original), List.of(), List.of());
        assertEquals(-refund.amount(), result.getLast().forecastConsumptionKrw());
        assertEquals(refund.amount(), result.getLast().accountMovementKrw());
        assertFalse(result.getLast().salaryEligible());
        var masked = policy.mask(result, DAY.plusDays(1));
        assertEquals("txn_1", masked.rows().getFirst().transactionRef());
        assertEquals(-1L, masked.rows().getFirst().relativeDay());
        assertFalse(masked.rows().toString().contains("PRIVATE"));
        assertFalse(masked.rows().toString().contains("98765"));
        assertEquals(Map.of(original.ref(), "txn_1", refund.ref(), "txn_2"), masked.serverOnlyRefs());
    }

    @Test @DisplayName("미확인 카드 매칭과 원거래 없는 취소는 소비로 확정하지 않음")
    void invalidEvidence() {
        var bank = bank(1, 1, "B1", 100, TransactionDirection.OUT,
            TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED);
        var result = policy.classify(List.of(bank, card(1, 100)),
            List.of(new Link(1, 1, TransactionMatchType.DEBIT_CARD, TransactionMatchStatus.CONFIRMED, 99L)), List.of());
        assertNull(result.getFirst().forecastConsumptionKrw());
        assertEquals(-bank.amount(), result.getFirst().accountMovementKrw());
        assertTrue(result.getFirst().reviewRequired());
        var reversal = new Row(new Ref(Source.BANK, 2), 1, "R1", DAY, 100,
            TransactionDirection.IN, TransactionCategory.SALARY, ClassificationStatus.CONFIRMED,
            DedupStatus.CONFIRMED, false, null, "06", null);
        assertFalse(policy.classify(List.of(reversal), List.of(), List.of()).getFirst().salaryEligible());
    }

    @Test @DisplayName("입금 후보 월급은 월급으로 확정하면 분석을 무효화하고, 다른 답으로도 확정할 수 있다")
    void incomeCandidateConfirm() {
        var row = bank(1, 1, "I1", 3_000_000, TransactionDirection.IN, TransactionCategory.SALARY, ClassificationStatus.CANDIDATE);
        var salary = policy.confirm(row, TransactionCategory.SALARY);
        assertTrue(salary.invalidateFactPack());
        assertEquals(ClassificationStatus.CONFIRMED, salary.updated().classificationStatus());
        var other = policy.confirm(row, TransactionCategory.OTHER_INCOME);
        assertEquals(TransactionCategory.OTHER_INCOME, other.updated().category());
        assertEquals(ClassificationStatus.CONFIRMED, other.updated().classificationStatus());
        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(BusinessException.class,
            () -> policy.confirm(row, TransactionCategory.FIXED_LIVING)).getErrorCode());
    }

    @Test @DisplayName("출금은 월급·기타 수입으로 분류할 수 없다")
    void outflowCannotBeSalary() {
        var row = bank(1, 1, "O1", 50_000, TransactionDirection.OUT, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION);
        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(BusinessException.class,
            () -> policy.confirm(row, TransactionCategory.OTHER_INCOME)).getErrorCode());
    }

    @Test @DisplayName("후보 출금은 추정과 다른 답으로 확정할 수 있다")
    void candidateOutflowCanTakeDifferentAnswer() {
        var row = bank(1, 1, "O2", 50_000, TransactionDirection.OUT, TransactionCategory.FIXED_LIVING, ClassificationStatus.CANDIDATE);
        var result = policy.confirm(row, TransactionCategory.VARIABLE_INCLUDED);
        assertTrue(result.invalidateFactPack());
        assertEquals(TransactionCategory.VARIABLE_INCLUDED, result.updated().category());
    }

    @Test @DisplayName("확정된 월급은 다른 답에 409 충돌")
    void confirmedSalaryStillLocked() {
        var row = bank(1, 1, "I2", 3_000_000, TransactionDirection.IN, TransactionCategory.SALARY, ClassificationStatus.CONFIRMED);
        assertEquals(ErrorCode.CLASSIFICATION_CONFLICT, assertThrows(BusinessException.class,
            () -> policy.confirm(row, TransactionCategory.OTHER_INCOME)).getErrorCode());
    }

    @Test @DisplayName("입금은 중복·이체로 분류할 수 없다")
    void inflowCannotBeTransferDuplicate() {
        var row = bank(1, 1, "I3", 3_000_000, TransactionDirection.IN, TransactionCategory.SALARY, ClassificationStatus.CANDIDATE);
        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(BusinessException.class,
            () -> policy.confirm(row, TransactionCategory.TRANSFER_DUPLICATE)).getErrorCode());
    }
}
