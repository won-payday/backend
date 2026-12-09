package com.won.payday.transaction.classify;

import com.won.payday.global.domain.FinanceEnums.AutoTransferStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.payday.service.PayrollCalendar;
import com.won.payday.transaction.classify.ClassifyInput.Account;
import com.won.payday.transaction.classify.ClassifyInput.AutoTransferInfo;
import com.won.payday.transaction.classify.ClassifyInput.BankTxn;
import com.won.payday.transaction.classify.ClassifyInput.LoanInfo;
import com.won.payday.transaction.classify.ClassifyInput.SavingsInfo;
import com.won.payday.transaction.classify.ClassifyInput.ScheduleDue;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 설계 5.3 ④ 패턴 추정. 월급 → 대출 → 적금 → 고정생활비 순서로, 규칙으로 정하지 못한 행(open)에만 분류를 붙인다.
 * 보호 행·규칙 확정 행은 결과에 넣지 않지만, 같은 분류로 알려진 경우 반복 근거(known)로 쓴다.
 */
final class PatternClassifier {
    private static final String WOORI_BANK = "0010001";

    private final List<BankTxn> rows;
    private final Set<Long> open;
    private final Map<Long, TransactionCategory> known;
    private final Map<Long, TransactionCategory> assigned = new HashMap<>();

    private PatternClassifier(List<BankTxn> rows, List<BankTxn> open, Map<Long, TransactionCategory> known) {
        this.rows = rows;
        this.open = open.stream().map(BankTxn::id).collect(Collectors.toSet());
        this.known = known;
    }

    /** rows: 분류 가능한 전체 은행 행(id 순), open: 패턴 대상 행, known: 보호·규칙 행의 분류. 결과는 open 행 id → 분류. */
    static Map<Long, TransactionCategory> classify(ClassifyInput in, List<BankTxn> rows, List<BankTxn> open,
                                                   Map<Long, TransactionCategory> known, LocalDate today) {
        var classifier = new PatternClassifier(rows, open, known);
        classifier.salary(in.accounts(), today);
        classifier.loan(in.loans(), in.loanSchedules());
        classifier.savings(in.savings());
        classifier.recurringLiving();
        classifier.autoTransferLiving(in);
        return Map.copyOf(classifier.assigned);
    }

    /** 이 분류의 반복 근거: 아직 비어 있거나 같은 분류를 받은 open 행, 같은 분류로 알려진 보호·규칙 행. */
    private List<BankTxn> evidence(TransactionCategory category, TransactionDirection direction) {
        return rows.stream().filter(r -> r.direction() == direction).filter(r -> open.contains(r.id())
                ? !assigned.containsKey(r.id()) || assigned.get(r.id()) == category
                : known.get(r.id()) == category).toList();
    }

    private void assign(BankTxn row, TransactionCategory category) {
        if (open.contains(row.id())) assigned.putIfAbsent(row.id(), category);
    }

    private static Set<YearMonth> months(List<BankTxn> rows) {
        return rows.stream().map(r -> YearMonth.from(r.date())).collect(Collectors.toSet());
    }

