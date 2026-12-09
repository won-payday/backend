package com.won.payday.mydata.service;

import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.mydata.dto.MydataDtos.ScopeResult;
import com.won.payday.mydata.dto.MydataDtos.Status;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 합성 조회 증빙을 재생한다. 성공을 만들거나 원본을 덮어쓰지 않는다. */
@Component
@RequiredArgsConstructor
public class MockSourceReplay {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final FinanceSyncRepository source;
    private final JdbcTemplate jdbc;

    public record Proof(ScopeResult result, String fingerprint, List<Long> evidenceIds) {
        public boolean complete() { return result.status()==Status.SUCCESS || result.status()==Status.EMPTY; }
    }

    public Map<String,Proof> snapshot(long owner, OffsetDateTime sourceAsOf) {
        Objects.requireNonNull(sourceAsOf);
        var rows=source.findAllOwnedByUserId(owner);
        Map<String,Proof> result=new LinkedHashMap<>();
        for (Scope scope:Scope.values()) result.put(scope.key, normalize(owner, scope, rows, sourceAsOf));
        return result;
    }

    private Proof normalize(long owner, Scope scope, List<FinanceSync> rows, OffsetDateTime sourceAsOf) {
        var matching=rows.stream().filter(r -> Objects.equals(r.getUserId(),owner)
                && scope.institution.code().equals(r.getInstitutionCode())
                && scope.endpoint.equals(r.getEndpointCode())
                && scope.sourceSystem().equals(r.getSourceSystem())).toList();
        // 집계 원본과 분리된 과거 적금 거래 범위만 허용한다.
        var main=matching.stream().filter(r -> key(r,":MOCK_AGGREGATED")).toList();
        var history=matching.stream().filter(r -> key(r,":MOCK_SAVINGS_HISTORY")).toList();
        if (main.size()!=1 || (scope!=Scope.BANK_TRANSACTION && !history.isEmpty())
                || history.size()>1 || matching.size()!=main.size()+history.size()) {
            return unknown(scope,"조회 근거 미확인");
        }
        List<FinanceSync> selected=new ArrayList<>(main);
        selected.addAll(history);
        if (selected.stream().anyMatch(r -> r.getRequestedAt()==null || !r.getRequestedAt().toInstant().equals(sourceAsOf.toInstant())
                || (r.getLookupStatus()==LookupStatus.SUCCESS && (r.getDataAsOf()==null
                || !r.getDataAsOf().toInstant().equals(sourceAsOf.toInstant())))
                || (r.getDataAsOf()!=null && (r.getDataAsOf().isAfter(r.getRequestedAt())
                || !r.getDataAsOf().toInstant().equals(sourceAsOf.toInstant())))
                || r.getRangeStart()==null || r.getRangeEnd()==null || r.getRangeEnd().isBefore(r.getRangeStart()))) {
            return unknown(scope,"합성 조회 기준시점 미확인");
        }
        if (!history.isEmpty() && !history.getFirst().getRangeEnd().isBefore(main.getFirst().getRangeStart())) {
            return unknown(scope,"조회 기간 중복");
        }
        var ids=selected.stream().map(FinanceSync::getId).toList();
        var facts=selected.stream().map(r -> Arrays.asList(r.getId(),r.getScopeKey(),r.getLookupStatus().name(),
                r.getRequestedAt().toString(),Objects.toString(r.getDataAsOf(),null),r.getRangeStart().toString(),r.getRangeEnd().toString(),
                r.getResultCount(),r.getAllPagesFetched(),r.getResponseCode(),r.getErrorCode())).toList();
        String fingerprint=sha256(JSON.writeValueAsString(List.of(facts, dataRevision(owner,scope))));
        if (selected.stream().anyMatch(r -> r.getLookupStatus()==LookupStatus.NOT_CONNECTED))
            return new Proof(new ScopeResult(scope.key,Status.NOT_CONNECTED,null,null,false,"원천 미연결"),fingerprint,List.of());
        if (selected.stream().anyMatch(r -> r.getLookupStatus()==LookupStatus.FAILED))
            return new Proof(new ScopeResult(scope.key,Status.FAILED,null,null,false,"모의 조회 실패"),fingerprint,List.of());
        if (selected.stream().anyMatch(r -> r.getLookupStatus()!=LookupStatus.SUCCESS
                || !Boolean.TRUE.equals(r.getAllPagesFetched()) || r.getResultCount()==null || r.getResultCount()<0))
            return new Proof(new ScopeResult(scope.key,Status.PARTIAL,null,null,false,"완전 조회 미확인"),fingerprint,List.of());
        // 성공 표기 자체만 신뢰하지 않고 합성 정규화 행 및 원천 FK 건수를 대조한다.
        for (FinanceSync row : selected) {
            if (!Objects.equals(row.getResultCount().longValue(), actualCount(owner, scope, row.getId()))) {
                return unknown(scope,"원천 건수와 조회 증빙 불일치");
            }
        }
        long count=selected.stream().mapToLong(r -> r.getResultCount()).sum();
        if (count>Integer.MAX_VALUE) return unknown(scope,"조회 건수 초과");
        return new Proof(new ScopeResult(scope.key,count==0?Status.EMPTY:Status.SUCCESS,
                sourceAsOf.toString(),(int)count,true,null),fingerprint,ids);
    }

