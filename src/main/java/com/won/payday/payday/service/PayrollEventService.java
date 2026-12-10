package com.won.payday.payday.service;

import static com.won.payday.payday.service.SalaryPrincipalService.KST;
import static com.won.payday.payday.service.SalaryPrincipalService.WOORI_BANK;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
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
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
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
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;

    private record Assessment(Match match, String salaryId, Long owner, Long transactionId, boolean notifyAllowed) {
        static Assessment withoutMatch(Match match) {
            return new Assessment(match, null, null, null, false);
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
        if (result.notifyAllowed()) notifications.insertPendingIfAbsent(result.owner(), result.transactionId(), now);
        // PENDING은 후보 등록이다. 발송 서비스의 성공으로 표시하지 않는다.
        return new Matched(event.eventId(), result.match(), result.salaryId(), false);
    }

    private Assessment assess(Event event) {
        if (event.kind() == Kind.UNKNOWN) return Assessment.withoutMatch(Match.UNCONFIRMED);
        if (event.kind() != Kind.SALARY) return Assessment.withoutMatch(Match.IGNORED);
        var found = accounts.findByInstitutionCodeAndSourceAccountKey(WOORI_BANK, event.accountRef());
        if (found.size() != 1) return Assessment.withoutMatch(Match.UNCONFIRMED);
        var account = found.getFirst();
        long owner = account.getUserId();
        if(resetRegistry!=null)resetRegistry.guardTransaction(owner);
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
                || !SalaryPrincipalService.isSalarySource(txn)
                || !Objects.equals(txn.getAmount(), event.amountKrw())
                || !txn.getTransDate().equals(event.postedAt().atZoneSameInstant(KST).toLocalDate())
                || txn.getTransAt() != null && !txn.getTransAt().isEqual(event.postedAt())
                || !(matchesPayday(txn.getTransDate(), setting)
                    || GeneratedMockPayroll.matches(txn,owner)&&event.eventId().equals(txn.getSourceRowKey()))
                || transactions.hasRelatedReversal(owner, txn.getId())
                || !salaries.isVerifiedSalary(owner, txn.getId()))
            return Assessment.withoutMatch(Match.UNCONFIRMED);
        return new Assessment(Match.MATCHED, txn.getSourceRowKey(), owner, txn.getId(),
                Boolean.TRUE.equals(setting.getSalaryNotificationEnabled())
                        && SetupReceipts.isNewSalary(txn.getTransAt(), setupReceipts.firstCompletedAt(owner)));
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
