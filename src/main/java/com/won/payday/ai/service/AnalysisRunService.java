package com.won.payday.ai.service;

import static com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.BLOCKED;
import static com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.FAILED;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.EditInput;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.Run;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput;
import com.won.payday.ai.dto.AnalysisRunDtos.OpinionAccepted;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.exception.BusinessException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

@Service
public class AnalysisRunService implements AnalysisRunCommands {
    private static final Issue DISABLED = new Issue(ErrorCode.AI_DISABLED.getCode(), ErrorCode.AI_DISABLED.getMessage(), false);
    private static final Issue INPUTS_UNVERIFIED = new Issue("ANALYSIS_INPUTS_UNVERIFIED",
            "공통 재무 자료와 후보 검증에 필요한 계산 기준을 확인할 수 없습니다.", false);
    private static final Issue WORK_FAILED = new Issue(ErrorCode.AI_CALL_FAILED.getCode(),
            "분석 작업을 처리할 수 없습니다. 다시 시도해 주세요.", true);

    private final AnalysisRunStore store;
    private final V5PromptRegistry prompts;
    private final TaskExecutor executor;
    private final AnalysisFinancialInputs financial;
    private final AnalysisWorkflow workflow;
    private final V5ModelGateway model;

    public AnalysisRunService(AnalysisRunStore store, V5PromptRegistry prompts,
                              @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                              AnalysisFinancialInputs financial, AnalysisWorkflow workflow, V5ModelGateway model) {
        this.store = store;
        this.prompts = prompts;
        this.executor = executor;
        this.financial = financial;
        this.workflow = workflow;
        this.model = model;
    }

    @Override
    public Run start(long owner, UUID id, String key, RunInput input) {
        // 작업은 세션 및 토큰 커밋 이후 시작한다.
        return dispatch(owner, id, store.start(owner, id, key, input));
    }

    @Override
    public Run answer(long owner, UUID id, String questionId, String key, AnswerInput input) {
        return dispatch(owner, id, store.answer(owner, id, questionId, key, input));
    }

    @Override
    public OpinionAccepted opinion(long owner, UUID id, String key, OpinionInput input) {
        var started = store.requestOpinion(owner,id,key,input);
        if (started.lease()==null) return new OpinionAccepted(started.response(),false);
        try {
            executor.execute(() -> generateOpinion(started.lease()));
        } catch (TaskRejectedException rejected) {
            store.failOpinion(started.lease(),WORK_FAILED);
            return new OpinionAccepted(store.get(owner,id),true);
        }
        return new OpinionAccepted(started.response(),true);
    }

    private void generateOpinion(AnalysisRunStore.OpinionLease lease) {
        try {
            // 완료한 반박은 저장되어 재시도할 때 재반박만 호출한다.
            for (int i=0;i<2;i++) {
                var work = store.opinionWork(lease);
                if (work==null) return;
                boolean reply = work.entry().challenge()!=null;
                var proposed = workflow.opinion(work,model::opinionEnabled,request -> model.invoke(request.key(),request.runId(),
                        request.dataVersion(),request.payload(),request.evidenceIds()));
                if (!store.publishOpinion(lease,proposed) || reply) return;
            }
        } catch (RuntimeException rejected) {
            // 의견만 실패한다. READY, 기존 후보, 질문 및 다른 조합에는 영향을 주지 않는다.
            store.failOpinion(lease,WORK_FAILED);
        }
    }

    @Override
    public Run revise(long owner, UUID id, String key, EditInput input) {
        var started = store.revise(owner, id, key, input);
        if (started.lease() != null) {
            try {
                executor.execute(() -> compare(started.lease()));
            } catch (TaskRejectedException rejected) {
                store.failRevision(started.lease(), WORK_FAILED, FAILED);
                return store.get(owner, id);
            }
        }
        return started.response();
    }

