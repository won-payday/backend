package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.Opinion;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** READY 상태와 독립된 요청별 작업권. 영구 계획에는 저장하지 않는다. */
record AnalysisOpinionState(List<Entry> entries, Map<String,AnalysisRunState.Receipt> receipts) {
    // 임시 세션 수명 전체의 새 키 상한. 기존 영수증을 삭제하지 않아 동일 키 충돌 판정은 유지한다.
    static final int MAX_RECEIPTS = 128;
    private static final Issue EXPIRED = new Issue(ErrorCode.AI_CALL_FAILED.getCode(),
            "의견 작업 시간이 만료되었습니다. 새 요청으로 다시 시도해 주세요.",true);

    AnalysisOpinionState {
        entries = entries == null ? List.of() : List.copyOf(entries);
        receipts = receipts == null ? Map.of() : Map.copyOf(receipts);
    }

    static AnalysisOpinionState empty() { return new AnalysisOpinionState(List.of(),Map.of()); }
    AnalysisOpinionState reset() { return new AnalysisOpinionState(List.of(),receipts); }

    record Entry(String candidateId,String opponentRole,UUID token,OffsetDateTime workExpiresAt,
                 Map<String,Object> challenge,Map<String,Object> reply,String topicId,Issue issue,
                 AnalysisOpinionProjection.Source challengeSource,AnalysisOpinionProjection.Source replySource) {
        Entry(String candidateId,String opponentRole,UUID token,OffsetDateTime workExpiresAt,
                Map<String,Object> challenge,Map<String,Object> reply,String topicId,Issue issue) {
            this(candidateId,opponentRole,token,workExpiresAt,challenge,reply,topicId,issue,null,null);
        }
        boolean active(OffsetDateTime time) {
            return token != null && workExpiresAt != null && workExpiresAt.isAfter(time);
        }
        Entry renew(UUID nextToken,OffsetDateTime expiry) {
            return new Entry(candidateId,opponentRole,nextToken,expiry,challenge,reply,topicId,null,challengeSource,replySource);
        }
        Entry accept(Map<String,Object> speech,String topic,AnalysisOpinionProjection.Source source,OffsetDateTime expiry) {
            return challenge == null
                    ? new Entry(candidateId,opponentRole,token,expiry,speech,null,topic,null,source,null)
                    : new Entry(candidateId,opponentRole,null,null,challenge,speech,topicId,null,challengeSource,source);
        }
        Entry fail(Issue failure) {
            return new Entry(candidateId,opponentRole,null,null,challenge,reply,topicId,failure,challengeSource,replySource);
        }
        Opinion view(OffsetDateTime time) {
            boolean complete = reply != null;
            boolean running = !complete && active(time);
            Issue failure = issue != null ? issue : !complete && !running ? EXPIRED : null;
            return new Opinion(candidateId,opponentRole,complete ? "COMPLETED" : running ? "RUNNING" : "FAILED",
                    id(challenge),id(reply),failure == null ? List.of() : List.of(failure));
        }
        private static String id(Map<String,Object> speech) {
            return speech == null ? null : (String)speech.get("messageId");
        }
        @Override public String toString() { return "OpinionEntry[redacted]"; }
    }

    Entry find(String candidate,String opponent) {
        return entries.stream().filter(e -> e.candidateId().equals(candidate) && e.opponentRole().equals(opponent))
                .findFirst().orElse(null);
    }
    AnalysisOpinionState replace(Entry next) {
        var copy = new ArrayList<>(entries);
        var old = find(next.candidateId(),next.opponentRole());
        if (old == null) {
            if (copy.size() >= 6) throw new IllegalStateException("의견 조합 한도 초과");
            copy.add(next);
        } else copy.set(copy.indexOf(old),next);
        return new AnalysisOpinionState(copy,receipts);
    }
    AnalysisOpinionState receipt(String key,AnalysisRunState.Receipt receipt) {
        if (!receipts.containsKey(key) && receipts.size() >= MAX_RECEIPTS)
            throw new BusinessException(ErrorCode.OPINION_REQUEST_LIMIT);
        var next = new LinkedHashMap<>(receipts);
        next.put(key,receipt);
        return new AnalysisOpinionState(entries,next);
    }
    List<Opinion> views(OffsetDateTime time) { return entries.stream().map(e -> e.view(time)).toList(); }
    boolean hasActive(OffsetDateTime time) { return entries.stream().anyMatch(e -> e.active(time)); }

    List<Map<String,Object>> speeches(List<Map<String,Object>> openings) {
        var all = new ArrayList<>(openings);
        for (var entry : entries) {
            if (entry.challenge()!=null) all.add(entry.challenge());
            if (entry.reply()!=null) all.add(entry.reply());
        }
        all.sort(Comparator.comparingInt(m -> ((Number)m.get("seq")).intValue()));
        return List.copyOf(all);
    }
    @Override public String toString() { return "AnalysisOpinionState[redacted]"; }
}