    private static boolean key(FinanceSync row,String suffix) {
        return row.getScopeKey()!=null && row.getScopeKey().matches("P0[1-5]"+suffix);
    }
    private static Proof unknown(Scope scope,String warning) {
        return new Proof(new ScopeResult(scope.key,Status.UNKNOWN,null,null,false,warning),null,List.of());
    }

    // 원천별 업무 행의 정규 JSON digest만 DB에서 반환한다. 메모/금융 원문은 기록·반환하지 않는다.
    // endpoint와 table/join은 enum에 대응하는 고정 SQL만 사용한다. 고객 ID는 바인딩한다.
    // 고객 분류 결과와 분류 출처는 원천이 아니므로 digest에서 뺀다(자동 분류가 동기화 증빙을 깨지 않게).
    static final String BANK_TRANSACTION_DIGEST="to_jsonb(x)-'category'-'classification_status'-'classification_source'-'consumption_included'-'cashflow_included'-'expense_schedule_id'";
    static final String CARD_USAGE_DIGEST="to_jsonb(x)-'category'-'classification_status'-'classification_source'-'consumption_included'";
    private String dataRevision(long owner,Scope scope) {
        List<String> parts=new ArrayList<>();
        switch(scope) {
            case BANK_ACCOUNT, BANK_SAVINGS, BANK_DETAIL -> {
                parts.add(digest("bank_account x","x.user_id",owner));
                parts.add(digest("savings_contract x","x.user_id",owner));
                if(scope==Scope.BANK_ACCOUNT) parts.add(digest("loan x","x.user_id",owner));
            }
            case BANK_TRANSACTION -> {
                // 고객의 지출 분류 및 서비스 내부 일정/매칭은 기관이 내려준 원천과 분리한다.
                // #17은 이를 변경할 때 분석 자료 버전을 무효화하되 동의·조회 자체를 다시 요구하지 않는다.
                parts.add(digest("bank_transaction x join bank_account a on a.id=x.account_id","a.user_id",owner,
                        BANK_TRANSACTION_DIGEST));
                parts.add(digest("savings_deposit x join savings_contract a on a.id=x.contract_id","a.user_id",owner));
            }
            case BANK_LOAN, BANK_LOAN_DETAIL -> parts.add(digest("loan x","x.user_id",owner));
            case BANK_LOAN_TRANSACTION -> parts.add(digest("loan_repayment x join loan a on a.id=x.loan_id","a.user_id",owner));
            case BANK_AUTO_TRANSFER -> parts.add(digest("auto_transfer x join bank_account a on a.id=x.source_account_id","a.user_id",owner));
            case CARD_BILL, CARD_BILL_DETAIL -> {
                parts.add(digest("card_bill x","x.user_id",owner));
                parts.add(digest("card_bill_line x join card_bill b on b.id=x.bill_id join card c on c.id=x.card_id and c.user_id=b.user_id","b.user_id",owner));
            }
            case CARD_TRANSACTION -> {
                parts.add(digest("card x","x.user_id",owner));
                parts.add(digest("card_usage x join card a on a.id=x.card_id","a.user_id",owner,
                        CARD_USAGE_DIGEST));
            }
            case SEC_ACCOUNT, SEC_DETAIL -> parts.add(digest("securities_account x","x.user_id",owner));
            case SEC_TRANSACTION -> parts.add(digest("securities_transaction x join securities_account a on a.id=x.account_id","a.user_id",owner));
            case SEC_HOLDING -> parts.add(digest("securities_holding x join securities_account a on a.id=x.account_id","a.user_id",owner));
        }
        return sha256(String.join(":",parts));
    }
    private long actualCount(long owner, Scope scope, long syncId) {
        return switch(scope) {
            case BANK_ACCOUNT -> ownedCount("bank_account x","x.user_id",owner)
                    +ownedCount("savings_contract x","x.user_id",owner)+ownedCount("loan x","x.user_id",owner);
            case BANK_SAVINGS -> ownedCount("savings_contract x","x.user_id",owner);
            case BANK_DETAIL -> linkedCount("bank_account x","x.user_id",owner,syncId)
                    +linkedCount("savings_contract x","x.user_id",owner,syncId);
            case BANK_TRANSACTION -> linkedCount("bank_transaction x join bank_account a on a.id=x.account_id","a.user_id",owner,syncId)
                    +linkedCount("savings_deposit x join savings_contract a on a.id=x.contract_id","a.user_id",owner,syncId);
            case BANK_LOAN -> ownedCount("loan x","x.user_id",owner);
            case BANK_LOAN_DETAIL -> linkedCount("loan x","x.user_id",owner,syncId);
            case BANK_LOAN_TRANSACTION -> linkedCount("loan_repayment x join loan a on a.id=x.loan_id","a.user_id",owner,syncId);
            case BANK_AUTO_TRANSFER -> linkedCount("auto_transfer x join bank_account a on a.id=x.source_account_id","a.user_id",owner,syncId);
            case CARD_BILL -> linkedCount("card_bill x","x.user_id",owner,syncId);
            // 상세 청구 행은 bill_id로 연결되며 자체 sync_id가 없다.
            case CARD_BILL_DETAIL -> ownedCount("card_bill_line x join card_bill b on b.id=x.bill_id join card c on c.id=x.card_id and c.user_id=b.user_id","b.user_id",owner);
            case CARD_TRANSACTION -> linkedCount("card x","x.user_id",owner,syncId)
                    +linkedCount("card_usage x join card a on a.id=x.card_id","a.user_id",owner,syncId);
            case SEC_ACCOUNT -> ownedCount("securities_account x","x.user_id",owner);
            case SEC_DETAIL -> linkedCount("securities_account x","x.user_id",owner,syncId);
            case SEC_TRANSACTION -> linkedCount("securities_transaction x join securities_account a on a.id=x.account_id","a.user_id",owner,syncId);
            case SEC_HOLDING -> linkedCount("securities_holding x join securities_account a on a.id=x.account_id","a.user_id",owner,syncId);
        };
    }
    private long ownedCount(String from,String ownerColumn,long owner) {
        return jdbc.queryForObject("SELECT count(*) FROM "+from+" WHERE "+ownerColumn+"=?",Long.class,owner);
    }
    private long linkedCount(String from,String ownerColumn,long owner,long syncId) {
        return jdbc.queryForObject("SELECT count(*) FROM "+from+" WHERE "+ownerColumn+"=? AND x.sync_id=?",Long.class,owner,syncId);
    }

    private String digest(String from,String ownerColumn,long owner) {
        return digest(from,ownerColumn,owner,"to_jsonb(x)");
    }
    // 모든 식과 테이블/컬럼은 위 enum 분기에서 고정한다. 요청/LLM 값을 SQL로 조립하지 않는다.
    private String digest(String from,String ownerColumn,long owner,String sourceFields) {
        return jdbc.queryForObject("SELECT encode(sha256(convert_to(COALESCE(jsonb_agg("+sourceFields+" ORDER BY x.id)::text,'[]'),'UTF8')),'hex') FROM "
                +from+" WHERE "+ownerColumn+"=?",String.class,owner);
    }
    public static String sha256(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
}
