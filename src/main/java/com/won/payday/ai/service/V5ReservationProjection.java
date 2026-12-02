package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.ai.dto.FinancialSnapshot.FundReservationRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsContractRow;
import com.won.payday.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** 기존 확보금은 이번 월급의 신규 배분액과 분리한다. DB의 UNKNOWN을 변경하지 않는다. */
@Component
@RequiredArgsConstructor
public class V5ReservationProjection {
    private final V5JsonSchemaValidator schema;
    private final V5InputProjection projection;


    /**
     * 합성 허용은 서버의 승인된 격리/시연 구성에서만 전달한다.
     * 고객 입력, 조회 성공 코드 또는 예약 키만으로 허용하지 않는다.
     */
    public record SyntheticScope(long approvedUserId, String approvedSeedSnapshotId,
                                 OffsetDateTime approvedSnapshotTime) {
        @Override public String toString() { return "SyntheticScope[redacted]"; }
    }

    public record Result(List<Map<String,Object>> earmarks,
                         List<Map<String,Object>> existingFunds,
                         List<Map<String,Object>> unknowns,
                         Map<String,Long> recognizedByRef) {
        public boolean unresolved() { return !unknowns.isEmpty(); }
        @Override public String toString() { return "ReservationResult[redacted]"; }
    }

