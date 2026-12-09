package com.won.payday.admin.service;

import com.won.payday.admin.dto.AdminDtos.PreviewInput;
import com.won.payday.admin.dto.AdminDtos.Scope;
import com.won.payday.admin.dto.AdminResetDtos.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 고객별 최초 그래프 복원. 급여 지급 권한과 초기화 대상의 범위를 분리한다. */
@Service
public class AdminResetService {
    private static final int MAX_ALL=100;
    private static final String KIND="CUSTOMER_RESET_ONLINE_V2";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final AdminAccess access;
    private final AdminResetRegistry registry;
    private final JdbcTemplate jdbc;
    private final boolean enabled,onlineApproved;

    public AdminResetService(AdminAccess access,AdminResetRegistry registry,JdbcTemplate jdbc,
            @Value("${app.admin.reset-enabled:false}") boolean enabled,
            @Value("${app.admin.reset-online-approved:false}") boolean onlineApproved) {
        this.access=access;this.registry=registry;this.jdbc=jdbc;
        this.enabled=enabled;this.onlineApproved=onlineApproved;
    }

    record Target(long owner,long generation) {}
    record Ticket(String kind,UUID operationId,String date,Scope scope,long expiresAt,List<Target> targets) {
        @Override public String toString(){return "AdminResetTicket[REDACTED]";}
    }