    private void compare(AnalysisRunStore.Lease lease) {
        try {
            var work = store.revisionWork(lease);
            if (work == null) return;
            var loaded = financial.load(work.work());
            if (loaded.prepared() == null || loaded.aliases() == null || work.work().meeting() == null
                    || !work.work().meeting().syncId().equals(loaded.syncId())) {
                store.failRevision(lease, INPUTS_UNVERIFIED, BLOCKED);
                return;
            }
            var result = workflow.revise(loaded.prepared(), work, model::comparisonEnabled, request -> {
                if (store.revisionWork(lease) == null) throw new LeaseLost();
                // gateway 내부 승인 잠금/요청 검증은 그대로 유지한다.
                return model.invoke(request.key(), request.runId(), request.dataVersion(), request.payload(), request.evidenceIds());
            });
            store.finishRevision(lease, work.revision(), loaded.syncId(), result);
        } catch (LeaseLost obsolete) {
            // 이전 작업권 결과 저장 금지.
        } catch (BusinessException rejected) {
            switch (rejected.getErrorCode()) {
                case AI_DISABLED -> store.failRevision(lease, DISABLED, BLOCKED);
                case INVALID_EDIT -> store.failRevision(lease,
                        new Issue(ErrorCode.INVALID_EDIT.getCode(), ErrorCode.INVALID_EDIT.getMessage(), false), BLOCKED);
                case STALE_VERSION, INVALID_INPUT, INVALID_ANSWER ->
                        store.failRevision(lease, INPUTS_UNVERIFIED, BLOCKED);
                default -> store.failRevision(lease, WORK_FAILED, FAILED);
            }
        } catch (RuntimeException unexpected) {
            store.failRevision(lease, WORK_FAILED, FAILED);
        }
    }

    private Run dispatch(long owner, UUID id, AnalysisRunStore.Started started) {
        if (started.lease() != null) {
            try {
                executor.execute(() -> analyze(started.lease()));
            } catch (TaskRejectedException rejected) {
                store.stop(started.lease(), WORK_FAILED, FAILED);
                return store.get(owner, id);
            }
        }
        return started.response();
    }

    private void analyze(AnalysisRunStore.Lease firstLease) {
        var current = new AtomicReference<>(firstLease);
        try {
            var work = store.work(firstLease);
            if (work == null) return;
            var loaded = financial.load(work);
            var saved = loaded.aliases();
            var meeting = work.meeting();
            if (meeting != null && (!meeting.syncId().equals(loaded.syncId()) || saved == null
                    || !meeting.asOf().isEqual(saved.asOf()))) meeting = null;
            if (saved != null && !renew(current, saved, meeting)) return;
            // 모델 없이도 확정된 필수 배정 부족액을 안내할 수 있다.
            if (loaded.shortfall() != null) {
                store.stopShortfall(current.get(), loaded.syncId(), saved, loaded.shortfall());
                return;
            }
            if (!prompts.activationAllowed()) {
                store.stop(current.get(), DISABLED, BLOCKED);
                return;
            }
            if (loaded.prepared() == null) {
                store.stop(current.get(), INPUTS_UNVERIFIED, BLOCKED);
                return;
            }
            try {
                var result = workflow.run(loaded.prepared(), loaded.syncId(), meeting,
                    request -> model.invoke(request.key(), request.runId(), request.dataVersion(), request.payload(), request.evidenceIds()),
                    () -> {
                        // 병렬 PREPARE의 재호출과 조정 작업의 체크포인트가 같은 lease 갱신과 경쟁하지 않게 한다.
                        synchronized (current) {
                            if (store.work(current.get()) == null) throw new LeaseLost();
                        }
                    },
                    draft -> {
                        if (!renew(current, saved, draft)) throw new LeaseLost();
                    });
                store.publish(current.get(), loaded.syncId(), saved, result);
            } catch (AnalysisQuestionState.Waiting waiting) {
                store.pauseQuestion(current.get(), loaded.syncId(), saved, waiting.pending());
            }
        } catch (AnalysisFinancialInputs.MissingComparisonDate missing) {
            store.stop(current.get(), new Issue("COMPARISON_END_DATE_REQUIRED",
                    "비교 종료일 설정을 확인한 뒤 분석을 다시 시작해 주세요.", false), BLOCKED);
        } catch (LeaseLost obsolete) {
            // 이전 토큰으로는 결과나 오류도 저장할 수 없다.
        } catch (BusinessException rejected) {
            switch (rejected.getErrorCode()) {
                case AI_DISABLED -> store.stop(current.get(), DISABLED, BLOCKED);
                case AI_CALL_FAILED, AI_EMPTY_RESPONSE -> store.stop(current.get(), WORK_FAILED, FAILED);
                default -> store.stop(current.get(), INPUTS_UNVERIFIED, BLOCKED);
            }
        } catch (RuntimeException unexpected) {
            store.stop(current.get(), WORK_FAILED, FAILED);
        }
    }

    private boolean renew(AtomicReference<AnalysisRunStore.Lease> current, V5References.Saved aliases,
                          AnalysisWorkflow.Draft draft) {
        synchronized (current) {
            var next = store.checkpoint(current.get(), aliases, draft);
            if (next == null) return false;
            current.set(next);
            return true;
        }
    }

    private static final class LeaseLost extends RuntimeException {}
}
