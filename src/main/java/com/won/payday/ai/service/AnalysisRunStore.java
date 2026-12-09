package com.won.payday.ai.service;

import com.won.payday.ai.domain.AnalysisSession;
import com.won.payday.ai.dto.AnalysisRunDtos.*;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.ApplyInput;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.CancelResult;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.Source;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import com.won.payday.ai.contract.V5ContractGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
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
    // 선택 기능: 기존 직접 생성 테스트/슬라이스에서도 안전한 no-op.
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminRealtimeService adminRealtime;
    private static final int INITIAL_PLAN_VERSION = 0;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Issue SETUP_CHANGED = new Issue("SETUP_INCOMPLETE", "최신 금융정보와 설정을 확인하고 새 분석을 시작해 주세요.", true);
    private static final Issue EXHAUSTED_PLAN = new Issue(ErrorCode.AI_CALL_FAILED.getCode(),
            "분석 작업을 처리할 수 없습니다. 다시 시도해 주세요.", true);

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
    public record OpinionLease(long owner, UUID id, long factPackVersion, UUID snapshotId,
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

    record RevisionWork(Work work, long revision, UUID candidateId, EditInput input,
                        Map<String,Object> originalChecked, List<Map<String,Object>> originalLines) {}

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
            com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
            // 구 원금/공개 표현 정책 또는 하한 미달 작업은 재사용하지 않는다. 유효 원금과 새 키로 재분석한다.
            boolean oldPolicy = !currentPrincipalPolicy(session);
            if (receipt != null && !state.setupInvalidated() && input.equals(state.input()))
                return new Created(session(session, state), false);
            if (activeWork(session, now) && !oldPolicy) throw error(ErrorCode.RUN_ALREADY_RUNNING);
            if (state.input() == null || state.setupInvalidated() || !input.equals(state.input())
                    || session.getPrincipalAmount() != principal.selectedKrw()) {
                session.setPrincipalAmount(principal.selectedKrw());
                session.setDataVersion(Math.incrementExact(state.revision(session.getDataVersion())));
                session.setStatus(AnalysisSessionStatus.RUNNING);
                com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
                clearLease(session);
                state = AnalysisRunState.draft(input, state);
                touch(session, now);
            }
        }
        state.createReceipts().put(key, new Receipt(fingerprint, session.getDataVersion()));
        session.setSessionData(JSON.writeValueAsString(state));
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
                || (request.revision() == null ? 1L : request.revision()) != state.revision(session.getDataVersion()))
            throw error(ErrorCode.STALE_VERSION);
        // 수정 비교의 RUNNING/FAILED/BLOCKED는 API-20의 작업이다. API-15로 원안 분석을 덮어쓰지 않는다.
        if (state.selection().candidateId() != null) return new Started(run(session, state), null);
        OffsetDateTime checkTime = now();
        requireLive(session, checkTime);
        requireFreshQuotes(session, state.aliases(), checkTime);
        // 소진 기록 저장 후 프로세스가 중단된 경우를 현재 접수 트랜잭션에서 먼저 실패로 확정한다.
        // 동일 키는 실패 상태 반환, 새 키는 기존 명시 재시도 경로에서만 종료 한도를 초기화한다.
        state = recoverExhaustedPlan(session,state,checkTime);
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
        requireFreshQuotes(session, state.aliases(), now);
        // 같은 접수 키의 재전송은 위에서 반환된다. 새 키의 명시적 FAILED 재시도만
        // 종료된 CALC/PLAN 교정 단계를 초기화한다(만료된 소진 작업의 실패 복구 포함).
        // 한도가 남은 작업권 교체는 저장한 한도를 유지한다.
        if (receipt == null && session.getStatus() == AnalysisSessionStatus.FAILED
                && state.issue() != null && state.issue().retryable())
            state = state.retryFailedCalculations();
        state.startReceipts().put(key, new Receipt(fingerprint, session.getDataVersion()));
        state = state.withIssue(null);
        UUID token = UUID.randomUUID();
        session.setStatus(AnalysisSessionStatus.RUNNING);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
        requireFreshQuotes(session, state.aliases(), time);
        if (changed) session.setDataVersion(Math.incrementExact(session.getDataVersion()));
        var next = state.questions().answered(pending, amount, input.answerType(), key,
                new Receipt(fingerprint, session.getDataVersion()), changed);
        state = state.withQuestions(next, changed);
        session.setStatus(AnalysisSessionStatus.RUNNING);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
        requireFreshQuotes(session, state.aliases(), time);
        requireFreshQuotes(session, aliases, time);
        state = state.withMeeting(aliases, state.meeting()).withQuestions(state.questions().withPending(question), false);
        session.setSessionData(JSON.writeValueAsString(state));
        session.setStatus(AnalysisSessionStatus.NEEDS_INPUT);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        touch(session, time);
        sessions.flush();
        return true;
    }

    /** 고객과 세션을 잠근 뒤 요청 조합 및 멱등 영수증을 확인한다. 원본 후보를 보존하며 수정 작업 상태·작업권을 변경하지 않는다. */
    @Transactional
    public OpinionStarted requestOpinion(long owner, UUID id, String requestKey, OpinionInput input) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id,owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session,time);
        var state = currentState(owner,session,time);
        String fingerprint = SetupReceipts.hash(List.of(id,input));
        long revision = state.revision(session.getDataVersion());
        var receipt = checkedReceipt(state.opinions().receipts().get(key),fingerprint,revision);
        requireSelectionVersions(session,state,input.revision(),input.factPackVersion(),input.planVersion());
        var result = state.published();
        if (!originalCandidatesReady(session,state)) throw error(ErrorCode.RUN_NOT_READY);
        var target = result.candidates().stream().filter(c -> input.candidateId().equals(c.get("candidateId")))
                .findFirst().orElseThrow(() -> error(ErrorCode.INVALID_CANDIDATE));
        if (input.opponentRole().equals(target.get("role"))) throw error(ErrorCode.INVALID_OPPONENT);
        requireSelectionPrincipal(owner,session,state);
        time = now();
        requireLive(session,time);
        requireFreshQuotes(session, state.aliases(), time);
        if (pastExecution(result,time)) throw error(ErrorCode.STALE_VERSION);
        var opinions = state.opinions();
        var entry = opinions.find(input.candidateId(),input.opponentRole());
        if (receipt != null) return new OpinionStarted(run(session,state),null);
        opinions = opinions.receipt(key,new Receipt(fingerprint,revision));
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

    private AnalysisRunState currentOpinion(AnalysisSession session, OpinionLease lease, OffsetDateTime time) {
        if (session==null || !session.getExpiresAt().isAfter(time)
                || session.getDataVersion()!=lease.factPackVersion()) return null;
        var state = currentState(lease.owner(),session,time);
        if (state.setupInvalidated() || !originalCandidatesReady(session,state) || !Objects.equals(state.snapshotId(),lease.snapshotId())
                || state.published().candidates().stream().noneMatch(c -> lease.candidateId().equals(c.get("candidateId"))))
            return null;
        var entry = state.opinions().find(lease.candidateId(),lease.opponentRole());
        if (entry==null || !entry.active(time) || !Objects.equals(entry.token(),lease.token())) return null;
        try { requireSelectionPrincipal(lease.owner(),session,state); }
        catch (BusinessException invalid) { return null; }
        var after = now();
        return session.getExpiresAt().isAfter(after) && entry.active(after)
                && freshQuotes(session, state.aliases(), after)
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
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)
                || !freshQuotes(session, state.aliases(), time)) return null;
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
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)
                || !freshQuotes(session, state.aliases(), time)) return false;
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
                "stage",stage.toUpperCase(java.util.Locale.ROOT),"message",message,"source",proposed.source().name(),"replyToMessageIds",List.of(reference),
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
        if (!entry.active(time) || !session.getExpiresAt().isAfter(time)
                || !freshQuotes(session, state.aliases(), time)) return false;
        touch(session,time);
        session.setSessionData(JSON.writeValueAsString(state.withOpinions(state.opinions().replace(entry.fail(issue)))));
        sessions.flush();
        return true;
    }

    @Transactional
    public Run get(long owner, UUID id) {
        lockCustomer(owner);
        // 작업권 갱신/인계와 같은 행 잠금에서만 중단된 소진 상태를 복구한다.
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session, time);
        var state = currentState(owner, session, time);
        return run(session, recoverExhaustedPlan(session,state,time));
    }

    /** 이미 확정된 PLAN 소진 결과만 복구한다. 고객→세션 행 잠금 안에서 호출한다. */
    private AnalysisRunState recoverExhaustedPlan(AnalysisSession session, AnalysisRunState state, OffsetDateTime time) {
        var draft = state.meeting();
        if (state.setupInvalidated() || state.input() == null || state.published() != null
                || state.selection().candidateId() != null || state.selection().pending() != null
                || state.questions().pending() != null || draft == null || draft.version() != session.getDataVersion()
                || session.getStatus() != AnalysisSessionStatus.RUNNING || !session.getExpiresAt().isAfter(time)
                || session.getWorkToken() == null || session.getWorkExpiresAt() == null
                || activeWork(session,time) || !draft.hasExhaustedPlan()) return state;
        var recovered = state.withIssue(EXHAUSTED_PLAN);
        session.setSessionData(JSON.writeValueAsString(recovered));
        session.setStatus(AnalysisSessionStatus.FAILED);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        // 조회가 중단 상태를 확정해도 idle/absolute TTL을 연장하지 않는다.
        session.setUpdatedAt(time);
        sessions.flush();
        return recovered;
    }

    @Transactional
    public Candidates candidates(long owner, UUID id) {
        lockCustomer(owner);
        var session = sessions.findOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        var state = currentState(owner, session, now());
        var result = state.published();
        if (!originalCandidatesReady(session,state)) throw error(ErrorCode.RUN_NOT_READY);
        return new Candidates(id, state.revision(session.getDataVersion()), result.version(), result.candidates());
    }

    /** 원본 후보는 편집 작업의 상태와 독립적이다. 원본 자료 변경은 currentState에서 무효화한다. */
    private static boolean originalCandidatesReady(AnalysisSession session, AnalysisRunState state) {
        var result = state.published();
        return !state.setupInvalidated()
                && (session.getStatus() == AnalysisSessionStatus.READY || state.selection().candidateId() != null)
                && result != null && result.version() == session.getDataVersion()
                && AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches());
    }

    /** 원안 선택은 임시 세션만 변경하며 금융 원천·후보·자료 버전을 재확인한다. */
    @Transactional
    public Session select(long owner, UUID id, SelectInput input) {
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session, time);
        var state = currentState(owner, session, time);
        requireSelectionVersions(session, state, input.revision(), input.factPackVersion(), input.planVersion());
        var checked = selectedChecked(session, state, input.candidateId());
        var candidate = V5RequestAssembler.object(checked.get("candidate"));
        var candidateId = UUID.fromString((String) candidate.get("plan_id"));
        requireSelectionPrincipal(owner, session, state);
        requireFreshQuotes(session, state.aliases(), now());
        if (candidateId.equals(state.selection().candidateId())) return session(session, state);
        if (activeWork(session, now())) throw error(ErrorCode.SELECTION_LOCKED);
        long revision = state.revision(session.getDataVersion());
        if (state.selection().candidateId() != null) revision = Math.incrementExact(revision);
        if (revision > Integer.MAX_VALUE) throw error(ErrorCode.STALE_VERSION);
        time = now();
        requireLive(session, time);
        requireFreshQuotes(session, state.aliases(), time);
        state = state.withSelection(state.selection().select(revision, candidateId), null);
        session.setStatus(AnalysisSessionStatus.READY);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        touch(session, time);
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return session(session, state);
    }

    /** 멱등 접수 확인을 요청 세대 검사보다 먼저 수행한다. 만료된 동일 작업권만 같은 세대로 재개한다. */
    @Transactional
    public Started revise(long owner, UUID id, String requestKey, EditInput input) {
        String key = SetupReceipts.keyHash(requestKey);
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session, time);
        var state = currentState(owner, session, time);
        if (state.setupInvalidated()) throw error(ErrorCode.STALE_VERSION);
        var selection = state.selection();
        long revision = state.revision(session.getDataVersion());
        String fingerprint = SetupReceipts.hash(List.of(id, input));
        Receipt receipt = checkedReceipt(selection.receipts().get(key), fingerprint, revision);
        if (receipt != null && (selection.pending() == null || activeWork(session, time)))
            return new Started(run(session, state), null);
        if (receipt == null)
            requireSelectionVersions(session, state, input.revision(), input.factPackVersion(), input.planVersion());
        if (selection.candidateId() == null) throw error(ErrorCode.RUN_NOT_READY);
        var checked = selectedChecked(session, state, selection.candidateId().toString());
        if (activeWork(session, time)) throw error(ErrorCode.SELECTION_LOCKED);
        requireSelectionPrincipal(owner, session, state);
        var lines = AnalysisCandidateVerifier.rows(V5RequestAssembler.object(checked.get("candidate")).get("items"));
        var ids = lines.stream().map(line -> line.get("item_ref")).collect(Collectors.toSet());
        if (input.items().isEmpty() || input.items().stream().anyMatch(line -> !ids.contains(line.lineId()))
                || input.items().stream().map(EditLine::lineId).distinct().count() != input.items().size())
            throw error(ErrorCode.INVALID_EDIT);
        if (receipt == null) {
            long next = Math.incrementExact(revision);
            if (next > Integer.MAX_VALUE) throw error(ErrorCode.STALE_VERSION);
            state = state.withSelection(selection.accept(next, input, key, fingerprint), null);
        }
        time = now();
        requireLive(session, time);
        requireFreshQuotes(session, state.aliases(), time);
        UUID token = UUID.randomUUID();
        session.setStatus(AnalysisSessionStatus.RUNNING);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        touch(session, time);
        session.setWorkToken(token);
        session.setWorkExpiresAt(earlier(time.plus(workTtl), session.getExpiresAt()));
        session.setSessionData(JSON.writeValueAsString(state));
        sessions.flush();
        return new Started(run(session, state), new Lease(owner, id, session.getDataVersion(), session.getLockVersion(), token));
    }

    @Transactional(readOnly = true)
    public RevisionWork revisionWork(Lease lease) {
        var session = sessions.findOwnedById(lease.id(), lease.owner()).orElse(null);
        var time = now();
        if (!currentRevisionWorker(session, lease, time)) return null;
        var state = read(session);
        requireFreshQuotes(session, state.aliases(), time);
        var selection = state.selection();
        if (selection.pending() == null || selection.candidateId() == null) return null;
        var checked = selectedChecked(session, state, selection.candidateId().toString());
        var card = selectedCard(state, selection.candidateId().toString());
        var work = new Work(lease, session.getDepositTxnId(), session.getPrincipalAmount(), state.snapshotId(),
                state.aliases(), state.meeting(), state.questions());
        return new RevisionWork(work, selection.revision(), selection.candidateId(), selection.pending(),
                checked, AnalysisCandidateVerifier.rows(card.get("lines")));
    }

    /** 비교 계산/모델 호출은 트랜잭션 밖에서, 결과 반영은 동일 작업권·원천·세대 확인 후 한 번만 수행한다. */
    @Transactional
    public boolean finishRevision(Lease lease, long revision, String syncId, AnalysisRevisionWorkflow.Result result) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        var time = now();
        if (!currentRevisionWorker(session, lease, time)) return false;
        var state = currentState(lease.owner(), session, time);
        if (state.setupInvalidated() || state.published() == null || !Objects.equals(syncId, state.published().syncId()))
            throw error(ErrorCode.STALE_VERSION);
        if (state.selection().revision() != revision || state.selection().pending() == null) return false;
        requireSelectionPrincipal(lease.owner(), session, state);
        var proof = mydata.requireVerifiedSync(lease.owner());
        if (!Objects.equals(syncId, proof.syncId()) || !proof.sourceAsOf().isEqual(state.published().dataAsOf()))
            throw error(ErrorCode.STALE_VERSION);
        time = now();
        if (!currentRevisionWorker(session, lease, time)) return false;
        requireFreshQuotes(session, state.aliases(), time);
        if (result.impact().executable() && pastLines(result.impact().edited(), time))
            throw error(ErrorCode.STALE_VERSION);
        state = state.withSelection(state.selection().complete(result.impact(), result.checked()), null);
        session.setSessionData(JSON.writeValueAsString(state));
        session.setStatus(result.impact().executable() ? AnalysisSessionStatus.READY : AnalysisSessionStatus.BLOCKED);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        touch(session, time);
        sessions.flush();
        return true;
    }

    @Transactional
    public boolean failRevision(Lease lease, Issue issue, AnalysisSessionStatus status) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        var time = now();
        if (!currentRevisionWorker(session, lease, time)) return false;
        var state = read(session);
        if (state.selection().pending() == null) return false;
        session.setSessionData(JSON.writeValueAsString(state.withSelection(state.selection().failed(), issue)));
        session.setStatus(status);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        touch(session, time);
        sessions.flush();
        return true;
    }

    private static void requireSelectionVersions(AnalysisSession session, AnalysisRunState state,
                                                  long revision, long factPackVersion, int planVersion) {
        if (state.setupInvalidated() || revision != state.revision(session.getDataVersion())
                || factPackVersion != session.getDataVersion() || planVersion != INITIAL_PLAN_VERSION)
            throw error(ErrorCode.STALE_VERSION);
    }

    private Principal requireSelectionPrincipal(long owner, AnalysisSession session, AnalysisRunState state) {
        var principal = requirePrincipal(owner, state.input().salaryId(), session.getPrincipalAmount());
        if (principal.depositTxnId() != session.getDepositTxnId()
                || principal.unallocatedKrw() != state.input().unallocatedKrw())
            throw error(ErrorCode.STALE_VERSION);
        return principal;
    }

    private static Map<String,Object> selectedCard(AnalysisRunState state, String id) {
        if (state.published() == null || !AnalysisWorkflow.openingsComplete(state.published().candidates(), state.published().speeches()))
            throw error(ErrorCode.RUN_NOT_READY);
        var matches = state.published().candidates().stream().filter(card -> id.equals(card.get("candidateId"))).toList();
        if (matches.size() != 1) throw error(ErrorCode.INVALID_CANDIDATE);
        return matches.getFirst();
    }

    private static Map<String,Object> selectedChecked(AnalysisSession session, AnalysisRunState state, String id) {
        var card = selectedCard(state, id);
        if (state.meeting() == null || state.meeting().version() != session.getDataVersion()
                || state.published().version() != session.getDataVersion()
                || !state.meeting().commonAccepted()) throw error(ErrorCode.RUN_NOT_READY);
        new V5ContractGuard(new V5JsonSchemaValidator()).validateMeetingGate(
                state.meeting().validated(), session.getId().toString(), session.getDataVersion());
        var matches = state.meeting().validated().stream().filter(c ->
                id.equals(V5RequestAssembler.object(c.get("candidate")).get("plan_id"))).toList();
        if (matches.size() != 1) throw error(ErrorCode.INVALID_CANDIDATE);
        var checked = matches.getFirst();
        var candidate = V5RequestAssembler.object(checked.get("candidate"));
        if (AnalysisCandidateVerifier.amount(candidate.get("total_new_allocation_krw")) != session.getPrincipalAmount()
                || !state.snapshotId().toString().equals(V5RequestAssembler.object(candidate.get("context")).get("snapshot_id")))
            throw error(ErrorCode.INVALID_CANDIDATE);
        var projected = AnalysisCandidateVerifier.publicCard(checked,
                state.published().dataAsOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate());
        if (!JSON.readValue(JSON.writeValueAsString(projected), Map.class).equals(
                JSON.readValue(JSON.writeValueAsString(card), Map.class))) throw error(ErrorCode.INVALID_CANDIDATE);
        return checked;
    }

    record ApplyWork(AnalysisSession session, Principal principal, RevisionWork revisionWork,
                     Map<String,Object> target, List<Map<String,Object>> targetLines, String syncId, OffsetDateTime sourceAsOf) {}

    /** 호출자가 고객·계좌를 잠근 동일 트랜잭션에서만 사용한다. 작업권을 새로 발급하지 않는다. */
    ApplyWork prepareApply(long owner, UUID id, ApplyInput request) {
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        var time = now();
        requireLive(session, time);
        var state = currentState(owner, session, time);
        requireSelectionVersions(session, state, request.revision(), request.factPackVersion(), request.expectedPlanVersion());
        if (state.input() == null || !request.salaryId().equals(state.input().salaryId()))
            throw error(ErrorCode.APPLY_CONFLICT);
        // 수정 실패는 원본 후보의 검증 실패가 아니다. 원안은 보존된 후보만 다시 검산한다.
        // 기본 분석/수정 작업은 차단하되 선택적 의견은 독립 작업권이므로 적용을 막지 않는다.
        // 고객·세션 잠금 아래 삭제하면 늦은 의견 응답도 currentOpinion에서 폐기된다.
        var status = session.getStatus();
        boolean sourceReady = status == AnalysisSessionStatus.READY
                || request.source() == Source.CANDIDATE
                    && (status == AnalysisSessionStatus.BLOCKED || status == AnalysisSessionStatus.FAILED);
        if (activeWork(session, time) || state.selection().pending() != null
                || !sourceReady || !originalCandidatesReady(session, state))
            throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        var selection = state.selection();
        if (selection.candidateId() == null || !selection.candidateId().toString().equals(request.candidateId()))
            throw error(ErrorCode.APPLY_CONFLICT);
        var original = selectedChecked(session, state, request.candidateId());
        var lines = AnalysisCandidateVerifier.rows(selectedCard(state, request.candidateId()).get("lines"));
        var target = original;
        var targetLines = lines;
        if (request.source() == Source.PREVIEW) {
            var impact = selection.impact();
            if (impact == null || !impact.executable() || selection.verifiedPreview() == null)
                throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
            if (!request.previewId().equals(impact.previewId())) throw error(ErrorCode.APPLY_CONFLICT);
            target = selection.verifiedPreview();
            targetLines = impact.edited();
            if (!sameJson(lines, impact.original()) || impact.comparisonAsOf() == null
                    || !impact.comparisonAsOf().isEqual(state.published().dataAsOf()) || !impact.issues().isEmpty()
                    || !"VALID".equals(target.get("validation_status"))
                    || !sameJson(targetLines, AnalysisCandidateVerifier.publicCard(target,
                            state.published().dataAsOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate()).get("lines")))
                throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        }
        if (pastLines(targetLines, time)) throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        var principal = requireSelectionPrincipal(owner, session, state);
        requireFreshQuotes(session, state.aliases(), now());
        // Work는 기존 Java 원천 조회에 필요한 범위만 전달한다. token이 없어 결과 저장 권한은 없다.
        var work = new Work(new Lease(owner, id, session.getDataVersion(), session.getLockVersion(), null),
                session.getDepositTxnId(), session.getPrincipalAmount(), state.snapshotId(), state.aliases(),
                state.meeting(), state.questions());
        var edits = new ArrayList<EditLine>();
        if (request.source() == Source.PREVIEW) {
            var byId = new HashMap<String,Map<String,Object>>();
            for (var line : targetLines)
                if (byId.put((String) line.get("lineId"), line) != null) throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
            for (var line : lines) {
                String lineId = (String) line.get("lineId");
                var edited = byId.remove(lineId);
                String date = (String) (edited == null ? line : edited).get("executionDate");
                edits.add(new EditLine(lineId, edited == null ? 0L : AnalysisCandidateVerifier.amount(edited.get("amountKrw")),
                        date == null ? null : LocalDate.parse(date)));
            }
            if (!byId.isEmpty()) throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        }
        var revision = new RevisionWork(work, request.revision(), selection.candidateId(),
                new EditInput(0, request.revision(), request.factPackVersion(), List.copyOf(edits)), original, lines);
        return new ApplyWork(session, principal, revision, target, targetLines, state.published().syncId(), state.published().dataAsOf());
    }

    static boolean sameJson(Object left, Object right) {
        return JSON.readValue(JSON.writeValueAsString(left), Object.class).equals(
                JSON.readValue(JSON.writeValueAsString(right), Object.class));
    }

    /** 원천 변경·TTL 경과를 재검증하고, 계획 저장과 같은 트랜잭션에서만 삭제한다. */
    void deleteApplied(AnalysisSession session) {
        var time = now();
        requireLive(session, time);
        requireFreshQuotes(session, read(session).aliases(), time);
        sessions.delete(session);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        sessions.flush();
    }

    @Transactional
    public CancelResult cancel(long owner, UUID id) {
        lockCustomer(owner);
        var session = sessions.lockOwnedById(id, owner).orElseThrow(AnalysisRunStore::unavailable);
        requireLive(session, now());
        // 유효한 미적용 세션만 삭제한다. 진행 중인 분석·수정·의견 토큰도 함께 사라지며 늦은 결과는 폐기된다.
        sessions.delete(session);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        sessions.flush();
        return new CancelResult(id, true);
    }

    @Transactional(readOnly = true)
    public Work work(Lease lease) {
        var session = sessions.findOwnedById(lease.id(), lease.owner()).orElse(null);
        var time = now();
        if (!ownsWork(session, lease, time)) return null;
        var state = read(session);
        requireFreshQuotes(session, state.aliases(), time);
        if (state.selection().pending() != null) return null;
        return new Work(lease, session.getDepositTxnId(), session.getPrincipalAmount(), state.snapshotId(),
                state.aliases(), state.meeting(), state.questions());
    }

    /** 공급자 호출 직전만 유효한 토큰을 연장한다. 세션 TTL/절대 만료와 원천 견적은 연장하지 않는다. */
    @Transactional
    public Lease renewProviderWork(Lease lease, boolean revision) {
        lockCustomer(lease.owner());
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        var time = now();
        if (!(revision ? currentRevisionWorker(session, lease, time) : currentWorker(session, lease, time))) return null;
        var state = read(session);
        if (revision ? state.selection().pending() == null || state.selection().candidateId() == null
                : state.selection().pending() != null) return null;
        requireFreshQuotes(session, state.aliases(), time);
        time = now();
        if (!(revision ? currentRevisionWorker(session, lease, time) : currentWorker(session, lease, time))
                || !session.getAbsoluteExpiresAt().isAfter(time)) return null;
        requireFreshQuotes(session, state.aliases(), time);
        session.setWorkExpiresAt(earlier(time.plus(workTtl), earlier(session.getExpiresAt(), session.getAbsoluteExpiresAt())));
        sessions.flush();
        return new Lease(lease.owner(), lease.id(), lease.revision(), session.getLockVersion(), lease.token());
    }

    @Transactional
    public Lease checkpoint(Lease lease, V5References.Saved aliases, AnalysisWorkflow.Draft draft) {
        var session = sessions.lockOwnedById(lease.id(), lease.owner()).orElse(null);
        OffsetDateTime time = now();
        if (!currentWorker(session, lease, time)) return null;
        var state = read(session);
        requireFreshQuotes(session, state.aliases(), time);
        requireFreshQuotes(session, aliases, time);
        session.setSessionData(JSON.writeValueAsString(state.withMeeting(aliases, draft)));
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
        requireFreshQuotes(session, state.aliases(), time);
        requireFreshQuotes(session, aliases, time);
        if (pastExecution(result, time)) throw error(ErrorCode.STALE_VERSION);
        session.setSessionData(JSON.writeValueAsString(state.withResult(aliases, result)));
        session.setStatus(AnalysisSessionStatus.READY);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
        requireFreshQuotes(session, state.aliases(), time);
        requireFreshQuotes(session, aliases, time);
        var issue = new Issue(ErrorCode.INSUFFICIENT_FUNDS.getCode(),
                "필수 배정액이 선택한 월급 원금보다 큽니다.", false, shortfall.amountKrw());
        session.setSessionData(JSON.writeValueAsString(state.withMeeting(aliases, null).withIssue(issue)));
        session.setStatus(AnalysisSessionStatus.BLOCKED);
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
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
        com.won.payday.admin.service.AdminRealtimeService.changed(adminRealtime);
        clearLease(session);
        touch(session, now);
        sessions.flush();
        return true;
    }

    private AnalysisRunState currentState(long owner, AnalysisSession session, OffsetDateTime time) {
        var state = read(session);
        if (state.input() == null || !state.input().currentPolicy()
                || !SalaryPrincipalService.hasMinimumPrincipal(session.getPrincipalAmount())) return state.invalidated();
        if (!freshQuotes(session, state.aliases(), time)) return state.invalidated();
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
        if (session.getStatus() != AnalysisSessionStatus.READY && state.selection().candidateId() == null) return state;
        var result = state.published();
        if (result == null || result.version()!=session.getDataVersion()
                || !AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches())
                || pastExecution(result, time)) return state.invalidated();
        // 이전 세션은 발언 체크포인트에 조회 ID를 보관했다.
        String syncId = result.syncId() != null ? result.syncId() : state.meeting() == null ? null : state.meeting().syncId();
        var proof = mydata.findVerifiedSync(owner);
        if (proof.isEmpty() || !proof.get().syncId().equals(syncId)
                || !proof.get().sourceAsOf().isEqual(result.dataAsOf())) return state.invalidated();
        if (state.selection().impact() != null && state.selection().impact().executable()
                && pastLines(state.selection().impact().edited(), time)) return state.invalidated();
        return state;
    }

    /**
     * 자료 기준시각의 일자 단위 근거와 DB 현재시각의 견적 TTL은 독립적이다.
     * 공통 입력에서 유효하게 제공했던 견적 하나라도 만료/변경되면 고정안과 질문을 재사용하지 않는다.
     * 과거 세션의 가명표만으로 유효 견적 유무를 복원할 수 없으므로 견적이 있는 구 세션은 재분석한다.
     */
    boolean freshQuotes(AnalysisSession session, V5References.Saved saved, OffsetDateTime time) {
        if (saved == null) return true;
        if (!Objects.equals(saved.owner(), session.getUserId()) || !Objects.equals(saved.runId(), session.getId())
                || saved.asOf() == null || time.isBefore(saved.asOf())) return false;
        var deadlines = saved.liveQuoteDeadlines();
        if (deadlines == null)
            return saved.aliases().stream().noneMatch(a -> "quote".equals(a.kind()));
        for (var entry : deadlines.entrySet()) {
            if (!time.isBefore(entry.getValue())) return false;
            var matches = saved.aliases().stream()
                    .filter(a -> "quote".equals(a.kind()) && entry.getKey().equals(a.token())).toList();
            if (matches.size() != 1) return false;
            // 고객 소유·원천 상한·최초 검증한 유효기간을 재확인한다. 다른 고객/새 견적으로 바꾸지 않는다.
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                        WHERE l.user_id=? AND q.id=? AND q.quote_source='MOCK_BANK'
                          AND q.verification_status='MOCK_CONFIRMED'
                          AND q.quote_as_of<=? AND q.quote_valid_until=? AND q.quote_valid_until>?
                    )
                    """, Boolean.class, session.getUserId(), matches.getFirst().id(),
                    saved.asOf(), entry.getValue(), time))) return false;
        }
        return true;
    }

    private void requireFreshQuotes(AnalysisSession session, V5References.Saved saved, OffsetDateTime time) {
        if (!freshQuotes(session, saved, time)) throw error(ErrorCode.STALE_VERSION);
    }

    private static boolean pastLines(List<Map<String,Object>> lines, OffsetDateTime now) {
        var today = now.atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        return lines.stream().filter(line -> !"KEEP".equals(line.get("timing")))
                .map(line -> (String) line.get("executionDate")).filter(Objects::nonNull)
                .map(java.time.LocalDate::parse).anyMatch(day -> day.isBefore(today));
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
                && session.getLockVersion() == lease.lockVersion() && currentPrincipalPolicy(session);
    }

    // 수정 접수 이후 의견 JSON의 독립 갱신으로 JPA lock_version은 바뀔 수 있다.
    // 수정 토큰은 접수/인계마다 새로 발급되고 data_version과 기한을 유지한다.
    // 결과 반영은 고객→세션 행 잠금에서 최신 pending/수정 revision을 다시 검사한다.
    private static boolean currentRevisionWorker(AnalysisSession session, Lease lease, OffsetDateTime now) {
        return session != null && session.getStatus() == AnalysisSessionStatus.RUNNING && session.getExpiresAt().isAfter(now)
                && activeWork(session, now) && Objects.equals(session.getWorkToken(), lease.token())
                && session.getDataVersion() == lease.revision() && currentPrincipalPolicy(session);
    }

    private static boolean currentPrincipalPolicy(AnalysisSession session) {
        var input = read(session).input();
        return input != null && input.currentPolicy()
                && SalaryPrincipalService.hasMinimumPrincipal(session.getPrincipalAmount());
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
                state.input().unallocatedKrw(), INITIAL_PLAN_VERSION, state.revision(entity.getDataVersion()),
                state.selection().candidateId() == null ? "DRAFT" : "SELECTED", state.selection().candidateId(), entity.getExpiresAt());
    }

    private Run run(AnalysisSession entity, AnalysisRunState state) {
        if (state.aliases() != null && !freshQuotes(entity, state.aliases(), now())) state = state.invalidated();
        UUID id = entity.getId();
        Issue issue = state.setupInvalidated()
                ? (!SalaryPrincipalService.hasMinimumPrincipal(entity.getPrincipalAmount())
                    ? new Issue(ErrorCode.BELOW_MIN_PRINCIPAL.getCode(), ErrorCode.BELOW_MIN_PRINCIPAL.getMessage(), false)
                    : SETUP_CHANGED)
                : state.issue();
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
        var selection = state.selection();
        boolean editing = selection.candidateId() != null && (selection.pending() != null
                || selection.impact() != null || issue != null);
        if (editing && !"READY".equals(runState)) phase = "USER_EDIT";
        return new Run(id, INITIAL_PLAN_VERSION, state.revision(entity.getDataVersion()), state.snapshotId(),
                version, phase, runState,
                editing ? "USER_EDIT" : entity.getDataVersion() > 1 ? "REANALYSIS" : "INITIAL", true, id,
                asOf, pending == null ? null : pending.question(), speeches,
                selection.impact(), issue != null ? List.of(issue) : selection.impact() != null
                        ? selection.impact().issues() : List.of(), entity.getExpiresAt(), opinions);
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
