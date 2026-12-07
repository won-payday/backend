package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * #152 정책 검토안: 입금 후 급여계좌의 실제 출금을 급여 우선으로 귀속한다.
 * 소비 전망과 실제 계좌 이동은 별개. 기타 입금/이체 입금은 새 급여 재원이 아니다.
 * null은 원천/귀속/순서 미확인, 0은 검증된 소진/회차 종료. DB 쓰기/AI 호출 없음.
 */
final class SalaryRemainingCalculator {
    private SalaryRemainingCalculator() {}
    record Result(long heldSalaryKrw, long selectableMaxKrw) {}
    private record Movement(BankTransaction row, Decision decision, long signed) {}

    static Result calculate(BankAccount account, BankTransaction salary, OffsetDateTime asOf, Long mainSyncId,
                            LocalDate nextPayday, List<BankTransaction> rows, List<Decision> decisions) {
        if (account == null || salary == null || asOf == null || mainSyncId == null || nextPayday == null
                || account.getId() == null || salary.getId() == null
                || !Objects.equals(salary.getAccountId(), account.getId())
                || !Objects.equals(salary.getSyncId(), mainSyncId)
                || !SalaryPrincipalService.isSalarySource(salary)
                || account.getBalanceAsOf() == null || !account.getBalanceAsOf().isEqual(asOf)
                || !WonAmount.isValid(account.getBalance()) || !WonAmount.isValid(account.getWithdrawableAmount())) return null;
        LocalDate day = asOf.atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate();
        if (salary.getTransDate().isAfter(day) || !nextPayday.isAfter(salary.getTransDate())
                || salary.getTransAt() != null && salary.getTransAt().isAfter(asOf)) return null;

        Map<Long, Decision> byId = new HashMap<>();
        for (var d : decisions) {
            if (d.ref().source() == Source.BANK && d.scopeId() == account.getId()
                    && byId.putIfAbsent(d.ref().id(), d) != null) return null;
        }
        Map<Long, BankTransaction> originals = new HashMap<>();
        for (var row : rows) {
            if (!Objects.equals(row.getAccountId(), account.getId())) continue;
            if (row.getId() == null || row.getTransDate() == null
                    || originals.putIfAbsent(row.getId(), row) != null) return null;
        }
        var selected = originals.get(salary.getId());
        var salaryDecision = byId.get(salary.getId());
        if (selected == null || !sameSalary(selected, salary) || salaryDecision == null
                || !salaryDecision.salaryEligible() || !matches(selected, salaryDecision, salary.getAmount())) return null;

        List<Movement> ordered = new ArrayList<>();
        for (var row : originals.values()) {
            if (row.getId().equals(salary.getId()) || row.getTransDate().isBefore(salary.getTransDate())) continue;
            if (row.getDedupStatus() == DedupStatus.DUPLICATE) {
                if (byId.containsKey(row.getId())) return null;
                continue;
            }
            if (!Objects.equals(row.getSyncId(), mainSyncId) || !validDate(row, day, asOf)
                    || row.getDedupStatus() != DedupStatus.CONFIRMED || !WonAmount.isValid(row.getAmount())) return null;
            var d = byId.get(row.getId());
            if (row.getDirection() != TransactionDirection.IN && row.getDirection() != TransactionDirection.OUT) return null;
            long signed = row.getDirection() == TransactionDirection.IN ? row.getAmount() : -row.getAmount();
            if (!matches(row, d, signed)) return null;

            // 원천에 실제 입출금이 확인된 일반 입금은 잔여액 증가/순서 판정에 사용하지 않는다.
            boolean ordinaryCredit = signed >= 0 && row.getReversalOfId() == null
                    && row.getCategory() != TransactionCategory.SALARY
                    && !("06".equals(row.getRawTransType()) || "07".equals(row.getRawTransType()));
            if (ordinaryCredit) continue;
            Integer relation = compare(row, salary);
            if (relation == null || relation == 0) return null;
            if (relation < 0) continue;
            ordered.add(new Movement(row, d, signed));
        }
        // 검증된 은행 거래가 재조회에서 빠져 있으면 일부 출금만 계산하지 않는다.
        if (!originals.keySet().containsAll(byId.keySet())) return null;
        ordered.sort(Comparator.comparing((Movement m) -> m.row().getTransDate())
                .thenComparing(m -> m.row().getTransAt(), Comparator.nullsFirst(Comparator.naturalOrder())));
        for (int i = 1; i < ordered.size(); i++) {
            Integer order = compare(ordered.get(i - 1).row(), ordered.get(i).row());
            if (order == null || order >= 0) return null;
        }

        long remaining = salary.getAmount();
        Map<Long, Long> salaryDebits = new HashMap<>();
        Map<Long, Long> restored = new HashMap<>();
        Map<Long, Long> refundTotals = new HashMap<>();
        for (var event : ordered) {
            var row = event.row();
            if (row.getCategory() == TransactionCategory.SALARY) {
                if (!event.decision().salaryEligible() || event.signed() <= 0
                        || !SalaryPrincipalService.isSalarySource(row)
                        || originals.values().stream().anyMatch(other -> row.getId().equals(other.getReversalOfId())
                            && other.getDedupStatus() != DedupStatus.DUPLICATE)) return null;
                return new Result(0, 0); // 더 최근 확인 급여가 있으면 이전 급여를 다시 배분하지 않는다.
            }
            Long reversal = row.getReversalOfId();
            if (reversal == null && ("06".equals(row.getRawTransType()) || "07".equals(row.getRawTransType()))) return null;
            if (reversal != null) {
                var original = originals.get(reversal);
                var originalDecision = byId.get(reversal);
                if (original == null || original.getReversalOfId() != null || reversal.equals(salary.getId())
                        || original.getDedupStatus() != DedupStatus.CONFIRMED
                        || !WonAmount.isValid(original.getAmount())
                        || event.decision().status() != ClassificationStatus.CONFIRMED
                        || !validDate(original, day, asOf)
                        || (original.getDirection() != TransactionDirection.IN && original.getDirection() != TransactionDirection.OUT)
                        || !matches(original, originalDecision, original.getDirection() == TransactionDirection.IN
                            ? original.getAmount() : -original.getAmount())) return null;
                Integer originalOrder = compare(original, row);
                if (originalOrder == null || originalOrder >= 0
                        || original.getDirection() == row.getDirection()
                        || original.getDirection() == TransactionDirection.UNKNOWN) return null;
                long total = refundTotals.getOrDefault(reversal, 0L);
                if (row.getAmount() > original.getAmount() - total) return null;
                refundTotals.put(reversal, total + row.getAmount());
                if (event.signed() > 0) {
                    Integer originalVsSalary = compare(original, salary);
                    if (originalVsSalary == null || originalVsSalary == 0) return null;
                    if (originalVsSalary < 0) continue; // 입금 전 소비의 환불은 이번 급여가 아니다.
                    if (!salaryDebits.containsKey(reversal)) return null;
                    long attributable = salaryDebits.get(reversal) - restored.getOrDefault(reversal, 0L);
                    long credit = Math.min(attributable, event.signed());
                    restored.merge(reversal, credit, Long::sum);
                    remaining += credit;
                    if (remaining > salary.getAmount()) return null;
                    continue;
                }
            }
            if (event.signed() < 0) {
                long used = Math.min(remaining, -event.signed());
                salaryDebits.put(row.getId(), used);
                remaining -= used;
            }
        }
        if (!day.isBefore(nextPayday)) return new Result(0, 0);
        // 출금 제한금은 선택 한도에서는 제외하되 실제 보유 중인 미배분 급여와 구분한다.
        long held = Math.min(remaining, account.getBalance());
        return new Result(held, Math.min(held, account.getWithdrawableAmount()));
    }

