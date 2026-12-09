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
     * 월급: 우리은행 원화·사용 중·마이너스 아닌 입출금 계좌, 같은 계좌·반복 키 입금을 today 기준 최근 4개월로 묶는다.
     * 같은 달 2건 이상인 달은 통째로 빼고(상여 의심), 남은 회차의 중앙값 ±10% 밖 회차도 뺀 뒤
     * 3회 이상·연속 월·급여일 규칙으로 모든 날짜가 설명될 때만 후보로 둔다.
     */
    private void salary(List<Account> accounts, LocalDate today) {
        var eligible = accounts.stream().filter(PatternClassifier::salaryAccount).map(Account::id).collect(Collectors.toSet());
        Map<String, List<BankTxn>> groups = new TreeMap<>();
        for (BankTxn row : evidence(TransactionCategory.SALARY, TransactionDirection.IN)) {
            String key = PatternRules.recurrenceKey(row.counterpartyToken(), row.memoMasked());
            if (key == null || !eligible.contains(row.accountId())
                    || row.date().isBefore(today.minusMonths(4)) || row.date().isAfter(today)) continue;
            groups.computeIfAbsent(row.accountId() + "|" + key, k -> new ArrayList<>()).add(row);
        }
        for (var group : groups.values()) {
            var byMonth = group.stream().collect(Collectors.groupingBy(r -> YearMonth.from(r.date())));
            var single = group.stream().filter(r -> byMonth.get(YearMonth.from(r.date())).size() == 1).toList();
            if (single.size() < 3) continue;
            long median = PatternRules.median(single.stream().map(BankTxn::amount).toList());
            var included = single.stream().filter(r -> PatternRules.withinRatio(r.amount(), median, 0.10)).toList();
            if (included.size() < 3 || !PatternRules.consecutive(List.copyOf(months(included)))
                    || PatternRules.inferPayday(included.stream().map(BankTxn::date).toList()).isEmpty()) continue;
            included.forEach(r -> assign(r, TransactionCategory.SALARY));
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
        for (SavingsInfo s : savings.stream().sorted(Comparator.comparingLong(SavingsInfo::id)).toList()) {
            if (s.paymentAccountId() == null) continue;
            Set<Long> amounts = new TreeSet<>();
            if (s.requiredMonthlyAmount() != null && s.requiredMonthlyAmount() > 0) amounts.add(s.requiredMonthlyAmount());
            if (s.plannedMonthlyAmount() != null && s.plannedMonthlyAmount() > 0) amounts.add(s.plannedMonthlyAmount());
            var base = evidence(TransactionCategory.FIXED_SAVING, TransactionDirection.OUT).stream()
                    .filter(r -> Objects.equals(r.accountId(), s.paymentAccountId())).toList();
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
        for (AutoTransferInfo t : in.autoTransfers().stream().sorted(Comparator.comparingLong(AutoTransferInfo::id)).toList()) {
            Integer day = monthlyDay(t);
            if (t.status() != AutoTransferStatus.ACTIVE || t.sourceAccountId() == null || day == null
                    || t.destinationBankAccountId() != null && ownAccounts.contains(t.destinationBankAccountId())
                    || t.destinationLoanId() != null || t.destinationSavingsContractId() != null
                    || productTransfers.contains(t.id())) continue;
            for (BankTxn row : evidence(TransactionCategory.FIXED_LIVING, TransactionDirection.OUT)) {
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
