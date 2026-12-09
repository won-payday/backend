package com.won.payday.execution.service;

import com.won.payday.global.domain.FinanceEnums.AllocationPurpose;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 단일 모의 PostgreSQL 원천의 실제 정규 행을 변경한다. 외부 금융 호출·매수 없음. */
@Component
@RequiredArgsConstructor
class MockExecutionLedger {
    private final JdbcTemplate jdbc;
    record Movement(long bankTransactionId,Map<Long,Integer> countIncrements,Long principal,Long fee,Long interest,Long other) {}

    Movement transfer(long owner,ApprovalExecutionService.ExecutionValidation v,long amount,String key,OffsetDateTime at) {
        var i=v.item(); var a=v.account(); var proof=v.proof();
        LocalDate day=at.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
        if(!at.isAfter(proof.sourceAsOf())||!day.equals(i.getScheduledDate())||!WonAmount.isValid(amount)||amount<=0)
            throw invalid();
        long bankSync=source(proof,Scope.BANK_TRANSACTION);
        boolean debt=i.getPurpose()==AllocationPurpose.EXTRA_REPAYMENT;
        long bankAfter=a.getBalance()-amount;
        if(bankAfter<0||a.getWithdrawableAmount()<amount)throw new BusinessException(ErrorCode.INSUFFICIENT_FUNDS);
        one(jdbc.update("""
                UPDATE bank_account SET balance=balance-?,withdrawable_amount=withdrawable_amount-?
                WHERE id=? AND user_id=? AND balance=? AND withdrawable_amount=?
                """,amount,amount,a.getId(),owner,a.getBalance(),a.getWithdrawableAmount()));
        long bank=required(jdbc.queryForObject("""
                INSERT INTO bank_transaction(account_id,sync_id,external_txn_id,source_row_key,dedup_status,
                    trans_date,trans_at,direction,amount,balance_after,memo_masked,category,classification_status,
                    consumption_included,cashflow_included)
                VALUES (?,?,?,?,'CONFIRMED',?,?,'OUT',?,?,?,?,'CONFIRMED',false,true) RETURNING id
                """,Long.class,a.getId(),bankSync,key,key,day,at,amount,bankAfter,
                debt?"모의 추가 대출 상환":"모의 추가 저축·투자 이체",debt?"FIXED_DEBT":"FIXED_SAVING"));
        var increments=new HashMap<Long,Integer>(); increments.put(bankSync,1);
        Long principal=null,fee=null,interest=null,other=null;
        switch(i.getPurpose()) {
            case SECURITIES_DEPOSIT -> {
                long target=i.getSecuritiesAccountId();
                var current=jdbc.queryForMap("""
                        SELECT cash_balance,withdrawable_amount FROM securities_account
                        WHERE id=? AND user_id=? AND currency_code='KRW' AND is_account_link=false
                        """,target,owner);
                long cash=requiredMoney(current.get("cash_balance"));
                Long wd=nullableMoney(current.get("withdrawable_amount"));
                long after=add(cash,amount);
                if(wd!=null&&wd>cash)throw invalid();
                one(jdbc.update("""
                        UPDATE securities_account SET cash_balance=?,withdrawable_amount=?
                        WHERE id=? AND user_id=? AND cash_balance=?
                        """,after,wd==null?null:add(wd,amount),target,owner,cash));
                long sync=source(proof,Scope.SEC_TRANSACTION);
                long tx=required(jdbc.queryForObject("""
                        INSERT INTO securities_transaction(account_id,sync_id,source_row_key,external_txn_id,bank_transaction_id,
                            trans_date,trans_at,trans_type,trans_type_detail,amount,settlement_amount,balance_after,status)
                        VALUES (?,?,?,?,?,?,?,'CASH_DEPOSIT','모의 예수금 입금',?,?,?,'COMPLETED') RETURNING id
                        """,Long.class,target,sync,key,key,bank,day,at,amount,amount,after));
                match(bank,tx,"SECURITIES_TRANSFER",amount,at);
                increments.merge(sync,1,Integer::sum);
            }
            case SAVING_DEPOSIT -> {
                long target=i.getSavingsContractId();
                long balance=requiredMoney(jdbc.queryForObject("SELECT balance FROM savings_contract WHERE id=? AND user_id=?",Long.class,target,owner));
                long after=add(balance,amount);
                // 자동납입 인정회차·중도해지 가능액은 직접 추가 납입의 결과로 추정하지 않는다.
                one(jdbc.update("""
                        UPDATE savings_contract SET balance=?,withdrawable_amount=NULL
                        WHERE id=? AND user_id=? AND balance=?
                        """,after,target,owner,balance));
                long tx=required(jdbc.queryForObject("""
                        INSERT INTO savings_deposit(contract_id,sync_id,source_row_key,external_txn_id,bank_transaction_id,
                            transaction_date,transaction_at,transaction_type,amount,balance_after,transfer_method,status)
                        VALUES (?,?,?,?,?,?,?,'DEPOSIT',?,?,'MANUAL','COMPLETED') RETURNING id
                        """,Long.class,target,bankSync,key,key,bank,day,at,amount,after));
                match(bank,tx,"SAVING_PAYMENT",amount,at);
                increments.merge(bankSync,1,Integer::sum);
            }
            case EXTRA_REPAYMENT -> {
                var q=v.condition().quote();
                if(q==null||q.totalDebitKrw()==null||q.totalDebitKrw()!=amount||q.principalKrw()<=0
                        ||q.feeKrw()==null||q.settlementInterestKrw()==null||q.otherCostKrw()==null
                        ||!at.isBefore(q.validUntil()))throw changed();
                principal=q.principalKrw();fee=q.feeKrw();interest=q.settlementInterestKrw();other=q.otherCostKrw();
                if(add(add(principal,fee),add(interest,other))!=amount)throw changed();
                long loan=i.getLoanId();
                var current=jdbc.queryForMap("""
                        SELECT remaining_principal,reported_loan_balance,overdue_amount,
                            exemption_remaining_amount,fee_exempt_date
                        FROM loan WHERE id=? AND user_id=? AND status='ACTIVE'
                        """,loan,owner);
                long before=requiredMoney(current.get("remaining_principal"));
                if(!Objects.equals(nullableMoney(current.get("reported_loan_balance")),before)
                        ||!Objects.equals(nullableMoney(current.get("overdue_amount")),0L)
                        ||principal>=before)throw changed();
                // 면제 사용량 및 기타 정산의 상세 약정이 없으면 차감하지 않는다.
                // 완납·일정 재산정/면제 사용을 추정하지 않고 보류한다.
                LocalDate feeFree=current.get("fee_exempt_date")==null?null:
                        (current.get("fee_exempt_date") instanceof LocalDate d?d:((Date)current.get("fee_exempt_date")).toLocalDate());
                boolean noUse=feeFree!=null&&!day.isBefore(feeFree)
                        ||Objects.equals(nullableMoney(current.get("exemption_remaining_amount")),0L);
                if(!noUse||other!=0)throw changed();
                // 같은 대출의 이전 성공으로 견적 발행 시점의 원금이 바뀌었다면 재견적 없이 실행 금지.
                if(required(jdbc.queryForObject("""
                        SELECT count(*) FROM allocation_execution e JOIN allocation_item x ON x.id=e.item_id
                        JOIN allocation_plan p ON p.id=e.plan_id JOIN loan_repayment_quote q ON q.id=?
                        WHERE p.user_id=? AND x.loan_id=? AND e.status IN ('EXECUTED','PARTIALLY_EXECUTED')
                        AND e.executed_at>=q.quote_as_of
                        """,Long.class,i.getQuoteId(),owner,loan))!=0)throw changed();
                long after=before-principal;
                one(jdbc.update("""
                        UPDATE loan SET remaining_principal=?,reported_loan_balance=?
                        WHERE id=? AND user_id=? AND remaining_principal=?
                        """,after,after,loan,owner,before));
                long sync=source(proof,Scope.BANK_LOAN_TRANSACTION);
                long tx=required(jdbc.queryForObject("""
                        INSERT INTO loan_repayment(loan_id,sync_id,source_row_key,external_txn_id,bank_transaction_id,
                            trans_date,trans_at,transaction_type,amount,principal_amount,interest_amount,
                            refunded_interest_amount,prepayment_fee_amount,exempt_principal_amount,balance_after,status)
                        VALUES (?,?,?,?,?,?,?,'REPAYMENT',?,?,?,0,?,0,?,'COMPLETED') RETURNING id
                        """,Long.class,loan,sync,key,key,bank,day,at,amount,principal,interest,fee,after));
                match(bank,tx,"LOAN_PAYMENT",amount,at); increments.merge(sync,1,Integer::sum);
            }
            default -> throw invalid();
        }
        // 같은 모의 고객의 현재 스냅샷을 재발행한다. 이미 알려진 값만 새 시점에 이어가고
        // 미확인/이전 관측 자료는 덮어쓰지 않는다. 실제 기관 조회나 미래 시세를 합성하지 않는다.
        for(String table:List.of("bank_account","savings_contract","loan"))
            jdbc.update("UPDATE "+table+" SET balance_as_of=? WHERE user_id=? AND balance_as_of=?",at,owner,proof.sourceAsOf());
        jdbc.update("UPDATE securities_account SET valuation_at=?,base_date=? WHERE user_id=? AND valuation_at=?",at,day,owner,proof.sourceAsOf());
        jdbc.update("""
                UPDATE securities_holding h SET valuation_at=?,base_date=?
                FROM securities_account a WHERE h.account_id=a.id AND a.user_id=? AND h.valuation_at=?
                """,at,day,owner,proof.sourceAsOf());
        jdbc.update("UPDATE card_bill SET as_of=? WHERE user_id=? AND as_of=?",at,owner,proof.sourceAsOf());
        return new Movement(bank,Map.copyOf(increments),principal,fee,interest,other);
    }

