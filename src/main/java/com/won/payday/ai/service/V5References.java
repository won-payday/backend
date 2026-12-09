package com.won.payday.ai.service;


import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 분석 버전마다 서버가 소유하는 가명 매핑. 숫자 PK·상품 원문·고객 메모는 모델에 전달하지 않는다.
 * 동일 세션의 재개에서는 이 매핑을 복원/재사용한다. 절대 REST 요청에서 복원하지 않는다.
 */
public final class V5References {
    public record Source(String kind, long id) {
        @Override public String toString() { return "Source[redacted]"; }
    }
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final long userId;
    private final UUID runId;
    private final long version;
    private final LocalDate baseDate;
    private final OffsetDateTime dataAsOf;
    private final Map<Source,String> refs = new LinkedHashMap<>();
    private final Map<String,Map<String,Object>> evidence = new LinkedHashMap<>();
    // 실제 관측 시각에도 유효했던 모의 견적의 비공개 만료 증빙. wire/REST에 전달하지 않는다.
    private final Map<String,OffsetDateTime> liveQuoteDeadlines = new LinkedHashMap<>();

    public V5References(long userId, UUID runId, long version, OffsetDateTime dataAsOf) {
        if (userId <= 0 || version <= 0 || runId == null || dataAsOf == null) invalid();
        this.userId = userId;
        this.runId = runId;
        this.version = version;
        this.dataAsOf = dataAsOf;
        this.baseDate = dataAsOf.atZoneSameInstant(SEOUL).toLocalDate();
    }

    public void requireScope(long userId, UUID runId, long version, OffsetDateTime dataAsOf) {
        if (this.userId != userId || !this.runId.equals(runId) || this.version != version
                || dataAsOf == null || !this.dataAsOf.isEqual(dataAsOf)) invalid();
    }

    /** DB 소유권 검사를 마친 원천만 등록한다. */
    public synchronized String register(String kind, Long id) {
        if (kind == null || !kind.matches("[a-z][a-z-]*") || id == null || id <= 0) invalid();
        return refs.computeIfAbsent(new Source(kind, id), k -> kind + "-" + UUID.randomUUID());
    }

    public synchronized String ref(String kind, Long id) {
        if (id == null) return null;
        String token = refs.get(new Source(kind, id));
        if (token == null) invalid();
        return token;
    }

    public synchronized Set<String> refsOf(String kind) {
        Set<String> values = new HashSet<>();
        refs.forEach((source, token) -> { if (kind.equals(source.kind())) values.add(token); });
        return Set.copyOf(values);
    }

    public Integer day(LocalDate date) {
        return date == null ? null : Math.toIntExact(ChronoUnit.DAYS.between(baseDate, date));
    }

    public Integer day(OffsetDateTime at) {
        return at == null ? null : day(at.atZoneSameInstant(SEOUL).toLocalDate());
    }

    /** summary는 서버의 고정 설명만 허용하는 호출부에서 제공한다. */
    public synchronized List<String> evidence(String sourceRef, String type, Integer day,
                                               String certainty, String summary) {
        if (!refs.containsValue(sourceRef)) invalid();
        String id = "ev-" + sourceRef;
        var row = new LinkedHashMap<String,Object>();
        row.put("evidence_id", id);
        row.put("source_type", type);
        row.put("source_ref", sourceRef);
        row.put("as_of_day", day);
        row.put("certainty", certainty);
        row.put("summary", summary);
        var previous = evidence.putIfAbsent(id, Collections.unmodifiableMap(row));
        if (previous != null && !previous.equals(row)) invalid();
        return List.of(id);
    }

    public synchronized List<Map<String,Object>> evidenceRows() { return List.copyOf(evidence.values()); }
    public synchronized Set<String> evidenceIds() { return Set.copyOf(evidence.keySet()); }

    synchronized void liveQuote(String ref, OffsetDateTime deadline) {
        if (deadline == null || !refsOf("quote").contains(ref) || !deadline.isAfter(dataAsOf)) invalid();
        var previous = liveQuoteDeadlines.putIfAbsent(ref, deadline);
        if (previous != null && !previous.isEqual(deadline)) invalid();
    }

