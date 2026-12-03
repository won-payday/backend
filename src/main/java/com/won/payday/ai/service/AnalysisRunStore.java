package com.won.payday.ai.service;

import com.won.payday.ai.domain.AnalysisSession;
import com.won.payday.ai.dto.AnalysisRunDtos.*;
import com.won.payday.ai.repository.AnalysisSessionRepository;
import com.won.payday.ai.service.AnalysisRunState.Input;
import com.won.payday.ai.service.AnalysisRunState.Receipt;
import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.payday.service.SalaryPrincipalService;
import com.won.payday.payday.service.SalaryPrincipalService.Principal;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AnalysisRunStore {
    private static final int INITIAL_PLAN_VERSION = 0;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Issue SETUP_CHANGED = new Issue("SETUP_INCOMPLETE", "최신 설정을 확인하고 새 분석을 시작해 주세요.", true);

    private final AnalysisSessionRepository sessions;
    private final PaydayUserRepository users;
    private final SalaryPrincipalService salaries;
    private final BankTransactionRepository transactions;
    private final OnboardingService onboarding;
    private final JdbcTemplate jdbc;
    private final Duration idleTtl;
    private final Duration absoluteTtl;
    private final Duration workTtl;

    public AnalysisRunStore(AnalysisSessionRepository sessions, PaydayUserRepository users,
                            SalaryPrincipalService salaries, BankTransactionRepository transactions,
                            OnboardingService onboarding, JdbcTemplate jdbc,
                            @Value("${payday.analysis.idle-ttl:PT30M}") Duration idleTtl,
                            @Value("${payday.analysis.absolute-ttl:PT2H}") Duration absoluteTtl,
                            @Value("${payday.analysis.work-ttl:PT3M}") Duration workTtl) {
        if (workTtl.isNegative() || workTtl.isZero() || idleTtl.compareTo(workTtl) < 0
                || absoluteTtl.compareTo(idleTtl) < 0)
            throw new IllegalArgumentException("분석 TTL 설정이 올바르지 않습니다.");
        this.sessions = sessions;
        this.users = users;
        this.salaries = salaries;
        this.transactions = transactions;
        this.onboarding = onboarding;
        this.jdbc = jdbc;
        this.idleTtl = idleTtl;
        this.absoluteTtl = absoluteTtl;
        this.workTtl = workTtl;
    }

    public record Created(Session response, boolean newSession) {}
    public record Lease(long owner, UUID id, long revision, long lockVersion, UUID token) {}
    public record Started(Run response, Lease lease) {}

    @Transactional
    public Created create(long owner, String requestKey, SessionInput request) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        Principal principal = requirePrincipal(owner, request.salaryId(), request.principalKrw());
        String salaryId = transactions.findOwnedById(principal.depositTxnId(), owner)
                .orElseThrow(() -> error(ErrorCode.NOT_FOUND)).getSourceRowKey();
        var session = sessions.lockOwnedByDeposit(principal.depositTxnId(), owner).orElse(null);
        OffsetDateTime now = now();
        String fingerprint = SetupReceipts.hash(List.of(principal.depositTxnId(), request.principalKrw()));
        checkCreateKeyScope(owner, key, session, now);
        if (session != null && !session.getExpiresAt().isAfter(now)) {
            sessions.delete(session);
            sessions.flush();
            session = null;
        }
        boolean created = session == null;
        var input = new Input(salaryId, principal.unallocatedKrw());
        AnalysisRunState state;
        if (created) {
            session = AnalysisSession.create(owner, principal.depositTxnId(), principal.selectedKrw(),
                    now, now.plus(idleTtl), now.plus(absoluteTtl));
            state = AnalysisRunState.draft(input, null);
        } else {
            state = read(session);
            var receipt = checkedReceipt(state.createReceipts().get(key), fingerprint, session.getDataVersion());
            if (receipt != null) return new Created(session(session, state), false);
            if (activeWork(session, now)) throw error(ErrorCode.RUN_ALREADY_RUNNING);
            if (state.input() == null || state.setupInvalidated()
                    || session.getPrincipalAmount() != principal.selectedKrw()) {
                session.setPrincipalAmount(principal.selectedKrw());
                session.setDataVersion(Math.incrementExact(session.getDataVersion()));
                session.setStatus(AnalysisSessionStatus.RUNNING);
                clearLease(session);
                state = AnalysisRunState.draft(input, state);
                touch(session, now);
            }
        }
        state.createReceipts().put(key, new Receipt(fingerprint, session.getDataVersion()));
        session.setSessionData(JSON.writeValueAsString(state));
        return new Created(session(sessions.saveAndFlush(session), state), created);
    }

    @Transactional
    public Started start(long owner, UUID id, String requestKey, RunInput request) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        var state = read(session);
        String fingerprint = SetupReceipts.hash(List.of(id, request.planVersion()));
        Receipt receipt = checkedReceipt(state.startReceipts().get(key), fingerprint, session.getDataVersion());
        if (state.setupInvalidated() || state.input() == null || request.planVersion() != INITIAL_PLAN_VERSION)
            throw error(ErrorCode.STALE_VERSION);
        OffsetDateTime checkTime = now();
        if (receipt != null && (activeWork(session, checkTime) || session.getStatus() != AnalysisSessionStatus.RUNNING))
            return new Started(run(session, state), null);
        if (activeWork(session, checkTime)) throw error(ErrorCode.RUN_ALREADY_RUNNING);
        if (session.getStatus() == AnalysisSessionStatus.READY || session.getStatus() == AnalysisSessionStatus.NEEDS_INPUT)
            return new Started(run(session, state), null);
        Principal principal = requirePrincipal(owner, state.input().salaryId(), session.getPrincipalAmount());
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw())
            throw error(ErrorCode.STALE_VERSION);
        OffsetDateTime now = now();
        requireLive(session, now);
        state.startReceipts().put(key, new Receipt(fingerprint, session.getDataVersion()));
        state = state.withIssue(null);
        UUID token = UUID.randomUUID();
        session.setStatus(AnalysisSessionStatus.RUNNING);
        touch(session, now);
        session.setWorkToken(token);
        session.setWorkExpiresAt(earlier(now.plus(workTtl), session.getExpiresAt()));
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return new Started(run(session, state),
                new Lease(owner, id, session.getDataVersion(), session.getLockVersion(), token));
    }

    @Transactional(readOnly = true)
    public Run get(long owner, UUID id) {
        var session = sessions.findOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        return run(session, read(session));
    }

    @Transactional
    public boolean stop(Lease lease, Issue issue, AnalysisSessionStatus status) {
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        OffsetDateTime now = now();
        if (session == null || !session.getExpiresAt().isAfter(now) || !activeWork(session, now)
                || !Objects.equals(session.getWorkToken(), lease.token()) || session.getDataVersion() != lease.revision()
                || session.getLockVersion() != lease.lockVersion()) return false;
        var state = read(session);
        session.setSessionData(JSON.writeValueAsString(state.withIssue(issue)));
        session.setStatus(status);
        clearLease(session);
        touch(session, now);
        sessions.flush();
        return true;
    }

    private void checkCreateKeyScope(long owner, String key, AnalysisSession session, OffsetDateTime now) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM analysis_session
                  WHERE user_id=? AND expires_at>? AND id IS DISTINCT FROM ?
                    AND jsonb_exists(session_data->'createReceipts', ?))
                """, Boolean.class, owner, now, session == null ? null : session.getId(), key);
        if (Boolean.TRUE.equals(exists)) throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
    }

    private Principal requirePrincipal(long owner, String salaryId, long amount) {
        if (!onboarding.entry(owner).completed()) throw error(ErrorCode.SETUP_INCOMPLETE);
        try {
            return salaries.requirePrincipal(owner, salaryId, amount);
        } catch (BusinessException e) {
            throw switch (e.getErrorCode()) {
                case INSUFFICIENT_FUNDS -> error(ErrorCode.EXCEEDS_AVAILABLE);
                case SALARY_ALREADY_PLANNED -> error(ErrorCode.DUPLICATE_PLAN);
                default -> e;
            };
        }
    }

    private void lockCustomer(long owner) {
        users.lockAuthenticatedCustomer(owner).orElseThrow(() -> error(ErrorCode.UNAUTHORIZED));
    }

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs, n) -> rs.getObject(1, OffsetDateTime.class));
    }

    private void touch(AnalysisSession session, OffsetDateTime now) {
        session.setUpdatedAt(now);
        session.setExpiresAt(earlier(now.plus(idleTtl), session.getAbsoluteExpiresAt()));
    }

    private static OffsetDateTime earlier(OffsetDateTime a, OffsetDateTime b) {
        return a.isBefore(b) ? a : b;
    }

    private static boolean activeWork(AnalysisSession session, OffsetDateTime now) {
        return session.getWorkToken() != null && session.getWorkExpiresAt().isAfter(now);
    }

    private static void clearLease(AnalysisSession session) {
        session.setWorkToken(null);
        session.setWorkExpiresAt(null);
    }

    private static void requireLive(AnalysisSession session, OffsetDateTime now) {
        if (!session.getExpiresAt().isAfter(now)) throw unavailable();
    }

    private static Receipt checkedReceipt(Receipt receipt, String fingerprint, long revision) {
        if (receipt != null) {
            if (!receipt.fingerprint().equals(fingerprint)) throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
            if (receipt.revision() != revision) throw error(ErrorCode.STALE_VERSION);
        }
        return receipt;
    }

    private static Session session(AnalysisSession entity, AnalysisRunState state) {
        return new Session(entity.getId(), state.input().salaryId(), entity.getPrincipalAmount(),
                state.input().unallocatedKrw(), INITIAL_PLAN_VERSION, "DRAFT", null, entity.getExpiresAt());
    }

    private static Run run(AnalysisSession entity, AnalysisRunState state) {
        UUID id = entity.getId();
        Issue issue = state.setupInvalidated() ? SETUP_CHANGED : state.issue();
        String runState = state.setupInvalidated() ? "NEEDS_REANALYSIS" : entity.getStatus().name();
        if (state.snapshotId() == null) throw unavailable();
        return new Run(id, INITIAL_PLAN_VERSION, entity.getDataVersion(), state.snapshotId(), null,
                "ANALYZE", runState, entity.getDataVersion() > 1 ? "REANALYSIS" : "INITIAL", true, id,
                null, null, List.of(), null, issue == null ? List.of() : List.of(issue), entity.getExpiresAt());
    }

    private static AnalysisRunState read(AnalysisSession session) {
        return JSON.readValue(session.getSessionData(), AnalysisRunState.class);
    }

    private static BusinessException unavailable() {
        return error(ErrorCode.RUN_NOT_AVAILABLE);
    }

    private static BusinessException error(ErrorCode code) {
        return new BusinessException(code);
    }
}
