package com.won.payday.payday.service;

import static com.won.payday.payday.service.SalaryPrincipalService.KST;
import static com.won.payday.payday.service.SalaryPrincipalService.WOORI_BANK;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.notification.repository.PaydayNotificationRepository;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.domain.PayrollEventReceipt;
import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Kind;
import com.won.payday.payday.dto.SalaryDtos.Match;
import com.won.payday.payday.dto.SalaryDtos.Matched;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.payday.repository.PayrollEventReceiptRepository;
import com.won.payday.transaction.classify.PatternRules;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PayrollEventService implements PayrollEvents {
    private final PayrollEventReceiptRepository receipts;
    private final BankAccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final PaydaySettingRepository settings;
    private final MockMydataService mydata;
    private final SalaryPrincipalService salaries;
    private final PaydayNotificationRepository notifications;
    private final Clock clock;
    private final SetupReceipts setupReceipts;
    private final SetupMutationService mutation;

    /** 직전 확정 월급 기준선을 찾으려 훑는 최근 월급 수(규칙 승격분을 건너뛰기 위한 여유). */
    private static final int BASELINE_SCAN = 36;

    /** promote: 접수 성공 후 급여로 저장할 거래. 이미 급여로 확정됐거나 판정 실패면 null. */
    private record Assessment(Match match, String salaryId, Long owner, Long transactionId, boolean notifyAllowed,
                              BankTransaction promote) {
        static Assessment withoutMatch(Match match) {
            return new Assessment(match, null, null, null, false, null);
        }
    }

    @Transactional
    @Override
    public Matched receive(Event event) {
        String key = SetupReceipts.keyHash(event.eventId());
        String fingerprint = SetupReceipts.hash(List.of(event.transactionRef(), event.accountRef(),
                event.payerLabel(), event.postedAt().toInstant().toString(), event.amountKrw(), event.kind().name()));
        var previous = receipts.findByEventKeyHash(key);
        if (previous.isPresent()) return replay(event, fingerprint, previous.orElseThrow());

        var result = assess(event);
        var now = OffsetDateTime.now(clock);
        if (receipts.insertIfAbsent(key, fingerprint, result.match().name(), result.salaryId(), now) == 0)
            return replay(event, fingerprint, receipts.findByEventKeyHash(key).orElseThrow());
        if (result.promote() != null && result.match() == Match.MATCHED) promote(result.owner(), result.promote());
        if (result.notifyAllowed()) notifications.insertPendingIfAbsent(result.owner(), result.transactionId(), now);
        // PENDING은 후보 등록이다. 발송 서비스의 성공으로 표시하지 않는다.
        return new Matched(event.eventId(), result.match(), result.salaryId(), false);
    }

    private Assessment assess(Event event) {
        if (event.kind() != Kind.SALARY && event.kind() != Kind.UNKNOWN) return Assessment.withoutMatch(Match.IGNORED);
        var found = accounts.findByInstitutionCodeAndSourceAccountKey(WOORI_BANK, event.accountRef());
        if (found.size() != 1) return Assessment.withoutMatch(Match.UNCONFIRMED);
        var account = found.getFirst();
        long owner = account.getUserId();
        // 조회 검증에서 이미 고객 존재 확인과 행 잠금을 수행한다.
        var sync = mydata.findVerifiedSyncOrThrowIfUnavailable(owner);
        if (sync.isEmpty() || !PayrollSettingsService.eligible(account, sync.orElseThrow()))
            return Assessment.withoutMatch(Match.UNCONFIRMED);
        var matching = transactions.findOwnedByReference(owner, event.transactionRef());
        var customerSettings = settings.findAllOwnedByUserId(owner);
        if (matching.size() != 1 || customerSettings.size() != 1)
            return Assessment.withoutMatch(Match.UNCONFIRMED);

        var txn = matching.getFirst();
        var setting = customerSettings.getFirst();
        String company = CompanyMatchToken.of(event.payerLabel());
        if (!Objects.equals(txn.getAccountId(), account.getId())
                || !Objects.equals(setting.getSalaryAccountId(), account.getId())
                || !company.equals(setting.getCompanyMatchToken())
                || txn.getCounterpartyToken() != null && !company.equals(txn.getCounterpartyToken())
                || !Objects.equals(txn.getAmount(), event.amountKrw())
                || !txn.getTransDate().equals(event.postedAt().atZoneSameInstant(KST).toLocalDate())
                || txn.getTransAt() != null && !txn.getTransAt().isEqual(event.postedAt())
                || !matchesPayday(txn.getTransDate(), setting)
                || transactions.hasRelatedReversal(owner, txn.getId()))
            return Assessment.withoutMatch(Match.UNCONFIRMED);
        // 종류 미확인 입금이 아직 급여로 확정되지 않았으면 저장 없이 "급여로 확정했다고 가정"하고 판정한다.
        // 실제 저장은 receive에서 접수 기록(insertIfAbsent)이 성공하고 결과가 MATCHED일 때만 한다.
        boolean assumed = event.kind() == Kind.UNKNOWN && !isConfirmedSalary(txn);
        if (assumed) {
            if (!canAssumeSalary(owner, account.getId(), txn)
                    || !SalaryPrincipalService.hasSalaryShape(txn)
                    || !salaries.isVerifiedSalaryIfConfirmed(owner, txn.getId()))
                return Assessment.withoutMatch(Match.UNCONFIRMED);
        } else if (!SalaryPrincipalService.isSalarySource(txn) || !salaries.isVerifiedSalary(owner, txn.getId())) {
            return Assessment.withoutMatch(Match.UNCONFIRMED);
        }
        return new Assessment(Match.MATCHED, txn.getSourceRowKey(), owner, txn.getId(),
                Boolean.TRUE.equals(setting.getSalaryNotificationEnabled())
                        && SetupReceipts.isNewSalary(txn.getTransAt(), setupReceipts.firstCompletedAt(owner)),
                assumed ? txn : null);
    }

    private static boolean isConfirmedSalary(BankTransaction txn) {
        return txn.getCategory() == TransactionCategory.SALARY
                && txn.getClassificationStatus() == ClassificationStatus.CONFIRMED;
    }

    /**
     * 저장하지 않고 종류 미확인 입금을 급여로 올려도 되는지 본다.
     * 직전 확정 월급(원천·고객 확정만, 규칙 승격분 제외)이 없거나 ±10%를 벗어나거나,
     * 고객·원천이 이미 다른 분류로 정한 거래면 false.
     */
    private boolean canAssumeSalary(long owner, long accountId, BankTransaction txn) {
        if (txn.getId() == null || !SalaryPrincipalService.positiveKrw(txn.getAmount())) return false;
        // 고객이 정한 다른 분류와 원천이 이미 확정한 다른 분류는 자동 분류가 바꾸지 않는다.
        if (txn.getClassificationSource() == ClassificationSource.CUSTOMER
                || txn.getClassificationSource() == ClassificationSource.SOURCE
                        && txn.getClassificationStatus() == ClassificationStatus.CONFIRMED) return false;
        // 규칙으로 승격된 월급이 기준선을 끌고 가지 않도록 원천·고객 확정만 기준으로 삼는다.
        var baseline = transactions.findPreviousConfirmedSalaries(owner, accountId, txn.getId(),
                txn.getTransDate(), PageRequest.of(0, BASELINE_SCAN)).stream()
                .filter(t -> t.getClassificationSource() == ClassificationSource.SOURCE
                        || t.getClassificationSource() == ClassificationSource.CUSTOMER)
                .findFirst();
        return baseline.isPresent() && SalaryPrincipalService.positiveKrw(baseline.get().getAmount())
                && PatternRules.withinRatio(txn.getAmount(), baseline.get().getAmount(), 0.10);
    }

    /** 접수 기록이 성공한 급여 판정에만 분류를 저장한다(SALARY, CONFIRMED, RULE, 소비 제외). */
    private void promote(long owner, BankTransaction txn) {
        txn.setCategory(TransactionCategory.SALARY);
        txn.setClassificationStatus(ClassificationStatus.CONFIRMED);
        txn.setClassificationSource(ClassificationSource.RULE);
        txn.setConsumptionIncluded(false);
        transactions.save(txn);
        mutation.invalidateAnalysis(owner);
    }

    private static boolean matchesPayday(LocalDate day, PaydaySetting setting) {
        return PayrollCalendar.matchesPayday(day, setting.getPaydayDayOfMonth(), setting.getPaydayShiftRule());
    }

    private static Matched replay(Event event, String fingerprint, PayrollEventReceipt receipt) {
        if (!fingerprint.equals(receipt.getRequestFingerprint()))
            throw new BusinessException(ErrorCode.EVENT_CONFLICT);
        return new Matched(event.eventId(), receipt.getMatchState(), receipt.getSalaryRef(), false);
    }
}