    /** 같은 검증된 원천을 역할별로 다시 계산하되 공통 근거 맵은 변경하지 않는다. */
    synchronized V5References fork() {
        var copy=new V5References(userId,runId,version,dataAsOf);
        copy.refs.putAll(refs);
        copy.evidence.putAll(evidence);
        copy.liveQuoteDeadlines.putAll(liveQuoteDeadlines);
        return copy;
    }

    /** 세션 내부 전용. 호출자가 JSONB의 비공개 영역에 보존한다. */
    public record Mapping(long userId, UUID runId, long dataVersion, OffsetDateTime dataAsOf,
                          Map<Source,String> values) {
        public Mapping { values = Map.copyOf(values); }
        @Override public String toString() { return "Mapping[redacted]"; }
    }

    public synchronized Mapping serverMapping() { return new Mapping(userId, runId, version, dataAsOf, refs); }

    record Alias(String kind, long id, String token) {}
    record Saved(long owner, UUID runId, long version, OffsetDateTime asOf, List<Alias> aliases,
                 Map<String,OffsetDateTime> liveQuoteDeadlines) {
        Saved {
            aliases = List.copyOf(aliases);
            // null은 구 세션(만료 증빙 미기록), 빈 맵은 새 검산에서 유효 견적 없음이다.
            liveQuoteDeadlines = liveQuoteDeadlines == null ? null : Map.copyOf(liveQuoteDeadlines);
        }
        Saved(long owner, UUID runId, long version, OffsetDateTime asOf, List<Alias> aliases) {
            this(owner,runId,version,asOf,aliases,null);
        }
        @Override public String toString() { return "Saved[redacted]"; }
    }

    synchronized Saved save() {
        return new Saved(userId, runId, version, dataAsOf, refs.entrySet().stream()
                .map(e -> new Alias(e.getKey().kind(), e.getKey().id(), e.getValue())).toList(), liveQuoteDeadlines);
    }

    void restore(Saved saved) {
        if (saved == null) return;
        var values = new LinkedHashMap<Source, String>();
        for (Alias a : saved.aliases()) {
            if (values.putIfAbsent(new Source(a.kind(), a.id()), a.token()) != null) invalid();
        }
        restoreMapping(new Mapping(saved.owner(), saved.runId(), saved.version(), saved.asOf(), values));
        // 만료 증빙은 가명만 복원한 뒤 새 원천/실제 관측 시각으로 다시 작성한다.
    }

    /** 같은 run의 새 버전에도 참조를 유지하되 근거는 다시 생성한다. 저장/복원은 세션 CAS 안에서 수행. */
    public synchronized void restoreMapping(Mapping mapping) {
        if (mapping == null || mapping.userId() != userId || !runId.equals(mapping.runId())
                || mapping.dataVersion() <= 0 || mapping.dataVersion() > version || mapping.dataAsOf() == null
                || mapping.dataAsOf().isAfter(dataAsOf)
                || mapping.dataVersion() == version && !mapping.dataAsOf().isEqual(dataAsOf)) invalid();
        Map<Source,String> saved = mapping.values();
        if (!refs.isEmpty() || !evidence.isEmpty()) invalid();
        Set<String> unique = new HashSet<>();
        for (var e : saved.entrySet()) {
            var source = e.getKey();
            String token = e.getValue();
            if (source == null || source.id() <= 0 || source.kind() == null
                    || !source.kind().matches("[a-z][a-z-]*") || token == null
                    || !token.startsWith(source.kind() + "-") || !unique.add(token)) invalid();
            try { UUID.fromString(token.substring(source.kind().length() + 1)); }
            catch (IllegalArgumentException ex) { invalid(); }
        }
        refs.putAll(saved);
    }

    private static void invalid() {
        throw new IllegalStateException("분석 자료의 소유권 또는 가명 참조가 일치하지 않습니다.");
    }

    @Override public String toString() { return "V5References[redacted]"; }
}