    public Result project(FinancialSnapshot data, BankTransactionRow salary, V5References refs,
                          Optional<SyntheticScope> approvedSyntheticScope) {
        Objects.requireNonNull(approvedSyntheticScope);
        if (salary == null || !data.bankTransactions().contains(salary) || !isSalary(salary))
            reject("본인 급여 거래가 아닙니다.");
        var accounts = unique(data.bankAccounts(), BankAccountRow::id);
        var flows = unique(data.plannedCashflows(), PlannedCashflowRow::id);
        var contracts = unique(data.savingsContracts(), SavingsContractRow::id);
        var syncs = unique(data.financeSyncs(), FinanceSyncRow::id);
        unique(data.fundReservations(), FundReservationRow::id);
        var currentItems = data.currentAllocationItems();
        var unsettled = data.fundReservations().stream()
                .filter(r -> !"USED".equals(r.status()) && !"RELEASED".equals(r.status())).toList();
        Set<String> keys = new HashSet<>();
        Map<Long,Long> reservationCount = new HashMap<>();
        Map<Long,Long> flowCount = new HashMap<>();
        Map<Long,Long> requested = new HashMap<>();
        for (var r : unsettled) {
            if (!keys.add(r.reservationKey())) reject("확보금 원천 키가 중복됩니다.");
            if (!accounts.containsKey(r.accountId())
                    || r.plannedCashflowId() != null && !flows.containsKey(r.plannedCashflowId()))
                reject("확보금의 계좌 또는 예정 지출이 고객 범위에 없습니다.");
            reservationCount.merge(r.accountId(), 1L, Long::sum);
            if (r.plannedCashflowId() != null) flowCount.merge(r.plannedCashflowId(), 1L, Long::sum);
            if (r.remainingAmount() != null && r.remainingAmount() >= 0)
                requested.merge(r.accountId(), r.remainingAmount(), Math::addExact);
        }

        List<Map<String,Object>> earmarks = new ArrayList<>(), wire = new ArrayList<>(), unknowns = new ArrayList<>();
        Map<String,Long> recognized = new LinkedHashMap<>();
        for (var r : unsettled) {
            var account = accounts.get(r.accountId());
            var flow = flows.get(r.plannedCashflowId());
            String reservationRef = refs.ref("reservation", r.id());
            String accountRef = refs.ref("bank", r.accountId());
            String obligationRef = refs.ref("flow", r.plannedCashflowId());
            Map<String,Object> source = evidence(r.evidenceJson());
            boolean synthetic = approvedSyntheticScope
                    .filter(scope -> validSynthetic(scope, data, r, flow, account, syncs.get(account.syncId()), source))
                    .isPresent();
            boolean confirmed = !synthetic && Set.of("MOCK_BANK","CUSTOMER_CONFIRMED").contains(r.sourceType())
                    && Boolean.TRUE.equals(source.get("actualBankOrCustomerConfirmation"));
            Long remaining = r.remainingAmount();
            boolean amountKnown = remaining != null && remaining > 0 && r.reservedAmount() != null
                    && remaining <= r.reservedAmount();
            // 연결된 이전 계획/거래의 잔여액은 별도 재원 서비스에서 정합성을 확정하기 전 중복 인정 금지.
            boolean linked = data.allocationItemFundings().stream().anyMatch(f -> Objects.equals(f.reservationId(), r.id()))
                    || r.plannedCashflowId() != null && currentItems.stream().anyMatch(i ->
                            Objects.equals(i.plannedCashflowId(), r.plannedCashflowId()))
                    || r.plannedCashflowId() != null && data.transactionMatches().stream().anyMatch(m ->
                            Objects.equals(m.plannedCashflowId(), r.plannedCashflowId())
                            && !"REJECTED".equals(m.matchStatus()));
            boolean flowValid = r.plannedCashflowId() == null
                    ? Set.of("LIVING","EXTRA_CASH","OTHER").contains(r.purpose())
                    : flow != null && Objects.equals(flow.paymentAccountId(), r.accountId())
                        && "OUT".equals(flow.direction()) && "SCHEDULED".equals(flow.status())
                        && flow.matchedTransactionId() == null && flow.processedAt() == null
                        && flow.amount() != null && amountKnown && remaining <= flow.amount()
                        && flow.expectedProcessingDate() != null && refs.day(flow.expectedProcessingDate()) >= 0
                        && flowCount.getOrDefault(flow.id(), 0L) == 1
                        && (!"SAVING".equals(r.purpose()) || flow.savingsContractId() != null
                            && contracts.containsKey(flow.savingsContractId())
                            && Objects.equals(contracts.get(flow.savingsContractId()).paymentAccountId(), account.id()));
            // 같은 원천의 불명확한 다중 예약은 독립적으로 확인하기 전 인정하지 않는다.
            boolean balanceValid = account.balance() != null && account.withdrawableAmount() != null
                    && "ACTIVE".equals(account.accountStatus()) && "KRW".equals(account.currencyCode())
                    && Boolean.FALSE.equals(account.isMinus()) && account.balanceAsOf() != null
                    && r.asOf() != null && !r.asOf().isAfter(data.dataAsOf())
                    && !account.balanceAsOf().isBefore(r.asOf())
                    && !account.balanceAsOf().isAfter(data.dataAsOf())
                    && reservationCount.getOrDefault(account.id(),0L) == 1;
            if (balanceValid) {
                long required = requested.getOrDefault(account.id(),0L);
                // 선택 원금이 아니라 이번 실제 급여 전체를 별개로 보전한다.
                if (Objects.equals(account.id(), salary.accountId())) required = Math.addExact(required, salary.amount());
                balanceValid = Math.min(account.balance(),account.withdrawableAmount()) >= required;
            }
            boolean valid = "ACTIVE".equals(r.status()) && amountKnown && flowValid && balanceValid
                    && !linked && (confirmed || synthetic);
            String certainty = valid ? (synthetic ? "conditional" : "confirmed") : "unknown";
            String evidenceType = valid && synthetic ? "SERVICE_ASSUMPTION"
                    : valid && confirmed ? r.sourceType() : "UNKNOWN";
            var ev = refs.evidence(reservationRef, evidenceType, refs.day(r.asOf()), certainty,
                    valid && synthetic ? "합성 시나리오 기존 확보금(실제 확인 아님)" :
                            valid ? "서버 확인 기존 확보금" : "기존 확보금 확인 필요");
            var internal = row("earmark_ref", reservationRef, "account_ref", accountRef,
                    "obligation_ref", obligationRef, "purpose", r.purpose(),
                    "remaining_krw", valid ? remaining : null, "certainty", certainty, "evidence_refs", ev);
            schema.validate("internal/earmark", internal);
            earmarks.add(internal);
            // 미확인도 null/unknown으로 원천을 남기되 가용액이나 차감에는 사용하지 않는다.
            wire.add(projection.wireEarmark(internal));
            if (valid) recognized.put(reservationRef, remaining);
            else unknowns.add(row("ref", reservationRef, "reason", "기존 확보금의 출처·잔액·납입·중복 확인 필요",
                    "evidence_ids", ev));
        }
        return new Result(List.copyOf(earmarks), List.copyOf(wire), List.copyOf(unknowns), Map.copyOf(recognized));
    }

