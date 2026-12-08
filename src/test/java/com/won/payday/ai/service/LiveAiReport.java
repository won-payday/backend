package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.client.LiveProviderSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** 테스트 전용, 승인된 합성 원천의 로컬 열람용. 운영 로그/CI/DB에 본문을 쓰지 않는다. */
final class LiveAiReport implements AutoCloseable {
    private static final String APPROVAL="PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER";
    private final Path directory;
    private final Scope scope;
    enum Scope {
        READY,FULL,ORIGINAL_EXECUTION,COMPARE_FIXTURE;
        boolean followup() { return this!=READY; }
        boolean validLimit(int limit) {
            return switch(this) {
                case READY,ORIGINAL_EXECUTION -> limit>=10&&limit<=40;
                case FULL -> limit>=36&&limit<=40;
                case COMPARE_FIXTURE -> limit==2;
            };
        }
        static Scope from(Map<String,String> env) {
            boolean followup="true".equals(env.get("PAYDAY_LIVE_AI_REPORT_FOLLOWUP"));
            String explicit=env.get("PAYDAY_LIVE_AI_REPORT_SCOPE");
            if (explicit==null) return followup?FULL:READY;
            final Scope selected;
            try { selected=valueOf(explicit); }
            catch(IllegalArgumentException invalid) { throw new IllegalStateException("지원하지 않는 검증 범위"); }
            if (!followup||selected==READY) throw new IllegalStateException("명시 범위에는 후속 승인 필요");
            return selected;
        }
    }
    private final boolean execute;
    private static final String FOLLOWUP_APPROVAL="PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER";
    private static final String EXECUTE_APPROVAL="PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER";
    private static final String DISPOSABLE_CONFIRM="PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM";
    private final List<String> secrets=new ArrayList<>();
    private final List<Entry> entries=new ArrayList<>();
    private final Map<String,String> metadata=new LinkedHashMap<>();
    private boolean completed;
    private static final class Entry {
        final String title;
        final Map<String,String> parts=new LinkedHashMap<>();
        Entry(String title) { this.title=title; }
    }
    private LiveAiReport(Path directory,Scope scope,boolean execute) {
        this.directory=directory; this.scope=scope; this.execute=execute;
    }
    static LiveAiReport disabled() { return new LiveAiReport(null,Scope.READY,false); }
    boolean enabled() { return directory!=null; }
    Scope scope() { return scope; }
    boolean followup() { return scope.followup(); }
    boolean execute() { return execute; }
    // 사전 DB 검사와 승인 판정이 동일한 의도 판별 규칙을 사용한다.
    static boolean executionRequested(Map<String,String> env) {
        return env.containsKey(EXECUTE_APPROVAL)||env.containsKey(DISPOSABLE_CONFIRM);
    }
    static LiveAiReport open(Map<String,String> env,String provider,String model,String day,String clock,String answer,
                             String memo,String source,int limit) throws IOException {
        return openAt(Path.of("build","live-ai-reports"),env,provider,model,day,clock,answer,memo,source,limit);
    }
    // package-private: 단위 테스트는 @TempDir만 사용하며 실제 공급자를 호출하지 않는다.
    static LiveAiReport openAt(Path root,Map<String,String> env,String provider,String model,String day,String clock,
                               String answer,String memo,String source,int limit) throws IOException {
        String approval=env.get(APPROVAL);
        Scope scope=Scope.from(env);
        boolean full=scope.followup();
        boolean execute=executionRequested(env);
        if (scope==Scope.COMPARE_FIXTURE && execute)
            throw new IllegalStateException("합성 변경 비교 범위는 커밋 금지");
        if (!full && (env.containsKey(FOLLOWUP_APPROVAL)||execute))
            throw new IllegalStateException("후속 실행 플래그 및 승인 범위 불일치");
        if (approval==null && !full) return disabled();
        LiveProviderSettings.requireLocal(env);
        if (!provider.equals(approval)||!provider.equals(env.get("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER")))
            throw new IllegalStateException("공급자별 프로젝트 전송 및 로컬 원문 보관 승인 필요");
        if (!scope.validLimit(limit))
            throw new IllegalStateException("검증 범위별 명시 호출 상한 불일치");
        if (full && !provider.equals(env.get(FOLLOWUP_APPROVAL)))
            throw new IllegalStateException("후속 호출 공급자별 별도 승인 필요");
        if (execute && (!provider.equals(env.get(EXECUTE_APPROVAL))
                || !"payday_seed_review:DISPOSABLE".equals(env.get(DISPOSABLE_CONFIRM))
                || !"ACTUAL_DAY".equals(clock)))
            throw new IllegalStateException("당일 일회용 로컬 DB 커밋형 모의 실행의 별도 승인 필요");
        String sha=env.get("PAYDAY_LIVE_AI_REPORT_SHA");
        if (sha==null||!sha.matches("[0-9a-f]{40}")) throw new IllegalStateException("리포트 Git SHA 명시 필요");
        root=root.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(root)||Files.isSymbolicLink(root.getParent())) throw new IOException("리포트 경로 심볼릭 링크 금지");
        Files.createDirectories(root);
        boolean posix=Files.getFileStore(root).supportsFileAttributeView("posix");
        var dir=posix?Files.createTempDirectory(root,"p01-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                :Files.createTempDirectory(root,"p01-");
        var report=new LiveAiReport(dir,scope,execute);
        for(String name:List.of("OPENAI_API_KEY","GEMINI_API_KEY","PAYDAY_JPA_TEST_DB_PASSWORD")) report.secret(env.get(name));
        report.metadata.put("Git SHA (실행자 지정)",sha);
        report.metadata.put("공급자 / 모델",provider+" / "+model);
        report.metadata.put("검증 범위",scope.name());
        report.metadata.put("합성 고객",scope==Scope.COMPARE_FIXTURE?"독립 1,000원 합성 수정 fixture (P01 아님)":"P01");
        report.metadata.put("기준일 / 재현 모드",scope==Scope.COMPARE_FIXTURE?"2026-12-03 / 합성 계산 fixture; DB는 격리 확인용":day+" / "+clock);
        report.metadata.put("원천 기준시각",scope==Scope.COMPARE_FIXTURE?"2026-12-03T09:00:00+09:00 (합성 fixture)":source);
        report.metadata.put("질문 선택 / 메모",scope==Scope.COMPARE_FIXTURE?"범위 밖":answer+" / "+memo);
        report.metadata.put("최대 공급자 호출",Integer.toString(limit));
        report.metadata.put("후속 절차",switch(scope) {
            case READY -> "READY까지";
            case FULL -> "의견 6조합·실제 변경 비교·적용·승인·실행 전 확인";
            case ORIGINAL_EXECUTION -> "실제 후보 READY·원안 적용·승인·실행 전 확인; 의견/변경 비교 제외";
            case COMPARE_FIXTURE -> "합성 원안 Java 실제 변경 검산 및 common.compare만 실제 모델 호출; P01/REST/실행 제외";
        });
        report.metadata.put("DB 모드",scope==Scope.COMPARE_FIXTURE?"격리 검사만; 금융/세션 DB 쓰기 없음":execute?"당일 일회용 DB 커밋형 — 증권 입금 1건":"기본 롤백");
        return report;
    }
    synchronized void secret(String value) {
        if(enabled()&&value!=null&&!value.isBlank()&&!secrets.contains(value)) secrets.add(value);
    }
    synchronized void stage(String title,String content) {
        if(!enabled()) return;
        var e=new Entry(title); e.parts.put("기록",content); entries.add(e);
    }
    synchronized int beginCall(String key,String system,String user) {
        if(!enabled()) return 0;
        var e=new Entry("실제 모델 요청 | "+key);
        e.parts.put("System prompt",system); e.parts.put("User JSON",user);
        entries.add(e); return entries.size();
    }
    synchronized void endCall(int id,LlmResult result) {
        if(!enabled()||id==0) return;
        var e=entries.get(id-1);
        e.parts.put("공급자 반환 (금융 검증 전)",result==null?"[NULL]":result.content());
        if(result!=null) e.parts.put("사용량 / 종료", "elapsedMillis="+result.elapsedMillis()
                +" | input="+result.promptTokens()+" | output="+result.completionTokens()+" | total="+result.totalTokens()
                +" | finishReason="+result.finishReason()+" | outputState="+result.outputState());
    }
    synchronized void failedCall(int id,Throwable failure) {
        if(!enabled()||id<=0) return;
        // 업무 오류는 고정 enum만 기록한다. 임의 예외 메시지/원인/공급자 본문은 보관하지 않는다.
        String code=failure instanceof com.won.payday.global.exception.BusinessException rejected
                ?rejected.getErrorCode().name():failure instanceof Error?"TEST_ERROR":"UNEXPECTED_RUNTIME";
        entries.get(id-1).parts.put("호출 실패","errorCode="+code
                +" | 예외 본문 미보관. 공급자 반환 시간·토큰·종료 정보 미제공(UNKNOWN).");
    }
    synchronized void complete() { completed=true; }
    private String safe(String raw) {
        String value=Objects.toString(raw,"[NULL]");
        // 보관 전에 알려진 비밀을 제거. JSON 이스케이프 형태도 함께 제거한다.
        for(String secret:secrets.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
            String escaped=secret.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r").replace("\t","\\t");
            value=value.replace(secret,"[REDACTED]").replace(escaped,"[REDACTED]");
        }
        return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");
    }
    Path file() { return directory==null?null:directory.resolve("report.html"); }
    @Override public synchronized void close() throws IOException {
        if(!enabled()) return;
        var html=new StringBuilder("""
                <!doctype html><html lang="ko"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
                <title>우리WON 페이데이 | 실모델 검증</title><style>
                *{box-sizing:border-box}body{margin:0;background:#edf2f8;color:#142641;font:15px/1.65 system-ui,sans-serif}
                main{max-width:1100px;margin:auto;padding:32px 20px}header{background:#143766;color:white;padding:28px;border-radius:14px}
                h1{margin:0;font-size:26px}h2{font-size:18px;margin:8px 0}dl{display:grid;grid-template-columns:180px 1fr;gap:5px 16px}
                dt{font-weight:700}dd{margin:0;overflow-wrap:anywhere}article{background:white;border:1px solid #d1dce9;border-radius:12px;margin:16px 0;padding:18px}
                details{border-top:1px solid #dce5ef;padding:8px 0}summary{cursor:pointer;font-weight:650;color:#20518b}
                pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:620px;overflow:auto;background:#f4f7fb;border-radius:8px;padding:14px;font:13px/1.5 monospace}
                .note{background:#fff4d9;border-radius:8px;padding:12px}.meta{background:white;padding:14px;border-radius:10px;margin:16px 0}
                @media(max-width:640px){dl{grid-template-columns:1fr}main{padding:12px}}
                </style></head><body><main><header><h1>우리WON 페이데이 · 실제 AI 입출력</h1>
                <p>승인된 합성 데이터 로컬 검증 전용 · 외부 공유/커밋/업로드 금지</p></header>
                <div class="meta"><h2>실행 상태
                """);
        html.append(completed?" · TEST STEPS PASSED":" · INCOMPLETE / FAILED").append("</h2><dl>");
        metadata.forEach((k,v)->html.append("<dt>").append(safe(k)).append("</dt><dd>").append(safe(v)).append("</dd>"));
        html.append("</dl></div><p class=\"note\">공급자 반환 원문은 검증 전 제안이며 서버 공개 결과와 다를 수 있습니다. 알려진 비밀은 REDACTED. 실제 금융 거래·운영 FE·DEV 실행은 범위 밖입니다. 합성 모의 입금은 커밋형 옵션에서만 검증하며 기본 롤백/미도달 단계는 NOT_RUN입니다. JUnit 전체 결과는 별도 확인하세요.</p>");
        for(int i=0;i<entries.size();i++) {
            var entry=entries.get(i);
            html.append("<article><h2>").append(String.format(Locale.ROOT,"%02d",i+1)).append(" · ").append(safe(entry.title)).append("</h2>");
            for(var part:entry.parts.entrySet()) html.append("<details").append(part.getKey().equals("기록")||part.getKey().equals("사용량 / 종료")?" open":"")
                    .append("><summary>").append(safe(part.getKey())).append("</summary><pre>").append(safe(part.getValue())).append("</pre></details>");
            html.append("</article>");
        }
        html.append("</main></body></html>");
        var path=file();
        if(Files.getFileStore(directory).supportsFileAttributeView("posix"))
            Files.createFile(path,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        else Files.createFile(path);
        Files.writeString(path,html.toString(),StandardCharsets.UTF_8,StandardOpenOption.WRITE);
        // 본문/절대 경로는 로그에 쓰지 않는다. 실행별 별도 파일이라 기존 결과를 덮어쓰지 않는다.
        System.out.printf("LIVE_AI_REPORT directory=%s status=%s%n",directory.getFileName(),completed?"TEST_STEPS_PASSED":"INCOMPLETE");
    }
}
