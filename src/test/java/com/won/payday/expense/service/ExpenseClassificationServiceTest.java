package com.won.payday.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.account.repository.CardUsageRepository;
import com.won.payday.expense.dto.ExpenseDtos.Category;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.OffsetDateTime;
import java.util.Map;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 모호한 거래 확인 화면의 반복일 표시 규칙만 검증한다. 금액·분류 결과를 바꾸지 않는 표시용 추정이다.
 * TODO: 기대값 팀 확인 필요 — 반복 판단 기준(두 달 이상·같은 통장·같은 상대 또는 메모·같은 금액)은 12/02 검토안이다.
 */
class ExpenseClassificationServiceTest {

    private static BankTransaction tx(long account, long amount, String day, String token, String memo) {
        BankTransaction t = mock(BankTransaction.class);
        when(t.getAccountId()).thenReturn(account);
        when(t.getAmount()).thenReturn(amount);
        when(t.getTransDate()).thenReturn(LocalDate.parse(day));
        when(t.getCounterpartyToken()).thenReturn(token);
        when(t.getMemoMasked()).thenReturn(memo);
        when(t.getDirection()).thenReturn(TransactionDirection.OUT);
        when(t.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(t.getReversalOfId()).thenReturn(null);
        return t;
    }

    @Test
    @DisplayName("같은 메모·금액이 세 달 나가면 가장 자주 나온 날짜를 반복일로 본다")
    void usesMostFrequentDay() {
        var sep = tx(1, 200_000, "2026-09-21", null, "목적 확인 필요");
        var oct = tx(1, 200_000, "2026-10-20", null, "목적 확인 필요");
        var nov = tx(1, 200_000, "2026-11-20", null, "목적 확인 필요");
        assertEquals(20, ExpenseClassificationService.recurringDay(nov, List.of(sep, oct, nov)));
    }

    @Test
    @DisplayName("한 달만 있거나 금액·통장이 다르면 반복으로 보지 않는다")
    void requiresTwoMonthsSameAccountAndAmount() {
        var only = tx(1, 30_000, "2026-11-12", "token-a", null);
        assertNull(ExpenseClassificationService.recurringDay(only, List.of(only)));
        var otherAmount = tx(1, 31_000, "2026-10-12", "token-a", null);
        var otherAccount = tx(2, 30_000, "2026-09-12", "token-a", null);
        assertNull(ExpenseClassificationService.recurringDay(only, List.of(only, otherAmount, otherAccount)));
    }

    @Test
    @DisplayName("상대 토큰이 있으면 메모보다 우선하고 횟수가 같으면 최근 날짜를 쓴다")
    void prefersTokenAndLatestDayOnTie() {
        var oct = tx(1, 30_000, "2026-10-13", "token-a", "메모 A");
        var nov = tx(1, 30_000, "2026-11-12", "token-a", "메모 B");
        assertEquals(12, ExpenseClassificationService.recurringDay(nov, List.of(oct, nov)));
        var otherToken = tx(1, 30_000, "2026-09-12", "token-b", "메모 B");
        assertEquals(12, ExpenseClassificationService.recurringDay(nov, List.of(oct, nov, otherToken)));
    }

    @Test
    @DisplayName("상대와 메모가 모두 없으면 반복 여부를 판단하지 않는다")
    void needsCounterpartyOrMemo() {
        var oct = tx(1, 30_000, "2026-10-12", null, " ");
        var nov = tx(1, 30_000, "2026-11-12", null, null);
        assertNull(ExpenseClassificationService.recurringDay(nov, List.of(oct, nov)));
    }

    private static final long OWNER = 7L;
    private static final OffsetDateTime AS_OF = OffsetDateTime.parse("2026-12-01T00:00:00+09:00");

    /** 실제 엔티티(보호된 생성자)를 만들어 setter가 실제로 상태를 바꾸는지 검증할 수 있게 한다. */
    private static BankTransaction realBank(ClassificationStatus status, TransactionCategory category, Boolean consumption) throws Exception {
        var ctor = BankTransaction.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        BankTransaction t = ctor.newInstance();
        var id = BankTransaction.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(t, 5L);
        t.setAccountId(1L);
        t.setSourceRowKey("row-1");
        t.setTransDate(LocalDate.parse("2026-11-20"));
        t.setAmount(30_000L);
        t.setDirection(TransactionDirection.OUT);
        t.setDedupStatus(DedupStatus.CONFIRMED);
        t.setCategory(category);
        t.setClassificationStatus(status);
        t.setConsumptionIncluded(consumption);
        return t;
    }

    private record Fixture(ExpenseClassificationService service, BankTransactionRepository bank, SetupMutationService mutation, String ref) {}

    private static Fixture fixture(BankTransaction t, ClassificationStatus decisionStatus) {
        return fixture(t, decisionStatus, List.of());
    }

    private static Fixture fixture(BankTransaction t, ClassificationStatus decisionStatus, List<TransactionMatch> links) {
        var verified = mock(VerifiedTransactionReader.class);
        var mydata = mock(MockMydataService.class);
        var bank = mock(BankTransactionRepository.class);
        var card = mock(CardUsageRepository.class);
        var matches = mock(TransactionMatchRepository.class);
        var mutation = mock(SetupMutationService.class);
        var ref = new Ref(Source.BANK, 5L);
        var decision = new TransactionClassificationPolicy.Decision(ref, 1L, t.getTransDate(), t.getCategory(), decisionStatus,
            t.getConsumptionIncluded(), null, null, null, false, false);
        when(verified.read(OWNER)).thenReturn(new VerifiedTransactionReader.Batch(OWNER, "sync-1", AS_OF, List.of(decision)));
        when(mydata.requireVerifiedSync(OWNER)).thenReturn(new MockMydataService.VerifiedSync(OWNER, "sync-1", AS_OF, Map.of()));
        when(matches.findAllOwnedByUserId(OWNER)).thenReturn(links);
        when(bank.findAllOwnedByUserId(OWNER)).thenReturn(List.of(t));
        when(card.findAllOwnedByUserId(OWNER)).thenReturn(List.of());
        var service = new ExpenseClassificationService(verified, mydata, bank, mock(BankAccountRepository.class), card, matches,
            new TransactionClassificationPolicy(), mutation);
        return new Fixture(service, bank, mutation, SetupReferences.ref(OWNER, "bank-txn", 5L));
    }

    @Test
    @DisplayName("고객 답변으로 은행 거래 분류가 바뀌면 classify가 저장한 행의 분류 출처를 CUSTOMER로 기록한다")
    void classifySetsCustomerSource() throws Exception {
        BankTransaction t = realBank(ClassificationStatus.NEEDS_CONFIRMATION, TransactionCategory.NEEDS_CONFIRMATION, null);
        assertEquals(ClassificationSource.SOURCE, t.getClassificationSource());
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);

        f.service().classify(OWNER, f.ref(), Category.VARIABLE_INCLUDED);

        assertEquals(TransactionCategory.VARIABLE_INCLUDED, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
        assertEquals(ClassificationSource.CUSTOMER, t.getClassificationSource());
        verify(f.bank()).saveAndFlush(t);
        verify(f.mutation()).invalidateAnalysis(OWNER);
    }

    @Test
    @DisplayName("이미 같은 값으로 확정된 거래에 같은 답을 하면 저장하지 않고 분류 출처도 바꾸지 않는다")
    void classifyKeepsSourceWhenAnswerUnchanged() throws Exception {
        BankTransaction t = realBank(ClassificationStatus.CONFIRMED, TransactionCategory.VARIABLE_INCLUDED, true);
        var f = fixture(t, ClassificationStatus.CONFIRMED);

        f.service().classify(OWNER, f.ref(), Category.VARIABLE_INCLUDED);

        assertEquals(ClassificationSource.SOURCE, t.getClassificationSource());
        verify(f.bank(), never()).saveAndFlush(any());
        verify(f.mutation(), never()).invalidateAnalysis(anyLong());
    }

    @Test
    @DisplayName("고객 답변으로 카드 이용 분류가 바뀌면 분류 출처를 CUSTOMER로 기록한다")
    void classifySetsCustomerSourceOnCard() {
        CardUsage t = mock(CardUsage.class);
        ExpenseClassificationService.applyCustomerAnswer(t, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED, true);
        verify(t).setClassificationSource(ClassificationSource.CUSTOMER);
    }

    private static BankTransaction incomeCandidate(TransactionCategory suggested) throws Exception {
        BankTransaction t = realBank(ClassificationStatus.CANDIDATE, suggested, null);
        t.setDirection(TransactionDirection.IN);
        return t;
    }

    private static TransactionMatch link(TransactionMatchStatus status) {
        var m = mock(TransactionMatch.class);
        when(m.getBankTransactionId()).thenReturn(5L);
        when(m.getMatchStatus()).thenReturn(status);
        return m;
    }

    @Test
    @DisplayName("입금 후보는 추정값과 입금 선택지로 질문 목록에 나온다")
    void unclearListsCandidatesWithSuggestion() throws Exception {
        var f = fixture(incomeCandidate(TransactionCategory.SALARY), ClassificationStatus.NEEDS_CONFIRMATION);
        var list = f.service().unclear(OWNER);
        assertEquals(1, list.size());
        assertEquals(Category.SALARY, list.getFirst().suggested());
        assertEquals(List.of(Category.SALARY, Category.OTHER_INCOME), list.getFirst().candidateCategories());
    }

    @Test
    @DisplayName("패턴 후보 출금은 추정 카테고리를, 미확인 출금은 null을 추정값으로 낸다")
    void suggestedOnlyForCandidates() throws Exception {
        var candidate = realBank(ClassificationStatus.CANDIDATE, TransactionCategory.FIXED_SAVING, null);
        assertEquals(Category.FIXED_SAVING_INVESTMENT,
            fixture(candidate, ClassificationStatus.NEEDS_CONFIRMATION).service().unclear(OWNER).getFirst().suggested());
        var unsure = realBank(ClassificationStatus.NEEDS_CONFIRMATION, TransactionCategory.NEEDS_CONFIRMATION, null);
        assertNull(fixture(unsure, ClassificationStatus.NEEDS_CONFIRMATION).service().unclear(OWNER).getFirst().suggested());
    }

    @Test
    @DisplayName("추정값이 반복 여부로 고른 선택지에 없으면 맨 앞에 넣고, 그 추정값으로 답할 수 있다")
    void suggestedAlwaysInCandidates() throws Exception {
        // 대출 상환 후보는 회차마다 금액이 달라 반복 출금으로 보지 않아 일회성 선택지가 고정 부채를 빠뜨린다.
        var t = realBank(ClassificationStatus.CANDIDATE, TransactionCategory.FIXED_DEBT, null);
        t.setCounterpartyToken("LOAN");
        t.setAmount(412_000L);
        var older = realBank(ClassificationStatus.CANDIDATE, TransactionCategory.FIXED_DEBT, null);
        var id = BankTransaction.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(older, 4L);
        older.setCounterpartyToken("LOAN");
        older.setAmount(415_000L);
        older.setTransDate(LocalDate.parse("2026-10-20"));
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        when(f.bank().findAllOwnedByUserId(OWNER)).thenReturn(List.of(older, t));

        var item = f.service().unclear(OWNER).getFirst();

        assertNull(item.recurringDay());
        assertEquals(Category.FIXED_DEBT, item.suggested());
        assertEquals(List.of(Category.FIXED_DEBT, Category.VARIABLE_INCLUDED, Category.VARIABLE_EXCLUDED,
            Category.TRANSFER_DUPLICATE), item.candidateCategories());

        f.service().classify(OWNER, f.ref(), Category.FIXED_DEBT);

        assertEquals(TransactionCategory.FIXED_DEBT, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
        assertEquals(ClassificationSource.CUSTOMER, t.getClassificationSource());
    }

    @Test
    @DisplayName("입금 후보를 월급으로 답하면 CUSTOMER 출처로 확정하고 분석을 무효화한다")
    void incomeCandidateConfirmedAsSalary() throws Exception {
        BankTransaction t = incomeCandidate(TransactionCategory.SALARY);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        f.service().classify(OWNER, f.ref(), Category.SALARY);
        assertEquals(TransactionCategory.SALARY, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
        assertEquals(ClassificationSource.CUSTOMER, t.getClassificationSource());
        verify(f.mutation()).invalidateAnalysis(OWNER);
    }

    @Test
    @DisplayName("입금 후보를 추정과 다른 기타 수입으로 확정할 수 있다")
    void incomeCandidateRejectedAsOtherIncome() throws Exception {
        BankTransaction t = incomeCandidate(TransactionCategory.SALARY);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        f.service().classify(OWNER, f.ref(), Category.OTHER_INCOME);
        assertEquals(TransactionCategory.OTHER_INCOME, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
    }

    @Test
    @DisplayName("출금은 월급·기타 수입으로 분류할 수 없다")
    void outflowCannotBeSalary() throws Exception {
        var t = realBank(ClassificationStatus.NEEDS_CONFIRMATION, TransactionCategory.NEEDS_CONFIRMATION, null);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        var e = assertThrows(BusinessException.class, () -> f.service().classify(OWNER, f.ref(), Category.SALARY));
        assertEquals(ErrorCode.INVALID_INPUT, e.getErrorCode());
    }

    @Test
    @DisplayName("입금은 지출 분류로 답할 수 없다")
    void inflowCannotBeExpense() throws Exception {
        var f = fixture(incomeCandidate(TransactionCategory.SALARY), ClassificationStatus.NEEDS_CONFIRMATION);
        var e = assertThrows(BusinessException.class, () -> f.service().classify(OWNER, f.ref(), Category.FIXED_LIVING));
        assertEquals(ErrorCode.INVALID_INPUT, e.getErrorCode());
    }

    @Test
    @DisplayName("후보 출금은 추정과 다른 답으로 확정할 수 있다")
    void candidateOutflowCanTakeDifferentAnswer() throws Exception {
        var t = realBank(ClassificationStatus.CANDIDATE, TransactionCategory.FIXED_LIVING, true);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        f.service().classify(OWNER, f.ref(), Category.VARIABLE_INCLUDED);
        assertEquals(TransactionCategory.VARIABLE_INCLUDED, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
    }

    @Test
    @DisplayName("확정된 월급은 다른 답으로 바꿀 수 없다")
    void confirmedSalaryStillLocked() throws Exception {
        BankTransaction t = incomeCandidate(TransactionCategory.SALARY);
        t.setClassificationStatus(ClassificationStatus.CONFIRMED);
        var f = fixture(t, ClassificationStatus.CONFIRMED);
        var e = assertThrows(BusinessException.class, () -> f.service().classify(OWNER, f.ref(), Category.OTHER_INCOME));
        assertEquals(ErrorCode.CLASSIFICATION_CONFLICT, e.getErrorCode());
    }

    @Test
    @DisplayName("모호한 연결만 있는 미확인 출금도 목록에 나오고 답할 수 있으며 연결은 건드리지 않는다")
    void ambiguousLinkedOutflowIsListedAndAnswerable() throws Exception {
        var t = realBank(ClassificationStatus.NEEDS_CONFIRMATION, TransactionCategory.NEEDS_CONFIRMATION, null);
        var links = List.of(link(TransactionMatchStatus.AMBIGUOUS), link(TransactionMatchStatus.REJECTED));
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION, links);
        assertEquals(1, f.service().unclear(OWNER).size());
        f.service().classify(OWNER, f.ref(), Category.VARIABLE_INCLUDED);
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
        links.forEach(m -> verify(m, never()).setMatchStatus(any()));
    }

    @Test
    @DisplayName("확정·후보 연결이 있는 거래는 질문 목록에서 제외한다")
    void confirmedLinkedOutflowIsExcluded() throws Exception {
        var t = realBank(ClassificationStatus.NEEDS_CONFIRMATION, TransactionCategory.NEEDS_CONFIRMATION, null);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION, List.of(link(TransactionMatchStatus.CANDIDATE)));
        assertEquals(0, f.service().unclear(OWNER).size());
    }

    @Test
    @DisplayName("기타 수입 후보 입금은 질문 목록에 나오지 않는다")
    void otherIncomeCandidateIsNotAQuestion() throws Exception {
        var f = fixture(incomeCandidate(TransactionCategory.OTHER_INCOME), ClassificationStatus.NEEDS_CONFIRMATION);
        assertEquals(0, f.service().unclear(OWNER).size());
    }

    @Test
    @DisplayName("기타 수입 후보 입금도 PUT으로 월급으로 답하면 확정된다")
    void otherIncomeCandidateStillAnswerableAsSalary() throws Exception {
        BankTransaction t = incomeCandidate(TransactionCategory.OTHER_INCOME);
        var f = fixture(t, ClassificationStatus.NEEDS_CONFIRMATION);
        f.service().classify(OWNER, f.ref(), Category.SALARY);
        assertEquals(TransactionCategory.SALARY, t.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, t.getClassificationStatus());
        assertEquals(ClassificationSource.CUSTOMER, t.getClassificationSource());
    }
}