    private boolean validSynthetic(SyntheticScope scope, FinancialSnapshot data, FundReservationRow r,
                                   PlannedCashflowRow flow, BankAccountRow account, FinanceSyncRow sync,
                                   Map<String,Object> source) {
        if (scope.approvedUserId() != data.userId() || scope.approvedSnapshotTime() == null
                || scope.approvedSeedSnapshotId() == null || !scope.approvedSeedSnapshotId().matches("P0[14]-20261125")
                || !scope.approvedSnapshotTime().isEqual(data.dataAsOf())
                || !"UNKNOWN".equals(r.sourceType()) || !"SAVING".equals(r.purpose())
                || !"SYNTHETIC_PROFILE".equals(source.get("source"))
                || !Objects.equals(scope.approvedSeedSnapshotId(),source.get("snapshotId"))
                || !Boolean.FALSE.equals(source.get("actualBankOrCustomerConfirmation"))
                || r.asOf() == null || !r.asOf().isEqual(scope.approvedSnapshotTime())
                || account.balanceAsOf() == null || !account.balanceAsOf().isEqual(scope.approvedSnapshotTime())
                || sync == null || !"MOCK_MYDATA".equals(sync.sourceSystem())
                || !"SUCCESS".equals(sync.lookupStatus()) || !Boolean.TRUE.equals(sync.allPagesFetched())
                || sync.dataAsOf() == null || !sync.dataAsOf().isEqual(scope.approvedSnapshotTime())
                || flow == null || !"MOCK".equals(flow.sourceType()) || flow.occurrenceKey() == null
                || flow.scheduledDate() == null || flow.expectedProcessingDate() == null) return false;
        String profile = scope.approvedSeedSnapshotId().substring(0,3);
        return Objects.equals(r.reservationKey(),profile+"-RES-SAVE")
                && Objects.equals(source.get("sourceIds"),List.of(r.reservationKey()))
                && Objects.equals(flow.occurrenceKey(),profile+"-SAVE-DEC")
                && Objects.equals(source.get("matchedOccurrenceKey"),flow.occurrenceKey())
                && Objects.equals(source.get("scheduledNominalDate"),flow.scheduledDate().toString())
                && Objects.equals(source.get("scheduledDate"),flow.expectedProcessingDate().toString())
                && Objects.equals(source.get("expectedProcessingDate"),flow.expectedProcessingDate().toString());
    }

    private Map<String,Object> evidence(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try { return schema.readObject(json); }
        catch (BusinessException ex) { return Map.of(); }
    }

    static boolean isSalary(BankTransactionRow row) {
        return "SALARY".equals(row.category()) && "CONFIRMED".equals(row.classificationStatus())
                && "CONFIRMED".equals(row.dedupStatus()) && "IN".equals(row.direction())
                && row.reversalOfId() == null && row.amount() != null && row.amount() > 0 && row.transDate() != null;
    }

    private static <T> Map<Long,T> unique(List<T> rows, java.util.function.Function<T,Long> key) {
        Map<Long,T> out = new HashMap<>();
        for (T row : rows) if (out.putIfAbsent(key.apply(row),row) != null) reject("원천 자료 ID 중복");
        return out;
    }

    static Map<String,Object> row(Object... entries) {
        Map<String,Object> map = new LinkedHashMap<>();
        for (int i=0;i<entries.length;i+=2) map.put((String)entries[i],entries[i+1]);
        return map;
    }
    private static void reject(String message) { throw new IllegalStateException(message); }
}