    /**
     * 월급: 우리은행 원화·사용 중·마이너스 아닌 입출금 계좌의 같은 계좌·반복 키 입금(today 이전)을 묶는다.
     * 달력 월이 아니라 급여 주기로 판단한다. 명목 급여일 d(1~31)마다 각 입금을 급여 주기(직전 예정 급여일 초과 ~
     * 이번 예정 급여일 이하)에 넣고, 2건 이상 든 주기는 통째로 빼며(상여 의심), 예정 급여일에 들어온 단독 입금만 회차로 본다.
     * today 기준 최근 4개월 회차가 중앙값 ±10% 안에서 3회 이상·연속 주기일 때 패턴이 성립하고, 성립하는 d들이 4개월 회차에서 같은 행을 월급으로 볼 때만 쓴다
     * (과거 회차까지 맞는 행 집합은 다른 모든 d의 것을 포함하는 집합을 쓰고, 그런 집합이 없으면 버린다).
     * 패턴이 성립하면 4개월보다 오래된 입금도 같은 기준(단독·예정 급여일·중앙값 ±10%)에 맞으면 월급 후보다.
     */
    private void salary(List<Account> accounts, LocalDate today) {
        var eligible = accounts.stream().filter(PatternClassifier::salaryAccount).map(Account::id).collect(Collectors.toSet());
        Map<String, List<BankTxn>> groups = new TreeMap<>();
        for (BankTxn row : evidence(TransactionCategory.SALARY, TransactionDirection.IN)) {
            String key = PatternRules.recurrenceKey(row.counterpartyToken(), row.memoMasked());
            if (key == null || !eligible.contains(row.accountId()) || row.date().isAfter(today)) continue;
            groups.computeIfAbsent(row.accountId() + "|" + key, k -> new ArrayList<>()).add(row);
        }
        LocalDate windowStart = today.minusMonths(4);
        for (var group : groups.values()) {
            // 말일 급여(30일·31일)처럼 여러 급여일이 같은 행을 설명하면 같은 패턴이다. 맞는 행 집합이 서로 다를 때만 버린다.
            // 최근 4개월 회차에서 급여일들의 판단이 같아야 하고, 과거 회차까지 본 맞는 행 집합은 다른 모든 것을 포함하는 것을 쓴다.
            Set<Set<Long>> windowFits = new HashSet<>();
            List<Set<Long>> fullFits = new ArrayList<>();
            for (int day = 1; day <= 31; day++) {
                var pattern = SalaryPattern.establish(group, day, windowStart);
                if (pattern == null) continue;
                Set<Long> full = group.stream().filter(pattern::fits).map(BankTxn::id).collect(Collectors.toSet());
                fullFits.add(full);
                windowFits.add(group.stream().filter(r -> full.contains(r.id()) && !r.date().isBefore(windowStart))
                        .map(BankTxn::id).collect(Collectors.toSet()));
            }
            if (windowFits.size() != 1) continue;
            var superset = fullFits.stream().filter(f -> fullFits.stream().allMatch(f::containsAll)).findFirst();
            if (superset.isEmpty()) continue;
            group.stream().filter(r -> superset.get().contains(r.id())).forEach(r -> assign(r, TransactionCategory.SALARY));
        }
    }

    /** 명목 급여일 day로 본 한 반복 키의 급여 주기 배치와 회차 중앙값. */
    private record SalaryPattern(int day, Map<Long, YearMonth> cycleOf, Map<YearMonth, Long> cycleSize, long median) {
        static SalaryPattern establish(List<BankTxn> group, int day, LocalDate windowStart) {
            Map<Long, YearMonth> cycleOf = new HashMap<>();
            Map<YearMonth, Long> cycleSize = new HashMap<>();
            for (BankTxn row : group) {
                YearMonth cycle = cycle(row.date(), day);
                if (cycle == null) continue;
                cycleOf.put(row.id(), cycle);
                cycleSize.merge(cycle, 1L, Long::sum);
            }
            var partial = new SalaryPattern(day, cycleOf, cycleSize, 0);
            var base = group.stream().filter(r -> !r.date().isBefore(windowStart) && partial.onPayday(r)).toList();
            if (base.size() < 3) return null;
            var pattern = new SalaryPattern(day, cycleOf, cycleSize,
                    PatternRules.median(base.stream().map(BankTxn::amount).toList()));
            var included = base.stream().filter(pattern::fits).toList();
            if (included.size() < 3 || !PatternRules.consecutive(included.stream().map(r -> cycleOf.get(r.id())).toList())) {
                return null;
            }
            return pattern;
        }

        /** 주기 안 단독 입금이고 그 주기의 예정 급여일에 들어왔는지. */
        boolean onPayday(BankTxn row) {
            YearMonth cycle = cycleOf.get(row.id());
            return cycle != null && cycleSize.get(cycle) == 1
                    && PayrollCalendar.expectedPayday(cycle, day).filter(row.date()::equals).isPresent();
        }

