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
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.payday.service.SalaryPrincipalService;
import com.won.payday.payday.service.SalaryPrincipalService.Principal;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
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
    private static final Issue SETUP_CHANGED = new Issue("SETUP_INCOMPLETE", "최신 금융정보와 설정을 확인하고 새 분석을 시작해 주세요.", true);

    private final AnalysisSessionRepository sessions;
    private final PaydayUserRepository users;
    private final SalaryPrincipalService salaries;
    private final BankTransactionRepository transactions;
    private final OnboardingService onboarding;
    private final JdbcTemplate jdbc;
    private final MockMydataService mydata;
    private final Duration idleTtl;
    private final Duration absoluteTtl;
    private final Duration workTtl;

    public AnalysisRunStore(AnalysisSessionRepository sessions, PaydayUserRepository users,
                            SalaryPrincipalService salaries, BankTransactionRepository transactions,
                            OnboardingService onboarding, JdbcTemplate jdbc, MockMydataService mydata,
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
        this.mydata = mydata;
        this.idleTtl = idleTtl;
        this.absoluteTtl = absoluteTtl;
        this.workTtl = workTtl;
    }

    public record Created(Session response, boolean newSession) {}
    public record Lease(long owner, UUID id, long revision, long lockVersion, UUID token) {}
    public record Started(Run response, Lease lease) {}
    public record OpinionLease(long owner, UUID id, long revision, UUID snapshotId,
                               String candidateId, String opponentRole, UUID token) {}
    public record OpinionStarted(Run response, OpinionLease lease) {}
    record OpinionWork(OpinionLease lease, AnalysisWorkflow.Published result, AnalysisWorkflow.Draft meeting,
                       AnalysisOpinionState.Entry entry) {}
    record Work(Lease lease, long deposit, long budget, UUID snapshot, V5References.Saved aliases,
                AnalysisWorkflow.Draft meeting, AnalysisQuestionState questions) {
        Work(Lease lease, long deposit, long budget, UUID snapshot, V5References.Saved aliases, AnalysisWorkflow.Draft meeting) {
            this(lease, deposit, budget, snapshot, aliases, meeting, AnalysisQuestionState.empty());
        }
    }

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
            state = currentState(owner, session, now);
            var receipt = checkedReceipt(state.createReceipts().get(key), fingerprint, session.getDataVersion());
            if (receipt != null && !state.setupInvalidated()) return new Created(session(session, state), false);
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
        var state = currentState(owner, session, now());
        String fingerprint = SetupReceipts.hash(List.of(id, request.planVersion()));
        Receipt receipt = checkedReceipt(state.startReceipts().get(key), fingerprint, session.getDataVersion());
        if (state.setupInvalidated() || state.input() == null || request.planVersion() != INITIAL_PLAN_VERSION
                || (request.revision() == null ? 1L : request.revision()) != session.getDataVersion().longValue())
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
        // 같은 접수 키의 재전송은 위에서 반환된다. 새 키의 명시적 FAILED 재시도만
        // 종료된 CALC 단계를 초기화하고, 단순 작업권 교체는 저장한 한도를 유지한다.
        if (receipt == null && session.getStatus() == AnalysisSessionStatus.FAILED
                && state.issue() != null && state.issue().retryable())
            state = state.retryFailedCalculations();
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

    /** 고객→세션 잠금 안에서 현재 질문·원금·조회 버전과 멱등 영수증을 검증한다. */
    @Transactional
    public Started answer(long owner, UUID id, String questionId, String requestKey, AnswerInput input) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        var state = currentState(owner, session, now());
        if (state.setupInvalidated() || state.input() == null) throw error(ErrorCode.STALE_VERSION);
        String fingerprint = SetupReceipts.hash(List.of(id, questionId, input));
        var receipt = checkedReceipt(state.questions().receipts().get(key), fingerprint, session.getDataVersion());
        if (receipt != null) return new Started(run(session, state), null);
        var pending = state.questions().pending();
        if (session.getStatus() != AnalysisSessionStatus.NEEDS_INPUT || pending == null
                || !pending.question().questionId().equals(questionId)
                || input.revision() != session.getDataVersion()
                || pending.revision() != session.getDataVersion()
                || !Objects.equals(input.factPackVersion(), pending.factPackVersion()))
            throw error(ErrorCode.STALE_VERSION);
        var principal = requirePrincipal(owner, state.input().salaryId(), session.getPrincipalAmount());
        var proof = mydata.requireVerifiedSync(owner);
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw()
                || !state.questions().matches(proof.syncId(), proof.sourceAsOf()))
            throw error(ErrorCode.STALE_VERSION);
        Long amount = pending.resolve(input);
        boolean changed = pending.global() && amount != null;
        OffsetDateTime time = now();
        requireLive(session, time);
        if (changed) session.setDataVersion(Math.incrementExact(session.getDataVersion()));
        var next = state.questions().answered(pending, amount, input.answerType(), key,
                new Receipt(fingerprint, session.getDataVersion()), changed);
        state = state.withQuestions(next, changed);
        session.setStatus(AnalysisSessionStatus.RUNNING);
        touch(session, time);
        UUID token = UUID.randomUUID();
        session.setWorkToken(token);
        session.setWorkExpiresAt(earlier(time.plus(workTtl), session.getExpiresAt()));
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return new Started(run(session, state),
                new Lease(owner, id, session.getDataVersion(), session.getLockVersion(), token));
    }

    /** 검증된 서버 질문 한 개만 공개한다. 이전 작업권이나 다른 조회의 질문은 저장하지 않는다. */
    @Transactional
    public boolean pauseQuestion(Lease lease, String syncId, V5References.Saved aliases,
                                 AnalysisQuestionState.Pending question) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        if (!currentWorker(session, lease, now())) return false;
        var state = read(session);
        var principal = requirePrincipal(lease.owner(), state.input().salaryId(), session.getPrincipalAmount());
        var proof = mydata.requireVerifiedSync(lease.owner());
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw()
                || aliases == null || aliases.owner() != lease.owner() || !aliases.runId().equals(lease.id())
                || aliases.version() != lease.revision() || question.revision() != lease.revision()
                || !Objects.equals(syncId, proof.syncId()) || !question.matches(syncId, proof.sourceAsOf())
                || !aliases.asOf().isEqual(proof.sourceAsOf())
                || !state.questions().matches(syncId, proof.sourceAsOf())
                || state.questions().pending() != null)
            throw error(ErrorCode.STALE_VERSION);
        OffsetDateTime time = now();
        if (!currentWorker(session, lease, time)) return false;
        state = state.withMeeting(aliases, state.meeting()).withQuestions(state.questions().withPending(question), false);
        session.setSessionData(JSON.writeValueAsString(state));
        session.setStatus(AnalysisSessionStatus.NEEDS_INPUT);
        clearLease(session);
        touch(session, time);
        sessions.flush();
        return true;
    }

    /** 고객과 세션을 잠근 뒤 요청 조합 및 멱등 영수증을 확인한다. READY는 변경하지 않는다. */
    @Transactional
    public OpinionStarted requestOpinion(long owner, UUID id, String requestKey, OpinionInput input) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id,owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session,time);
        var state = currentState(owner,session,time);
        String fingerprint = SetupReceipts.hash(List.of(id,input));
        var receipt = checkedReceipt(state.opinions().receipts().get(key),fingerprint,session.getDataVersion());
        if (state.setupInvalidated() || input.revision()!=session.getDataVersion()
                || input.planVersion()!=INITIAL_PLAN_VERSION) throw error(ErrorCode.STALE_VERSION);
        var result = state.published();
        if (session.getStatus()!=AnalysisSessionStatus.READY || result==null)
            throw error(ErrorCode.RUN_NOT_READY);
        if (input.factPackVersion()!=result.version()) throw error(ErrorCode.STALE_VERSION);
        var target = result.candidates().stream().filter(c -> input.candidateId().equals(c.get("candidateId")))
                .findFirst().orElseThrow(() -> error(ErrorCode.INVALID_CANDIDATE));
        if (input.opponentRole().equals(target.get("role"))) throw error(ErrorCode.INVALID_OPPONENT);
        requireOpinionPrincipal(owner,session,state);
        time = now();
        requireLive(session,time);
        if (pastExecution(result,time)) throw error(ErrorCode.STALE_VERSION);
        var opinions = state.opinions();
        var entry = opinions.find(input.candidateId(),input.opponentRole());
        if (receipt != null) return new OpinionStarted(run(session,state),null);
        opinions = opinions.receipt(key,new Receipt(fingerprint,session.getDataVersion()));
        if (entry != null && (entry.reply()!=null || entry.active(time))) {
            state = state.withOpinions(opinions);
            session.setSessionData(JSON.writeValueAsString(state));
            sessions.flush();
            return new OpinionStarted(run(session,state),null);
        }
        if (entry == null) entry = new AnalysisOpinionState.Entry(input.candidateId(),input.opponentRole(),
                null,null,null,null,null,null);
        UUID token = UUID.randomUUID();
        touch(session,time);
        entry = entry.renew(token,earlier(time.plus(workTtl),session.getExpiresAt()));
        state = state.withOpinions(opinions.replace(entry));
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return new OpinionStarted(run(session,state),new OpinionLease(owner,id,session.getDataVersion(),
                state.snapshotId(),input.candidateId(),input.opponentRole(),token));
    }

    private void requireOpinionPrincipal(long owner, AnalysisSession session, AnalysisRunState state) {
        var principal = requirePrincipal(owner,state.input().salaryId(),session.getPrincipalAmount());
        if (principal.depositTxnId()!=session.getDepositTxnId()
                || principal.unallocatedKrw()!=state.input().unallocatedKrw()) throw error(ErrorCode.STALE_VERSION);
    }

    private AnalysisRunState currentOpinion(AnalysisSession session, OpinionLease lease, OffsetDateTime time) {
        if (session==null || !session.getExpiresAt().isAfter(time)
                || session.getStatus()!=AnalysisSessionStatus.READY || session.getDataVersion()!=lease.revision()) return null;
        var state = currentState(lease.owner(),session,time);
        if (state.setupInvalidated() || state.published()==null || !Objects.equals(state.snapshotId(),lease.snapshotId()))
            return null;
        var entry = state.opinions().find(lease.candidateId(),lease.opponentRole());
        if (entry==null || !entry.active(time) || !Objects.equals(entry.token(),lease.token())) return null;
        try { requireOpinionPrincipal(lease.owner(),session,state); }
        catch (BusinessException invalid) { return null; }
        var after = now();
        return session.getExpiresAt().isAfter(after) && entry.active(after)
                && !pastExecution(state.published(),after) ? state : null;
    }

    /** 쌍별 토큰을 다시 검증하고 다음 모델 호출 직전에 기한을 갱신한다. */
    @Transactional
    public OpinionWork opinionWork(OpinionLease lease) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(),lease.owner()).orElse(null);
        var state = currentOpinion(session,lease,now());
        if (state==null) return null;
        var time = now();
        var entry = state.opinions().find(lease.candidateId(),lease.opponentRole());
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)) return null;
        touch(session,time);
        entry = entry.renew(lease.token(),earlier(time.plus(workTtl),session.getExpiresAt()));
        state = state.withOpinions(state.opinions().replace(entry));
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return new OpinionWork(lease,state.published(),state.meeting(),entry);
    }

    /** 응답 저장은 짧은 행 잠금 안에서 순번을 배정한다. 다른 쌍의 결과를 덮지 않는다. */
    @Transactional
    public boolean publishOpinion(OpinionLease lease, AnalysisOpinionProjection.Proposed proposed) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(),lease.owner()).orElse(null);
        var state = currentOpinion(session,lease,now());
        if (state==null) return false;
        var time = now();
        var entry = state.opinions().find(lease.candidateId(),lease.opponentRole());
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)) return false;
        var result = state.published();
        var target = result.candidates().stream().filter(c -> lease.candidateId().equals(c.get("candidateId")))
                .findFirst().orElseThrow();
        var frozen = proposed.speech();
        boolean challenge = entry.challenge()==null;
        String role = challenge ? lease.opponentRole() : (String)target.get("role");
        String stage = challenge ? "challenge" : "reply";
        Object reference = challenge ? result.speeches().stream()
                .filter(s -> lease.candidateId().equals(s.get("candidateId"))).findFirst().orElseThrow().get("messageId")
                : entry.challenge().get("messageId");
        var existing = state.opinions().speeches(result.speeches());
        int seq = existing.size()+1;
        if (!stage.equals(frozen.get("stage")) || !role.equals(AnalysisWorkflow.role(frozen.get("speaker")))
                || !Objects.equals(reference,frozen.get("responds_to")) || proposed.topicId()==null
                || !(frozen.get("turn_no") instanceof Number turn) || turn.intValue()!=(challenge?4:5)
                || !List.of(proposed.topicId()+"-"+stage).equals(frozen.get("evidence_ids"))
                || proposed.summary()==null || proposed.summary().isBlank() || proposed.source()==null
                || !challenge && !Objects.equals(entry.topicId(),proposed.topicId())
                || !(frozen.get("speech_id") instanceof String messageId) || messageId.isBlank()
                || existing.stream().anyMatch(s -> messageId.equals(s.get("messageId")))
                || !(frozen.get("text") instanceof String message) || message.isBlank()
                || message.codePointCount(0,message.length())>120 || seq>15)
            throw new IllegalStateException("의견 결과 저장 조건 불일치");
        String speakerCandidate = (String)result.candidates().stream().filter(c -> role.equals(c.get("role")))
                .findFirst().orElseThrow().get("candidateId");
        Map<String,Object> speech = V5ReservationProjection.row("messageId",messageId,"seq",seq,"role",role,
                "stage",stage.toUpperCase(java.util.Locale.ROOT),"message",message,"replyToMessageIds",List.of(reference),
                "candidateId",speakerCandidate,"evidenceSummaries",List.of(proposed.summary()));
        touch(session,time);
        var next = entry.accept(speech,proposed.topicId(),proposed.source(),earlier(time.plus(workTtl),session.getExpiresAt()));
        session.setSessionData(JSON.writeValueAsString(state.withOpinions(state.opinions().replace(next))));
        sessions.flush();
        return true;
    }

    @Transactional
    public boolean failOpinion(OpinionLease lease, Issue issue) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(),lease.owner()).orElse(null);
        var state = currentOpinion(session,lease,now());
        if (state==null) return false;
        var time = now();
        var entry = state.opinions().find(lease.candidateId(),lease.opponentRole());
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)) return false;
        touch(session,time);
        session.setSessionData(JSON.writeValueAsString(state.withOpinions(state.opinions().replace(entry.fail(issue)))));
        sessions.flush();
        return true;
    }

    @Transactional
    public Run get(long owner, UUID id) {
        lockCustomer(owner);
        var session = sessions.findOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        return run(session, currentState(owner, session, now()));
    }

    @Transactional
    public Candidates candidates(long owner, UUID id) {
        lockCustomer(owner);
        var session = sessions.findOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        var result = currentState(owner, session, now()).published();
        if (session.getStatus() != AnalysisSessionStatus.READY || result == null
                || result.version() != session.getDataVersion()
                || !AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()))
            throw error(ErrorCode.RUN_NOT_READY);
        return new Candidates(id, session.getDataVersion(), result.version(), result.candidates());
    }

    @Transactional(readOnly = true)
    public Work work(Lease lease) {
        var session = sessions.findOwnedById(lease.id(), lease.owner()).orElse(null);
        if (!ownsWork(session, lease, now())) return null;
        var state = read(session);
        return new Work(lease, session.getDepositTxnId(), session.getPrincipalAmount(), state.snapshotId(),
                state.aliases(), state.meeting(), state.questions());
    }

    @Transactional
    public Lease checkpoint(Lease lease, V5References.Saved aliases, AnalysisWorkflow.Draft draft) {
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        OffsetDateTime time = now();
        if (!currentWorker(session, lease, time)) return null;
        session.setSessionData(JSON.writeValueAsString(read(session).withMeeting(aliases, draft)));
        touch(session, time);
        session.setWorkExpiresAt(earlier(time.plus(workTtl), session.getExpiresAt()));
        sessions.flush();
        return new Lease(lease.owner(), lease.id(), lease.revision(), session.getLockVersion(), lease.token());
    }

    @Transactional
    public void publish(Lease lease, String syncId, V5References.Saved aliases, AnalysisWorkflow.Published result) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        if (!currentWorker(session, lease, now()) || result.version() != lease.revision() || !syncId.equals(result.syncId())) return;
        // 현재 작업의 결과가 완성되지 않은 것은 고객 입력 오류가 아닌 내부 상태 오류다.
        if (!AnalysisWorkflow.openingsComplete(result.candidates(), result.speeches()))
            throw new IllegalStateException("첫 발표 완료 결과 저장 조건 불일치");
        var state = read(session);
        var principal = requirePrincipal(lease.owner(), state.input().salaryId(), session.getPrincipalAmount());
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw()
                || !mydata.requireVerifiedSync(lease.owner()).syncId().equals(syncId)) throw error(ErrorCode.STALE_VERSION);
        var time = now();
        if (!currentWorker(session, lease, time)) return;
        if (pastExecution(result, time)) throw error(ErrorCode.STALE_VERSION);
        session.setSessionData(JSON.writeValueAsString(state.withResult(aliases, result)));
        session.setStatus(AnalysisSessionStatus.READY);
        clearLease(session);
        touch(session, time);
    }

    /** 부족액은 동일 고객·원금·조회 버전의 검산 결과일 때만 저장한다. */
    @Transactional
    public boolean stopShortfall(Lease lease, String syncId, V5References.Saved aliases,
                                 AnalysisFinancialInputs.BudgetShortfall shortfall) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        if (!currentWorker(session, lease, now())) return false;
        var state = read(session);
        var principal = requirePrincipal(lease.owner(), state.input().salaryId(), session.getPrincipalAmount());
        var proof = mydata.requireVerifiedSync(lease.owner());
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw()
                || shortfall.selectedKrw() != session.getPrincipalAmount()
                || aliases == null || !Objects.equals(syncId, proof.syncId())
                || !proof.sourceAsOf().isEqual(aliases.asOf())) throw error(ErrorCode.STALE_VERSION);
        OffsetDateTime time = now();
        if (!currentWorker(session, lease, time)) return false;
        var issue = new Issue(ErrorCode.INSUFFICIENT_FUNDS.getCode(),
                "필수 배정액이 선택한 월급 원금보다 큽니다.", false, shortfall.amountKrw());
        session.setSessionData(JSON.writeValueAsString(state.withMeeting(aliases, null).withIssue(issue)));
        session.setStatus(AnalysisSessionStatus.BLOCKED);
        clearLease(session);
        touch(session, time);
        sessions.flush();
        return true;
    }

    @Transactional
    public boolean stop(Lease lease, Issue issue, AnalysisSessionStatus status) {
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        OffsetDateTime now = now();
        if (!currentWorker(session, lease, now)) return false;
        var state = read(session);
        session.setSessionData(JSON.writeValueAsString(state.withIssue(issue)));
        session.setStatus(status);
        clearLease(session);
        touch(session, now);
        sessions.flush();
        return true;
    }

    private AnalysisRunState currentState(long owner, AnalysisSession session, OffsetDateTime time) {
        var state = read(session);
        // 이전 고정 9턴 세션은 새 계약의 READY 또는 부분 발표로 재사용하지 않는다.
        if (state.meeting()!=null && (state.meeting().history().size()>AnalysisWorkflow.OPENING_COUNT
                || state.meeting().speeches().size()>AnalysisWorkflow.OPENING_COUNT)) return state.invalidated();
        if (state.questions().hasHistory() || state.meeting()!=null) {
            var proof = mydata.findVerifiedSync(owner);
            var draft=state.meeting();
            if (proof.isEmpty() || !state.questions().matches(proof.get().syncId(), proof.get().sourceAsOf())
                    || draft!=null && (!draft.syncId().equals(proof.get().syncId())
                        || !draft.asOf().isEqual(proof.get().sourceAsOf())))
                return state.invalidated();
        }
        if (session.getStatus() != AnalysisSessionStatus.READY) return state;
        var result = state.published();
        if (result == null || result.version()!=session.getDataVersion()
                || !AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches())
                || pastExecution(result, time)) return state.invalidated();
        // 이전 세션은 발언 체크포인트에 조회 ID를 보관했다.
        String syncId = result.syncId() != null ? result.syncId() : state.meeting() == null ? null : state.meeting().syncId();
        var proof = mydata.findVerifiedSync(owner);
        if (proof.isEmpty() || !proof.get().syncId().equals(syncId)
                || !proof.get().sourceAsOf().isEqual(result.dataAsOf())) return state.invalidated();
        return state;
    }

    static boolean pastExecution(AnalysisWorkflow.Published result, OffsetDateTime now) {
        var today = now.atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        return result.candidates().stream().flatMap(c -> AnalysisCandidateVerifier.rows(c.get("lines")).stream())
                .filter(line -> !"KEEP".equals(line.get("timing")))
                .map(line -> (String) line.get("executionDate")).filter(Objects::nonNull)
                .map(java.time.LocalDate::parse).anyMatch(day -> day.isBefore(today));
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
        return session.getWorkToken() != null && session.getWorkExpiresAt() != null && session.getWorkExpiresAt().isAfter(now);
    }

    private static boolean ownsWork(AnalysisSession session, Lease lease, OffsetDateTime now) {
        return currentWorker(session, lease, now);
    }

    // 작업 기한 뒤에도 인계되지 않은 토큰만 행 잠금 안에서 결과를 저장할 수 있다.
    private static boolean currentWorker(AnalysisSession session, Lease lease, OffsetDateTime now) {
        return session != null && session.getStatus() == AnalysisSessionStatus.RUNNING && session.getExpiresAt().isAfter(now)
                && activeWork(session, now) && Objects.equals(session.getWorkToken(), lease.token()) && session.getDataVersion() == lease.revision()
                && session.getLockVersion() == lease.lockVersion();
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
                state.input().unallocatedKrw(), INITIAL_PLAN_VERSION, entity.getDataVersion(), "DRAFT", null, entity.getExpiresAt());
    }

    private Run run(AnalysisSession entity, AnalysisRunState state) {
        UUID id = entity.getId();
        Issue issue = state.setupInvalidated() ? SETUP_CHANGED : state.issue();
        String runState = state.setupInvalidated() ? "NEEDS_REANALYSIS" : entity.getStatus().name();
        if (state.snapshotId() == null) throw unavailable();
        var progress = state.published();
        var meeting = state.meeting();
        String phase = progress != null ? "COMPLETE" : meeting != null && meeting.validated().size() == 3 ? "MEETING"
                : meeting != null && meeting.commonAccepted() ? "PREPARE" : "ANALYZE";
        Long version = progress != null ? Long.valueOf(progress.version())
                : meeting == null || !meeting.commonAccepted() ? null : Long.valueOf(meeting.version());
        var asOf = progress != null ? progress.dataAsOf() : meeting == null ? null : meeting.asOf();
        var speeches = progress != null ? state.opinions().speeches(progress.speeches()) : meeting == null ? List.of() : meeting.speeches();
        var opinions = progress != null ? state.opinions().views(now()) : List.<Opinion>of();
        var pending = "NEEDS_INPUT".equals(runState) ? state.questions().pending() : null;
        if (pending != null) {
            phase = "common".equals(pending.asker()) ? "ANALYZE" : "PREPARE";
            version = pending.factPackVersion();
            asOf = pending.asOf();
        }
        return new Run(id, INITIAL_PLAN_VERSION, entity.getDataVersion(), state.snapshotId(),
                version, phase, runState,
                entity.getDataVersion() > 1 ? "REANALYSIS" : "INITIAL", true, id,
                asOf, pending == null ? null : pending.question(), speeches,
                null, issue == null ? List.of() : List.of(issue), entity.getExpiresAt(), opinions);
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