    private void gate(){
        access.requireActive();
        if(!enabled||!onlineApproved||!registry.active())throw unavailable();
    }
    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_INPUT);}
    private static String publicId(long owner){return "user_"+owner;}
    private static long ownerId(String id){
        if(id==null||!id.matches("user_[1-9][0-9]{0,18}"))throw invalid();
        try{return Long.parseLong(id.substring(5));}catch(NumberFormatException e){throw invalid();}
    }
    private LocalDate day(){
        var stamp=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(stamp==null)throw unavailable();
        return stamp.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
    }
    private long count(){
        Long n=jdbc.queryForObject("SELECT count(*) FROM public.users",Long.class);
        if(n==null)throw unavailable();
        return n;
    }
    private static final String ROW_SQL="""
            SELECT u.id,u.login_id,payday_reset.eligibility(u.id,?) AS state,b.business_date,b.generation
            FROM public.users u LEFT JOIN payday_reset.baseline b ON b.owner_id=u.id
            """;
    private Row row(java.sql.ResultSet rs)throws java.sql.SQLException{
        return new Row(publicId(rs.getLong("id")),rs.getString("login_id"),rs.getString("state"),
                rs.getObject("business_date",LocalDate.class),rs.getObject("generation",Long.class));
    }
    private Row one(long owner,LocalDate date){
        var rows=jdbc.query(ROW_SQL+" WHERE u.id=?",(rs,n)->row(rs),date,owner);
        return rows.isEmpty()?new Row(publicId(owner),publicId(owner),"NO_ACCOUNT",null,null):rows.getFirst();
    }

    /** 별도 승인된 고객별 초기화 목록. 실제 급여 권한은 부여하지 않는다. */
    public Roster users(String cursor,int size){
        gate();if(size<1||size>50)throw invalid();
        long after=cursor==null?0:ownerId(cursor);
        try{
            var date=day();
            var fetched=jdbc.query(ROW_SQL+" WHERE u.id>? ORDER BY u.id LIMIT ?",(rs,n)->row(rs),date,after,size+1);
            var rows=fetched.stream().limit(size).toList();
            return new Roster(count(),date,fetched.size()>size?rows.getLast().userId():null,rows);
        }catch(DataAccessException failure){throw unavailable();}
    }

    private List<Long> owners(Scope scope,List<String> ids){
        if(scope==null||ids==null||ids.size()>50)throw invalid();
        if(scope==Scope.ALL){
            if(!ids.isEmpty())throw invalid();
            var all=jdbc.query("SELECT id FROM public.users ORDER BY id LIMIT "+(MAX_ALL+1),(rs,n)->rs.getLong(1));
            if(all.size()>MAX_ALL)throw invalid(); // 일부만 전체 성공이라고 표시하지 않는다.
            return all;
        }
        var selected=ids.stream().map(AdminResetService::ownerId).toList();
        if(selected.isEmpty()||new HashSet<>(selected).size()!=selected.size())throw invalid();
        return selected.stream().sorted().toList();
    }

    public Preview preview(PreviewInput input){
        gate();if(input==null)throw invalid();
        try{
            LocalDate date=day();
            var candidates=owners(input.scope(),input.userIds()).stream().map(owner->one(owner,date)).toList();
            var ready=candidates.stream().filter(r->"READY".equals(r.status())&&r.generation()!=null).toList();
            long expiry=Math.min(access.now()+120,access.expiresAt());
            var operation=UUID.randomUUID();
            // 선택에 차단 대상이 하나라도 있으면 배치 전체가 확인 불가. 자동 제외 금지.
            String ticket=ready.isEmpty()||ready.size()!=candidates.size()?null:access.seal(JSON.writeValueAsBytes(
                    new Ticket(KIND,operation,date.toString(),input.scope(),expiry,
                            ready.stream().map(r->new Target(ownerId(r.userId()),r.generation())).toList())));
            return new Preview(operation,date,expiry,candidates,ready.size(),ticket);
        }catch(DataAccessException failure){throw unavailable();}
    }

    @Transactional
    public Result confirm(ConfirmInput input){
        gate();
        if(input==null||!"초기화".equals(input.confirmation()))throw invalid();
        Ticket ticket;
        try{ticket=JSON.readValue(access.open(input.ticket()),Ticket.class);}
        catch(RuntimeException bad){throw invalid();}
        if(ticket==null||!KIND.equals(ticket.kind())||ticket.operationId()==null||ticket.date()==null
            ||ticket.scope()==null||ticket.targets()==null||ticket.targets().isEmpty()||ticket.targets().size()>MAX_ALL
            ||ticket.expiresAt()<=access.now()||ticket.expiresAt()>access.expiresAt()
            ||ticket.targets().stream().anyMatch(t->t==null||t.owner()<=0||t.generation()<0)
            ||ticket.targets().stream().map(Target::owner).distinct().count()!=ticket.targets().size()
            ||(ticket.scope()==Scope.SELECTED&&ticket.targets().size()>50))throw invalid();
        try{
            jdbc.execute("SET LOCAL lock_timeout='3s'");
            jdbc.execute("SET LOCAL statement_timeout='90s'");
            // ALL에만 신규 가입 전역 락을 짧게 획득하여 대상 집합이 달라지지 않게 한다.
            // 개인/선택 초기화는 가입 전역 락을 획득하지 않는다.
            if(ticket.scope()==Scope.ALL&&!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT pg_try_advisory_xact_lock(149,1)",Boolean.class)))throw unavailable();
            // 대상 전체를 고정된 순서로 잠근다. 한 명이라도 작업 중이면 일괄 rollback.
            for(var target:ticket.targets().stream().sorted(java.util.Comparator.comparingLong(Target::owner)).toList())
                jdbc.query("SELECT payday_reset.lock_owner(?)",(rs,n)->Boolean.TRUE,target.owner());
            var date=day();
            if(!date.toString().equals(ticket.date())||ticket.expiresAt()<=access.now())throw invalid();
            if(ticket.scope()==Scope.ALL&&!owners(Scope.ALL,List.of()).equals(ticket.targets().stream().map(Target::owner).toList()))throw invalid();
            for(var target:ticket.targets()){
                var current=one(target.owner(),date);
                if(!"READY".equals(current.status())||!Objects.equals(current.generation(),target.generation()))throw invalid();
            }
            var restored=new ArrayList<Restored>();
            for(var target:ticket.targets()){
                if(!access.active()||ticket.expiresAt()<=access.now()||!date.equals(day()))throw unavailable();
                Long generation=jdbc.queryForObject("SELECT payday_reset.restore_one(?,?,?,?)",Long.class,
                        target.owner(),target.generation(),date,ticket.operationId());
                if(generation==null||generation!=Math.addExact(target.generation(),1))throw unavailable();
                restored.add(new Restored(publicId(target.owner()),generation,"RESET"));
            }
            access.requireActive();
            if(ticket.expiresAt()<=access.now()||!date.equals(day()))throw unavailable();
            return new Result(ticket.operationId(),date,List.copyOf(restored));
        }catch(DataAccessException failure){throw unavailable();} // RuntimeException: 배치 전체 rollback, 원문 로그 금지
    }
}