    private void match(long bank,long target,String type,long amount,OffsetDateTime at) {
        String column=switch(type){case "SECURITIES_TRANSFER"->"securities_transaction_id";case "SAVING_PAYMENT"->"savings_deposit_id";
            case "LOAN_PAYMENT"->"loan_repayment_id";default->throw invalid();};
        one(jdbc.update("INSERT INTO transaction_match(bank_transaction_id,"+column+",match_type,matched_amount,match_status,matched_at) VALUES (?,?,?,?,'CONFIRMED',?)",
                bank,target,type,amount,at));
    }
    private long source(VerifiedSync proof,Scope scope) {
        var p=proof.proofs().get(scope.key);
        if(p==null||!p.complete())throw invalid();
        var ids=jdbc.query("""
                SELECT id FROM finance_sync WHERE user_id=? AND endpoint_code=? AND source_system=?
                AND scope_key ~ '^P0[1-5]:MOCK_AGGREGATED$' AND data_as_of=?
                """,(rs,n)->rs.getLong(1),proof.owner(),scope.endpoint,scope.sourceSystem(),proof.sourceAsOf());
        if(ids.size()!=1||!p.evidenceIds().contains(ids.getFirst()))throw invalid();
        return ids.getFirst();
    }
    private static void one(int count){if(count!=1)throw invalid();}
    private static long required(Long n){if(n==null)throw invalid();return n;}
    private static Long nullableMoney(Object x){return x==null?null:requiredMoney(x);}
    private static long requiredMoney(Object x){if(!(x instanceof Long n)||!WonAmount.isValid(n))throw invalid();return n;}
    private static long add(long a,long b){if(a<0||b<0||a>WonAmount.MAX_KRW-b)throw invalid();return a+b;}
    private static BusinessException invalid(){return new BusinessException(ErrorCode.SYNC_CONFLICT);}
    private static BusinessException changed(){return new BusinessException(ErrorCode.QUOTE_CHANGED);}
}