        boolean fits(BankTxn row) {
            return onPayday(row) && PatternRules.withinRatio(row.amount(), median, 0.10);
        }

        /** date가 속한 급여 주기: 예정 급여일이 date 이후(같은 날 포함)인 가장 이른 달. 달력 범위 밖이면 null. */
        private static YearMonth cycle(LocalDate date, int day) {
            for (int i = 0; i <= 2; i++) {
                var month = YearMonth.from(date).plusMonths(i);
                var payday = PayrollCalendar.expectedPayday(month, day);
                if (payday.isEmpty()) return null;
                if (!payday.get().isBefore(date)) return month;
            }
            return null;
        }
    }

    private static boolean salaryAccount(Account a) {
        return WOORI_BANK.equals(a.institutionCode()) && "DEMAND_DEPOSIT".equals(a.accountType())
                && "ACTIVE".equals(a.accountStatus()) && Boolean.FALSE.equals(a.isMinus()) && "KRW".equals(a.currencyCode());
    }

    /**
     * 대출: 상환 계좌 출금이 회차 납기일 ±영업일 1일(납기일이 휴일이면 앞뒤 영업일)에 나갔고
     * 금액이 회차 예정 원리금의 0.5~2배(경계 포함)일 때. 금액 일치는 보지 않는다(설계 7.1).
     * 한 회차에 조건 맞는 출금이 2건 이상이면 그 회차에서는 후보를 잡지 않는다.
     */
    private void loan(List<LoanInfo> loans, List<ScheduleDue> schedules) {
        Map<Long, Long> repayAccount = new HashMap<>();
        loans.forEach(l -> repayAccount.put(l.id(), l.repayAccountId()));
        var base = evidence(TransactionCategory.FIXED_DEBT, TransactionDirection.OUT);
        List<BankTxn> found = new ArrayList<>();
        for (ScheduleDue due : schedules.stream().sorted(Comparator.comparingLong(ScheduleDue::id)).toList()) {
            Long account = repayAccount.get(due.loanId());
            long total = due.totalDue();
            if (account == null || due.dueDate() == null || total <= 0) continue;
            var window = loanWindow(due.dueDate());
            var hits = base.stream().filter(r -> Objects.equals(account, r.accountId()) && window.contains(r.date())
                    && 2 * r.amount() >= total && r.amount() <= 2 * total).toList();
            if (hits.size() == 1) found.add(hits.getFirst());
        }
        found.forEach(r -> assign(r, TransactionCategory.FIXED_DEBT));
    }

    private static Set<LocalDate> loanWindow(LocalDate due) {
        Set<LocalDate> window = new HashSet<>();
        window.add(due);
        PayrollCalendar.adjacentBusinessDay(due, -1).ifPresent(window::add);
        PayrollCalendar.adjacentBusinessDay(due, 1).ifPresent(window::add);
        return window;
    }

    /** 적금: 납입 계좌 출금이 월 약정액(required) 또는 계획액(planned)과 같고 2개월 이상 반복. */
    private void savings(List<SavingsInfo> savings) {
        var evidence = evidence(TransactionCategory.FIXED_SAVING, TransactionDirection.OUT); // 같은 분류만 더해지므로 한 번만 구한다
        for (SavingsInfo s : savings.stream().sorted(Comparator.comparingLong(SavingsInfo::id)).toList()) {
            if (s.paymentAccountId() == null) continue;
            Set<Long> amounts = new TreeSet<>();
            if (s.requiredMonthlyAmount() != null && s.requiredMonthlyAmount() > 0) amounts.add(s.requiredMonthlyAmount());
            if (s.plannedMonthlyAmount() != null && s.plannedMonthlyAmount() > 0) amounts.add(s.plannedMonthlyAmount());
            var base = evidence.stream().filter(r -> Objects.equals(r.accountId(), s.paymentAccountId())).toList();
            for (long amount : amounts) {
                var hits = base.stream().filter(r -> r.amount() == amount).toList();
                if (months(hits).size() >= 2) hits.forEach(r -> assign(r, TransactionCategory.FIXED_SAVING));
            }
        }
    }

