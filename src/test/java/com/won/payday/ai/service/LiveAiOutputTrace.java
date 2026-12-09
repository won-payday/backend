package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.client.LiveProviderSettings;
import com.won.payday.ai.dto.AnalysisRunDtos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Output-only capture for explicitly approved, synthetic, local live-model tests. */
final class LiveAiOutputTrace implements AutoCloseable {
    private static final String APPROVAL="PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER";
    private static final int MAX_RESPONSE_CHARS=50_000;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final Path directory;
    private final List<Map<String,Object>> events=new ArrayList<>();
    private final List<String> secrets=new ArrayList<>();

    private LiveAiOutputTrace(Path directory,Map<String,String> env) {
        this.directory=directory;
        for(String name:List.of("OPENAI_API_KEY","GEMINI_API_KEY","PAYDAY_JPA_TEST_DB_PASSWORD")) {
            String value=env.get(name);
            if(value!=null&&!value.isBlank()) secrets.add(value);
        }
    }

    static LiveAiOutputTrace disabled() { return new LiveAiOutputTrace(null,Map.of()); }
    boolean enabled() { return directory!=null; }

    static LiveAiOutputTrace open(Map<String,String> env,String provider,String model) throws IOException {
        return openAt(Path.of("build","live-ai-output-traces"),env,provider,model);
    }

    static LiveAiOutputTrace openAt(Path requestedRoot,Map<String,String> env,String provider,String model) throws IOException {
        if(env.get(APPROVAL)==null) return disabled();
        LiveProviderSettings.requireLocal(env);
        if(!"true".equals(env.get("PAYDAY_APPROVED_LIVE_AI_TEST"))
                ||!provider.equals(env.get(APPROVAL))
                ||!provider.equals(env.get("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER")))
            throw new IllegalStateException("출력 기록은 같은 공급자의 승인된 로컬 실모델 테스트만 허용합니다.");
        String sha=env.get("PAYDAY_LIVE_AI_REPORT_SHA");
        if(sha==null||!sha.matches("[0-9a-f]{40}"))
            throw new IllegalStateException("출력 기록 대상 커밋 SHA 명시 필요");
        if(model==null||model.isBlank()) throw new IllegalStateException("출력 기록 모델 누락");
        Path root=requestedRoot.toAbsolutePath().normalize();
        Path parent=root.getParent();
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(parent))
            throw new IOException("AI 출력 기록 경로의 심볼릭 링크는 허용하지 않습니다.");
        Files.createDirectories(root);
        boolean posix=Files.getFileStore(root).supportsFileAttributeView("posix");
        Path dir=posix
                ?Files.createTempDirectory(root,"p01-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                :Files.createTempDirectory(root,"p01-");
        var trace=new LiveAiOutputTrace(dir,env);
        trace.add(Map.of("event","run","provider",provider,"model",model,"sha",sha,"scope","P01 synthetic live test"));
        return trace;
    }

    synchronized void response(String role,String stage,int attempt,boolean review,LlmResult result) {
        if(!enabled()) return;
        String content=result==null?"[NULL]":Objects.toString(result.content(),"[NULL]");
        boolean truncated=content.length()>MAX_RESPONSE_CHARS;
        if(truncated) content=content.substring(0,MAX_RESPONSE_CHARS)+"[TRUNCATED]";
        add(Map.of("event","model-response","role",Objects.toString(role,"unknown"),
                "stage",review?"public-text-review":Objects.toString(stage,"unknown"),
                "attempt",attempt,"response",content,"truncated",truncated,
                "elapsedMillis",result==null?-1:result.elapsedMillis(),
                "finishReason",result==null?"UNKNOWN":Objects.toString(result.finishReason(),"UNKNOWN")));
    }

    synchronized void failure(String role,String stage,int attempt,boolean review,String code) {
        if(!enabled()) return;
        add(Map.of("event","model-call-failed","role",Objects.toString(role,"unknown"),
                "stage",review?"public-text-review":Objects.toString(stage,"unknown"),
                "attempt",attempt,"errorCode",Objects.toString(code,"UNKNOWN")));
    }

    synchronized void question(AnalysisRunDtos.Question question,String selectedAnswer) {
        if(!enabled()) return;
        var choices=question.choices().stream().map(choice->Map.of(
                "label",choice.label(),"amountKrw",Objects.toString(choice.amountKrw(),""))).toList();
        var event=new LinkedHashMap<String,Object>();
        event.put("event","question-shown");
        event.put("askedBy",question.askedBy());
        event.put("scope",question.scope());
        event.put("text",question.text());
        event.put("choices",choices);
        event.put("testAnswer",selectedAnswer);
        add(event);
    }

    Path file() { return directory==null?null:directory.resolve("model-output.jsonl"); }

    private void add(Map<String,Object> event) {
        if(!enabled()) return;
        var safe=new LinkedHashMap<>(event);
        safe.replaceAll((key,value)->value instanceof String s?redact(s):value);
        events.add(safe);
    }

    private String redact(String value) {
        String result=value;
        for(String secret:secrets) result=result.replace(secret,"[REDACTED]");
        return result;
    }

    @Override public synchronized void close() throws IOException {
        if(!enabled()) return;
        Path file=file();
        if(Files.getFileStore(directory).supportsFileAttributeView("posix"))
            Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        else Files.createFile(file);
        int count=events.size();
        try(var writer=Files.newBufferedWriter(file,StandardCharsets.UTF_8,StandardOpenOption.WRITE)) {
            for(var event:events) writer.write(JSON.writeValueAsString(event)+"\n");
        }
        events.clear();
        secrets.clear();
        System.out.printf("LIVE_AI_OUTPUT_TRACE file=%s events=%d%n",file,count);
    }
}
