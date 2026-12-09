package com.won.payday.transaction.classify;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.domain.Loan;
import com.won.payday.account.domain.LoanRepayment;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.account.domain.SecuritiesAccount;
import com.won.payday.account.domain.SecuritiesTransaction;
import com.won.payday.account.repository.*;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.transaction.domain.AutoTransfer;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.repository.AutoTransferRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class TransactionAutoClassifierTest {
    private static final long OWNER = 7L;
    private static final LocalDate TODAY = LocalDate.parse("2026-12-09");

    private final PaydayUserRepository users = mock(PaydayUserRepository.class);
    private final BankTransactionRepository bank = mock(BankTransactionRepository.class);
    private final CardUsageRepository cards = mock(CardUsageRepository.class);
    private final BankAccountRepository accounts = mock(BankAccountRepository.class);
    private final LoanRepository loans = mock(LoanRepository.class);
    private final LoanScheduleRepository schedules = mock(LoanScheduleRepository.class);
    private final LoanRepaymentRepository repayments = mock(LoanRepaymentRepository.class);
    private final SavingsContractRepository savings = mock(SavingsContractRepository.class);
    private final SavingsDepositRepository deposits = mock(SavingsDepositRepository.class);
    private final SecuritiesAccountRepository secAccounts = mock(SecuritiesAccountRepository.class);
    private final SecuritiesTransactionRepository secTxns = mock(SecuritiesTransactionRepository.class);
    private final CardBillRepository bills = mock(CardBillRepository.class);
    private final ExpenseScheduleRepository expenses = mock(ExpenseScheduleRepository.class);
    private final PlannedCashflowRepository cashflows = mock(PlannedCashflowRepository.class);
    private final AutoTransferRepository autoTransfers = mock(AutoTransferRepository.class);
    private final TransactionMatchRepository matches = mock(TransactionMatchRepository.class);
    private final SetupMutationService mutations = mock(SetupMutationService.class);
    private final List<TransactionMatch> saved = new ArrayList<>();

    private ClassifyInputLoader loader;
    private TransactionAutoClassifier classifier;

    @BeforeEach
    void setUp() throws Exception {
        when(users.lockAuthenticatedCustomer(OWNER)).thenReturn(Optional.of(instance(PaydayUser.class)));
        when(matches.findAllOwnedByUserId(OWNER)).thenAnswer(i -> List.copyOf(saved));
        when(matches.saveAll(any())).thenAnswer(i -> {
            Collection<TransactionMatch> rows = i.getArgument(0);
            saved.addAll(rows);
            return List.copyOf(rows);
        });
        loader = new ClassifyInputLoader(bank, cards, accounts, loans, schedules, repayments, savings, deposits,
                secAccounts, secTxns, bills, expenses, cashflows, autoTransfers, matches);
        classifier = new TransactionAutoClassifier(users, loader, matches, mutations);
    }

    @Test
    @DisplayName("같은 입력으로 두 번 실행하면 두 번째는 바뀐 행이 없고 분석 무효화도 한 번뿐이다")
    void writesOnlyChangedRows() throws Exception {
        when(accounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(account(1L)));
        when(loans.findAllOwnedByUserId(OWNER)).thenReturn(List.of(loan(3L, 1L)));
        when(repayments.findAllOwnedByUserId(OWNER)).thenReturn(List.of(repayment(55L, 3L, 10L, 500_000L)));
        var out = bankRow(10L, 1L, TransactionDirection.OUT, 500_000L, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, null);
        when(bank.findAllOwnedByUserId(OWNER)).thenReturn(List.of(out));
        var card = cardRow(20L, 12_000L);
        when(cards.findAllOwnedByUserId(OWNER)).thenReturn(List.of(card));

        var first = classifier.run(OWNER, TODAY);

        assertEquals(new TransactionAutoClassifier.Result(1, 2, true), first);
        assertEquals(1, saved.size());
        assertEquals(55L, saved.getFirst().getLoanRepaymentId());
        assertEquals(TransactionMatchType.LOAN_PAYMENT, saved.getFirst().getMatchType());
        assertEquals(TransactionMatchStatus.CONFIRMED, saved.getFirst().getMatchStatus());
        // 연결 시각은 조회 기준일 0시(KST)라 원천 기준시각을 넘지 않는다.
        assertEquals(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toOffsetDateTime(), saved.getFirst().getMatchedAt());
        assertEquals(TransactionCategory.FIXED_DEBT, out.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, out.getClassificationStatus());
        assertEquals(ClassificationSource.RULE, out.getClassificationSource());
        assertEquals(Boolean.FALSE, out.getConsumptionIncluded());
        assertEquals(TransactionCategory.VARIABLE_INCLUDED, card.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, card.getClassificationStatus());
        assertEquals(ClassificationSource.RULE, card.getClassificationSource());
        assertEquals(Boolean.TRUE, card.getConsumptionIncluded());

        var second = classifier.run(OWNER, TODAY);

        assertEquals(new TransactionAutoClassifier.Result(0, 0, false), second);
        assertEquals(1, saved.size());
        verify(mutations, times(1)).invalidateAnalysis(OWNER);
        verify(matches, never()).delete(any());
        verify(matches, never()).deleteAll(any());
    }

    @Test
    @DisplayName("고객이 답한 행은 패턴상 확인 필요여도 그대로 두고 그 행의 연결도 만들지 않는다")
    void customerAnswerSurvivesResync() throws Exception {
        when(accounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(account(1L)));
        when(loans.findAllOwnedByUserId(OWNER)).thenReturn(List.of(loan(3L, 1L)));
        when(repayments.findAllOwnedByUserId(OWNER)).thenReturn(List.of(repayment(55L, 3L, 11L, 80_000L)));
        var answered = bankRow(10L, 1L, TransactionDirection.OUT, 70_000L, TransactionCategory.FIXED_LIVING,
                ClassificationStatus.CONFIRMED, ClassificationSource.CUSTOMER, true);
        var answeredLinked = bankRow(11L, 1L, TransactionDirection.OUT, 80_000L, TransactionCategory.VARIABLE_INCLUDED,
                ClassificationStatus.CONFIRMED, ClassificationSource.CUSTOMER, true);
        when(bank.findAllOwnedByUserId(OWNER)).thenReturn(List.of(answered, answeredLinked));

        var result = classifier.run(OWNER, TODAY);

        assertEquals(new TransactionAutoClassifier.Result(0, 0, false), result);
        assertEquals(TransactionCategory.FIXED_LIVING, answered.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, answered.getClassificationStatus());
        assertEquals(ClassificationSource.CUSTOMER, answered.getClassificationSource());
        assertEquals(Boolean.TRUE, answered.getConsumptionIncluded());
        assertEquals(TransactionCategory.VARIABLE_INCLUDED, answeredLinked.getCategory());
        assertEquals(ClassificationSource.CUSTOMER, answeredLinked.getClassificationSource());
        assertTrue(saved.isEmpty());
        verify(mutations, never()).invalidateAnalysis(anyLong());
    }

    @Test
    @DisplayName("원천이 확정한 행(SOURCE+CONFIRMED)은 분류도 연결도 바꾸지 않는다")
    void sourceConfirmedRowsUntouched() throws Exception {
        when(accounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(account(1L)));
        when(loans.findAllOwnedByUserId(OWNER)).thenReturn(List.of(loan(3L, 1L)));
        when(repayments.findAllOwnedByUserId(OWNER)).thenReturn(List.of(repayment(55L, 3L, 10L, 500_000L)));
        var seeded = bankRow(10L, 1L, TransactionDirection.OUT, 500_000L, TransactionCategory.FIXED_DEBT,
                ClassificationStatus.CONFIRMED, ClassificationSource.SOURCE, false);
        when(bank.findAllOwnedByUserId(OWNER)).thenReturn(List.of(seeded));

        assertEquals(new TransactionAutoClassifier.Result(0, 0, false), classifier.run(OWNER, TODAY));
        assertEquals(ClassificationSource.SOURCE, seeded.getClassificationSource());
        assertTrue(saved.isEmpty());
        verify(mutations, never()).invalidateAnalysis(anyLong());
    }

    @Test
    @DisplayName("규칙 승격 월급은 재조회해도 CONFIRMED 유지")
    void promotedSalarySurvivesResync() throws Exception {
        when(accounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(account(1L)));
        var promoted = bankRow(10L, 1L, TransactionDirection.IN, 3_200_000L, TransactionCategory.SALARY,
                ClassificationStatus.CONFIRMED, ClassificationSource.RULE, false);
        when(bank.findAllOwnedByUserId(OWNER)).thenReturn(List.of(promoted));

        assertEquals(new TransactionAutoClassifier.Result(0, 0, false), classifier.run(OWNER, TODAY));
        assertEquals(TransactionCategory.SALARY, promoted.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, promoted.getClassificationStatus());
        assertEquals(ClassificationSource.RULE, promoted.getClassificationSource());
        verify(mutations, never()).invalidateAnalysis(anyLong());
    }

    @Test
    @DisplayName("자동이체 수취 계좌가 본인 적금·대출이면 계약 id로 연결하고, 증권 입금 여부는 거래 유형으로 정한다")
    void loaderResolvesDestinationsAndSecuritiesDirection() throws Exception {
        when(accounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(account(1L)));
        var contract = instance(SavingsContract.class);
        ReflectionTestUtils.setField(contract, "id", 9L);
        contract.setInstitutionCode("0010001");
        contract.setSourceAccountKey("P01-S-FREE");
        when(savings.findAllOwnedByUserId(OWNER)).thenReturn(List.of(contract));
        var loan = loan(3L, 1L);
        loan.setInstitutionCode("0010001");
        loan.setSourceAccountKey("P01-L001");
        when(loans.findAllOwnedByUserId(OWNER)).thenReturn(List.of(loan));
        when(autoTransfers.findAllOwnedByUserId(OWNER)).thenReturn(List.of(
                autoTransfer(30L, "0010001", "P01-S-FREE"), autoTransfer(31L, "0010001", "P01-L001"),
                autoTransfer(32L, "0010001", "OTHER"), autoTransfer(33L, "9999999", "P01-S-FREE")));
        var sec = instance(SecuritiesAccount.class);
        ReflectionTestUtils.setField(sec, "id", 40L);
        sec.setLinkedBankAccountId(1L);
        when(secAccounts.findAllOwnedByUserId(OWNER)).thenReturn(List.of(sec));
        when(secTxns.findAllOwnedByUserId(OWNER)).thenReturn(List.of(
                securities(41L, "CASH_DEPOSIT"), securities(42L, "CASH_INTEREST"), securities(43L, "DEPOSIT")));

        var input = loader.load(OWNER).input();

        var byId = input.autoTransfers().stream()
                .collect(java.util.stream.Collectors.toMap(ClassifyInput.AutoTransferInfo::id, a -> a));
        assertEquals(9L, byId.get(30L).destinationSavingsContractId());
        assertNull(byId.get(30L).destinationLoanId());
        assertEquals(3L, byId.get(31L).destinationLoanId());
        assertNull(byId.get(31L).destinationSavingsContractId());
        assertNull(byId.get(32L).destinationLoanId());
        assertNull(byId.get(32L).destinationSavingsContractId());
        assertNull(byId.get(33L).destinationSavingsContractId());
        var secById = input.securities().stream()
                .collect(java.util.stream.Collectors.toMap(ClassifyInput.SecuritiesIn::id, s -> s));
        assertTrue(secById.get(41L).inbound());
        assertFalse(secById.get(42L).inbound());
        assertTrue(secById.get(43L).inbound());
        assertEquals(1L, secById.get(41L).linkedBankAccountId());
    }

    private static <T> T instance(Class<T> type) throws Exception {
        var ctor = type.getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static BankAccount account(long id) throws Exception {
        var a = instance(BankAccount.class);
        ReflectionTestUtils.setField(a, "id", id);
        a.setUserId(OWNER);
        a.setInstitutionCode("0010001");
        a.setAccountType("DEMAND_DEPOSIT");
        a.setAccountStatus("ACTIVE");
        a.setIsMinus(false);
        a.setCurrencyCode("KRW");
        return a;
    }

    private static Loan loan(long id, long repayAccount) throws Exception {
        var l = instance(Loan.class);
        ReflectionTestUtils.setField(l, "id", id);
        l.setRepayAccountId(repayAccount);
        return l;
    }

    private static LoanRepayment repayment(long id, long loan, long bankId, long amount) throws Exception {
        var r = instance(LoanRepayment.class);
        ReflectionTestUtils.setField(r, "id", id);
        r.setLoanId(loan);
        r.setBankTransactionId(bankId);
        r.setTransDate(LocalDate.parse("2026-11-15"));
        r.setAmount(amount);
        r.setTransactionType(LoanRepaymentType.REPAYMENT);
        r.setStatus(FinancialTransactionStatus.COMPLETED);
        return r;
    }

    private static BankTransaction bankRow(long id, long account, TransactionDirection direction, long amount,
            TransactionCategory category, ClassificationStatus status, ClassificationSource source,
            Boolean consumption) throws Exception {
        var t = instance(BankTransaction.class);
        ReflectionTestUtils.setField(t, "id", id);
        t.setAccountId(account);
        t.setTransDate(LocalDate.parse("2026-11-15"));
        t.setDirection(direction);
        t.setAmount(amount);
        t.setDedupStatus(DedupStatus.CONFIRMED);
        t.setCategory(category);
        t.setClassificationStatus(status);
        t.setClassificationSource(source);
        t.setConsumptionIncluded(consumption);
        t.setRawTransType("01");
        return t;
    }

    private static CardUsage cardRow(long id, long amount) throws Exception {
        var c = instance(CardUsage.class);
        ReflectionTestUtils.setField(c, "id", id);
        c.setCardId(5L);
        c.setApprovalDate(LocalDate.parse("2026-11-20"));
        c.setAmount(amount);
        c.setStatus(CardUsageStatus.APPROVED);
        c.setDedupStatus(DedupStatus.CONFIRMED);
        c.setCategory(TransactionCategory.NEEDS_CONFIRMATION);
        c.setClassificationStatus(ClassificationStatus.NEEDS_CONFIRMATION);
        c.setClassificationSource(ClassificationSource.SOURCE);
        return c;
    }

    private static AutoTransfer autoTransfer(long id, String org, String key) throws Exception {
        var a = instance(AutoTransfer.class);
        ReflectionTestUtils.setField(a, "id", id);
        a.setSourceAccountId(1L);
        a.setScheduledOrgCode(org);
        a.setDestinationAccountKey(key);
        a.setAmount(300_000L);
        a.setCycleCode("MONTHLY");
        a.setCycleDetailCode("05");
        return a;
    }

    private static SecuritiesTransaction securities(long id, String type) throws Exception {
        var s = instance(SecuritiesTransaction.class);
        ReflectionTestUtils.setField(s, "id", id);
        s.setAccountId(40L);
        s.setTransDate(LocalDate.parse("2026-11-05"));
        s.setTransType(type);
        s.setAmount(100_000L);
        s.setStatus(FinancialTransactionStatus.COMPLETED);
        return s;
    }
}