    /** 고정생활비(반복): 같은 계좌·같은 반복 키·같은 금액 출금이 2개월 이상(기존 recurringDay 조건). */
    private void recurringLiving() {
        Map<String, List<BankTxn>> groups = new TreeMap<>();
        for (BankTxn row : evidence(TransactionCategory.FIXED_LIVING, TransactionDirection.OUT)) {
            String key = PatternRules.recurrenceKey(row.counterpartyToken(), row.memoMasked());
            if (key != null) groups.computeIfAbsent(row.accountId() + "|" + row.amount() + "|" + key, k -> new ArrayList<>()).add(row);
        }
        for (var group : groups.values()) {
            if (months(group).size() >= 2) group.forEach(r -> assign(r, TransactionCategory.FIXED_LIVING));
        }
    }

    /**
     * 고정생활비(자동이체): ACTIVE 월간 자동이체와 같은 출금 계좌·같은 금액이고, 날짜가 지정일(말일 보정,
     * 지정일이 휴일이면 다음 영업일)과 맞는 출금. 수취처가 본인 계좌·대출·적금이면 제외한다.
     */
    private void autoTransferLiving(ClassifyInput in) {
        var ownAccounts = in.accounts().stream().map(Account::id).collect(Collectors.toSet());
        Set<Long> productTransfers = in.cashflows().stream()
                .filter(f -> f.autoTransferId() != null && (f.loanScheduleId() != null || f.savingsContractId() != null))
                .map(ClassifyInput.PlannedCashflowInfo::autoTransferId).collect(Collectors.toSet());
        var evidence = evidence(TransactionCategory.FIXED_LIVING, TransactionDirection.OUT); // 같은 분류만 더해지므로 한 번만 구한다
        for (AutoTransferInfo t : in.autoTransfers().stream().sorted(Comparator.comparingLong(AutoTransferInfo::id)).toList()) {
            Integer day = monthlyDay(t);
            if (t.status() != AutoTransferStatus.ACTIVE || t.sourceAccountId() == null || day == null
                    || t.destinationBankAccountId() != null && ownAccounts.contains(t.destinationBankAccountId())
                    || t.destinationLoanId() != null || t.destinationSavingsContractId() != null
                    || productTransfers.contains(t.id())) continue;
            for (BankTxn row : evidence) {
                if (Objects.equals(row.accountId(), t.sourceAccountId()) && row.amount() == t.amount()
                        && transferDate(row.date(), day)) assign(row, TransactionCategory.FIXED_LIVING);
            }
        }
    }

    private static Integer monthlyDay(AutoTransferInfo t) {
        if (!"MONTHLY".equals(t.cycleCode()) || t.cycleDetailCode() == null || !t.cycleDetailCode().matches("[0-9]{1,2}")) return null;
        int day = Integer.parseInt(t.cycleDetailCode());
        return day >= 1 && day <= 31 ? day : null;
    }

    /** 이 달 또는 전달 지정일(휴일이면 다음 영업일로 밀려 달을 넘길 수 있다)과 날짜가 맞는지. */
    private static boolean transferDate(LocalDate date, int day) {
        for (var month : List.of(YearMonth.from(date), YearMonth.from(date).minusMonths(1))) {
            LocalDate nominal = month.atDay(Math.min(day, month.lengthOfMonth()));
            if (date.equals(nominal)) return true;
            if (!PayrollCalendar.isBusinessDay(nominal)
                    && PayrollCalendar.adjacentBusinessDay(nominal, 1).filter(date::equals).isPresent()) return true;
        }
        return false;
    }
}