    private static boolean sameSalary(BankTransaction a, BankTransaction b) {
        return Objects.equals(a.getAccountId(), b.getAccountId()) && Objects.equals(a.getSyncId(), b.getSyncId())
                && Objects.equals(a.getTransDate(), b.getTransDate()) && Objects.equals(a.getTransAt(), b.getTransAt())
                && Objects.equals(a.getAmount(), b.getAmount()) && SalaryPrincipalService.isSalarySource(a);
    }

    private static boolean matches(BankTransaction row, Decision d, long signed) {
        return d != null && d.ref().source() == Source.BANK && d.ref().id() == row.getId()
                && d.scopeId() == row.getAccountId() && Objects.equals(d.day(), row.getTransDate())
                && d.accountMovementKrw() != null && d.accountMovementKrw() == signed;
    }

    private static boolean validDate(BankTransaction row, LocalDate day, OffsetDateTime asOf) {
        return !row.getTransDate().isAfter(day) && (row.getTransAt() == null
                || !row.getTransAt().isAfter(asOf)
                && row.getTransDate().equals(row.getTransAt().atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate()));
    }

    /** 실제 시간 동률 또는 같은 날 시간 누락은 ID 정렬로 해소하지 않는다. */
    private static Integer compare(BankTransaction a, BankTransaction b) {
        int day = a.getTransDate().compareTo(b.getTransDate());
        if (day != 0) return day;
        if (a.getTransAt() == null || b.getTransAt() == null) return null;
        return a.getTransAt().toInstant().compareTo(b.getTransAt().toInstant());
    }
}
