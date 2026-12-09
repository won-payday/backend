package com.won.payday.transaction.classify;

import com.won.payday.account.domain.CardUsage;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchType;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.transaction.classify.ClassificationRules.Proposal;
import com.won.payday.transaction.classify.ClassifyInput.BankTxn;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마이데이터 조회 뒤 거래를 자동으로 연결·분류해 저장한다(설계 4장 ②~⑤).
 * 새 연결만 추가하고 기존 연결은 고치거나 지우지 않는다. 분류는 값이 실제로 달라진 행만 고친다.
 * 고객 답(CUSTOMER), 원천 확정(SOURCE+CONFIRMED), 급여 이벤트로 승격된 월급(SALARY+CONFIRMED+RULE) 행은 분류도, 그 행이 들어가는 새 연결도 만들지 않는다.
 */
@Service
@RequiredArgsConstructor
public class TransactionAutoClassifier {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final PaydayUserRepository users;
    private final ClassifyInputLoader loader;
    private final TransactionMatchRepository matches;
    private final SetupMutationService mutations;

    /** matched: 새로 저장한 연결 수, classified: 분류를 바꾼 행 수, changed: 둘 중 하나라도 있었는지. */
    public record Result(int matched, int classified, boolean changed) {}

    /** 고객 잠금을 잡은 조회 트랜잭션 안에서만 호출한다. today는 원천 기준시각의 한국 날짜다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result run(long owner, LocalDate today) {
        users.lockAuthenticatedCustomer(owner).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        var loaded = loader.load(owner);
        var input = loaded.input();
        Set<Long> locked = input.bank().stream()
                .filter(b -> ClassificationRules.isProtected(b.category(), b.classificationSource(), b.classificationStatus()))
                .map(BankTxn::id).collect(Collectors.toSet());
        // 보호 행이 들어가는 연결은 만들지 않는다. 분류도 저장할 연결과 같은 근거로 판단한다.
        List<MatchProposal> proposals = TransactionMatcher.match(input).stream()
                .filter(p -> !locked.contains(p.bankTransactionId()))
                .filter(p -> p.type() != TransactionMatchType.INTERNAL_TRANSFER || !locked.contains(p.targetId()))
                .toList();
        var decisions = ClassificationRules.classify(input, proposals, today);

        if (!proposals.isEmpty()) {
            // 연결 시각은 조회 기준일 0시(KST). 원천 기준시각보다 늦으면 분석 입력이 미래 데이터로 거절된다.
            OffsetDateTime at = today.atStartOfDay(KST).toOffsetDateTime();
            matches.saveAll(proposals.stream().map(p -> TransactionMatch.proposed(p, at)).toList());
        }
        int classified = 0;
        for (var entry : decisions.entrySet()) {
            var ref = entry.getKey();
            if (ref.source() == Source.BANK) {
                var row = loaded.bank().get(ref.id());
                if (row != null && apply(row, entry.getValue())) classified++;
            } else {
                var row = loaded.card().get(ref.id());
                if (row != null && apply(row, entry.getValue())) classified++;
            }
        }
        boolean changed = !proposals.isEmpty() || classified > 0;
        if (changed) {
            matches.flush();
            mutations.invalidateAnalysis(owner);
        }
        return new Result(proposals.size(), classified, changed);
    }

    private static boolean apply(BankTransaction t, Proposal p) {
        if (ClassificationRules.isProtected(t.getCategory(), t.getClassificationSource(), t.getClassificationStatus())
                || same(t.getCategory(), t.getClassificationStatus(), t.getClassificationSource(), p)) return false;
        t.setCategory(p.category());
        t.setClassificationStatus(p.status());
        t.setClassificationSource(p.source());
        t.setConsumptionIncluded(consumption(p));
        return true;
    }

    private static boolean apply(CardUsage t, Proposal p) {
        if (ClassificationRules.isProtected(t.getCategory(), t.getClassificationSource(), t.getClassificationStatus())
                || same(t.getCategory(), t.getClassificationStatus(), t.getClassificationSource(), p)) return false;
        t.setCategory(p.category());
        t.setClassificationStatus(p.status());
        t.setClassificationSource(p.source());
        t.setConsumptionIncluded(consumption(p));
        return true;
    }

    private static boolean same(TransactionCategory category, ClassificationStatus status, ClassificationSource source,
                                Proposal p) {
        return category == p.category() && status == p.status() && source == p.source();
    }

    /** 확정된 고정생활비·포함 변동지출만 소비에 넣고, 그 밖의 확정은 제외, 후보·확인 필요는 미정(null). */
    static Boolean consumption(Proposal p) {
        if (p.status() != ClassificationStatus.CONFIRMED) return null;
        return p.category() == TransactionCategory.FIXED_LIVING || p.category() == TransactionCategory.VARIABLE_INCLUDED;
    }
}
