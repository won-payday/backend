package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.payday.service.PendingPayrollSource;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;

/** 발표용 불변 자료. 별도 승인된 네 시나리오와 정확한 해시가 있을 때만 사용한다. */
final class JudgePreCreditCatalog {
    private static final String ROOT="mock/signup/judge-precredit/";
    private static final int LIMIT=2*1024*1024;
    static final List<String> PERSONAS=List.of("P01","P02","P03","P04");
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(JudgePreCreditCatalog.class);
    private final boolean configured;
    private final LocalDate date;
    private final Map<String,SignupCatalog.Selection> selections;

    private JudgePreCreditCatalog(boolean configured,LocalDate date,Map<String,SignupCatalog.Selection> selections) {
        this.configured=configured;this.date=date;this.selections=Map.copyOf(selections);
    }

    record Manifest(int format,String date,boolean approved,Map<String,String> sha256) {}
    record Choice(String persona,SignupCatalog.Selection selection) {}

    static JudgePreCreditCatalog unconfigured() {
        return new JudgePreCreditCatalog(false,null,Map.of());
    }

    static JudgePreCreditCatalog load() {
        var manifest=new ClassPathResource(ROOT+"manifest.json");
        if(!manifest.exists()){
            // catalog 일부만 배포되어도 구버전 표준/고정 경로로 우회하지 않는다.
            if(PERSONAS.stream().anyMatch(p->new ClassPathResource(ROOT+p+".json").exists())){
                LOG.warn("JUDGE_PRE_CREDIT_CATALOG_INCOMPLETE");
                return new JudgePreCreditCatalog(true,null,Map.of());
            }
            return unconfigured();
        }
        try {
            return read(manifest,persona->new ClassPathResource(ROOT+persona+".json"));
        } catch(RuntimeException invalid) {
            LOG.warn("JUDGE_PRE_CREDIT_CATALOG_INVALID");
            // 손상/미승인 파일이 있는 경우에는 기존 표준 자료로 우회하지 않는다.
            return new JudgePreCreditCatalog(true,null,Map.of());
        }
    }

    static JudgePreCreditCatalog read(Resource manifest,Function<String,Resource> resource) {
        try {
            var mapper=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
            var m=mapper.readValue(bytes(manifest,16384),Manifest.class);
            if(m.format()!=1||!m.approved()||m.sha256()==null
                    ||!m.sha256().keySet().equals(java.util.Set.copyOf(PERSONAS)))throw unavailable();
            LocalDate date=LocalDate.parse(m.date());
            var pending=new PendingPayrollSource();
            var loaded=new TreeMap<String,SignupCatalog.Selection>();
            for(var entry:m.sha256().entrySet()){
                String persona=entry.getKey(),digest=entry.getValue();
                if(digest==null||!digest.matches("[a-f0-9]{64}"))throw unavailable();
                byte[] raw=bytes(resource.apply(persona),LIMIT);
                if(!MessageDigest.isEqual(HexFormat.of().parseHex(digest),MessageDigest.getInstance("SHA-256").digest(raw)))
                    throw unavailable();
                var source=pending.judge(date,persona);
                var catalog=mapper.readValue(raw,SignupCatalog.Catalog.class);
                if(!persona.equals(source.persona())||catalog.approved()||!date.toString().equals(catalog.date())
                        ||!("2026-12-demo-date-"+date+"-pre-credit-"+persona.toLowerCase(java.util.Locale.ROOT)).equals(catalog.version())
                        ||!OffsetDateTime.parse(catalog.sourceAsOf()).isEqual(source.sourceAsOf()))throw unavailable();
                var masters=SignupSqlGuard.judgePreCreditMasters(catalog,persona);
                loaded.put(persona,new SignupCatalog.Selection(catalog,masters));
            }
            return new JudgePreCreditCatalog(true,date,loaded);
        } catch(IOException|java.security.GeneralSecurityException|RuntimeException failure) {
            throw unavailable();
        }
    }

    private static byte[] bytes(Resource resource,int limit)throws IOException {
        try(var input=resource.getInputStream()){
            byte[] raw=input.readNBytes(limit+1);
            if(raw.length>limit)throw unavailable();
            return raw;
        }
    }

    boolean configured(){return configured;}

    List<String> personas(LocalDate day) {
        return day!=null&&day.equals(date)&&selections.keySet().equals(java.util.Set.copyOf(PERSONAS))
                ?PERSONAS:List.of();
    }

    /** 신규 심사위원은 승인된 당일 P01 자료를 각자의 소유 원천으로 독립 복제한다.
     * 발급 정원은 행사 서비스에서 PostgreSQL 가입 잠금 안에 별도로 검사한다.
     */
    Choice chooseP01(OffsetDateTime now) {
        if(now==null||personas(now.atZoneSameInstant(SignupCatalog.KST).toLocalDate()).isEmpty())throw unavailable();
        var selection=selections.get("P01");
        if(OffsetDateTime.parse(selection.catalog().sourceAsOf()).isAfter(now))throw unavailable();
        return new Choice("P01",selection);
    }

    /** 기존 정상 순차 발급 슬롯만 예외로 인정하며 신규 슬롯은 P01만 허용한다. */
    static boolean compatibleExistingSlot(int index,String persona) {
        return index>=0 && ("P01".equals(persona)
                || (index<PERSONAS.size() && PERSONAS.get(index).equals(persona)));
    }

    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
}
