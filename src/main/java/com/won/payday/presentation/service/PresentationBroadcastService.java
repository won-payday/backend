package com.won.payday.presentation.service;

import com.won.payday.admin.service.AdminAccess;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.presentation.dto.PresentationDtos;
import com.won.payday.presentation.dto.PresentationDtos.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static com.won.payday.presentation.dto.PresentationDtos.*;

/**
 * 단일 행사/단일 행에 제한. 두 WAS가 같은 PostgreSQL 행을 잠그고 변경한다.
 * 학생 이름/IP/고객 ID/금융/인증 데이터는 조회하거나 기록하지 않는다.
 */
@Service
public final class PresentationBroadcastService {
    private static final Logger LOG=LoggerFactory.getLogger(PresentationBroadcastService.class);
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String CONTRACT="PRESENTATION_BROADCAST_V1";
    private static final int MAX_STATE_BYTES=512*1024;
    private static final int GLOBAL_PER_SECOND=40;
    private static final int MAX_SCHEDULE_SECONDS=900;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PresentationAccess gate;
    private final AdminAccess admin;

    public PresentationBroadcastService(JdbcTemplate jdbc,PlatformTransactionManager manager,PresentationAccess gate,AdminAccess admin){
        this.jdbc=jdbc;this.gate=gate;this.admin=admin;
        tx=new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(4);
    }

    record Guest(long lastSeen,Set<Integer> targets,Set<Integer> offered,Map<Integer,Outcome> acks){
        static Guest fresh(long now){return new Guest(now,new LinkedHashSet<>(),new LinkedHashSet<>(),new LinkedHashMap<>());}
        Guest seen(long now){return new Guest(now,targets,offered,acks);}
        @Override public String toString(){return "PresentationGuest[REDACTED]";}
    }
    record Stored(int id,Command command,long acceptedAt,long startsAt,long expiresAt,Long publishedAt){
        Stored publish(long now){return new Stored(id,command,acceptedAt,startsAt,expiresAt,now);}
        Kind kind(){return command.kind();}
        boolean live(long now){return publishedAt!=null&&now<expiresAt;}
        PublicEvent publicEvent(){return new PublicEvent(id,kind(),command.title(),command.body(),startsAt,publishedAt,expiresAt);}
        @Override public String toString(){return "PresentationStored[REDACTED]";}
    }
    record State(int version,long rateSecond,int requests,Map<String,Guest> guests,List<Stored> events){
        static State fresh(){return new State(1,-1,0,new LinkedHashMap<>(),new ArrayList<>());}
        State admit(long now){
            if(now<rateSecond||now==rateSecond&&requests>=GLOBAL_PER_SECOND)throw rate();
            return new State(version,now,now==rateSecond?requests+1:1,guests,events);
        }
        @Override public String toString(){return "PresentationState[REDACTED]";}
    }
    private record Row(UUID event,OffsetDateTime expires,String json){}
    private static final Comparator<Stored> ORDER=Comparator.comparingLong(Stored::startsAt).thenComparingInt(Stored::id);

    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_INPUT);}
    private static BusinessException unavailable(){return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
    private static BusinessException rate(){return new BusinessException(ErrorCode.PRESENTATION_RATE_LIMIT);}
    private static BusinessException conflict(){return new BusinessException(ErrorCode.PRESENTATION_CONFLICT);}
    private static BusinessException full(){return new BusinessException(ErrorCode.PRESENTATION_CAPACITY);}
    private static OffsetDateTime timestamp(long epoch){return Instant.ofEpochSecond(epoch).atOffset(ZoneOffset.UTC);}
    private long dbNow(){
        var time=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(time==null)throw unavailable();return time.toEpochSecond();
    }
    private void limits(){
        jdbc.execute("SET LOCAL lock_timeout='1200ms'");
        jdbc.execute("SET LOCAL statement_timeout='2500ms'");
    }
    private List<Row> row(){
        return jdbc.query("SELECT event_id,expires_at,state_json::text FROM public.presentation_state WHERE id=1 FOR UPDATE",
                (rs,n)->new Row(rs.getObject(1,UUID.class),rs.getObject(2,OffsetDateTime.class),rs.getString(3)));
    }
    private <T> T transact(boolean guest,BiFunction<State,Long,T> action){
        gate.requireActive();
        try {
            T result=tx.execute(status->{
                limits();
                // 한 행만 존재. 최초 생성 경합에도 PK 및 FOR UPDATE로 직렬화.
                var rows=row();
                if(rows.isEmpty()){
                    jdbc.update("INSERT INTO public.presentation_state(id,event_id,expires_at,state_json) VALUES (1,?,?,?::jsonb) ON CONFLICT(id) DO NOTHING",
                            gate.eventId(),timestamp(gate.expiresAt()),JSON.writeValueAsString(State.fresh()));
                    rows=row();
                }
                if(rows.size()!=1)throw unavailable();
                long now=dbNow();gate.requireActive();
                long end=gate.expiresAt();
                if(now<gate.startsAt()||now>=end)throw unavailable();
                Row current=rows.getFirst();
                State state;
                if(current.expires().toEpochSecond()<=now){
                    // 만료된 행사만 교체. 유효한 다른 행사를 두 WAS 설정 불일치로 덮어쓰지 않는다.
                    if(current.event().equals(gate.eventId()))throw unavailable();
                    state=State.fresh();
                } else {
                    if(!current.event().equals(gate.eventId())||current.expires().toEpochSecond()!=end)throw unavailable();
                    if(current.json().getBytes(StandardCharsets.UTF_8).length>MAX_STATE_BYTES)throw unavailable();
                    try{state=JSON.readValue(current.json(),State.class);}
                    catch(RuntimeException invalidState){throw unavailable();}
                    if(state==null||state.version()!=1||state.guests()==null||state.events()==null
                            ||state.guests().size()>MAX_SESSIONS||state.events().size()>MAX_EVENTS)throw unavailable();
                }
                if(guest)state=state.admit(now);
                publishDue(state,now);
                T resultInner=action.apply(state,now);
                gate.requireActive();
                if(dbNow()>=end)throw unavailable();
                byte[] data=JSON.writeValueAsBytes(state);
                if(data.length>MAX_STATE_BYTES)throw full();
                if(jdbc.update("UPDATE public.presentation_state SET event_id=?,expires_at=?,state_json=?::jsonb WHERE id=1",
                        gate.eventId(),timestamp(end),new String(data,StandardCharsets.UTF_8))!=1)throw unavailable();
                return resultInner;
            });
            if(result==null)throw unavailable();return result;
        }catch(DataAccessException|TransactionException failure){throw unavailable();}
    }

    private static boolean online(Guest g,long now){return g.lastSeen()<=now&&g.lastSeen()>=now-ONLINE_SECONDS;}
    private static int countOnline(State state,long now){return (int)state.guests().values().stream().filter(g->online(g,now)).count();}
    // 행사별 SHA-256 가명 중 96비트만 운영자 전용 선택 ID로 사용한다.
    private static String studentId(String key){return key.substring(0,24);}
    private static boolean selected(Command c,String key){
        return c.studentIds().isEmpty()||c.studentIds().contains(studentId(key));
    }
    private static void requireKnownStudents(State s,Command c){
        for(String id:c.studentIds()){
            if(s.guests().keySet().stream().filter(key->studentId(key).equals(id)).count()!=1)throw invalid();
        }
    }
    private static int estimate(State s,Command c,long now){
        return (int)s.guests().entrySet().stream()
                .filter(entry->online(entry.getValue(),now)&&selected(c,entry.getKey())).count();
    }
    private static void publishDue(State state,long now){
        var due=state.events().stream().filter(e->e.publishedAt()==null&&e.startsAt()<=now&&now<e.expiresAt()).sorted(ORDER).toList();
        for(Stored e:due){
            state.events().set(e.id()-1,e.publish(now));
            for(var entry:state.guests().entrySet())
                if(online(entry.getValue(),now)&&selected(e.command(),entry.getKey()))entry.getValue().targets().add(e.id());
        }
    }
    private String hash(UUID device){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                ("presentation-v1:"+gate.eventId()+":"+device).getBytes(StandardCharsets.US_ASCII)));}
        catch(NoSuchAlgorithmException impossible){throw unavailable();}
    }
    private static boolean accepts(Kind kind,Outcome outcome){
        return outcome!=null&&switch(kind){
            case ANNOUNCEMENT -> outcome==Outcome.DISPLAYED||outcome==Outcome.SUPPRESSED;
            case SALARY_START -> outcome==Outcome.APPLIED||outcome==Outcome.DISPLAYED;
            case RESET -> outcome==Outcome.APPLIED;
        };
    }

    public GuestView heartbeat(Heartbeat heartbeat){
        if(heartbeat==null||!randomUuid(heartbeat.deviceId())||heartbeat.acks()==null
                ||heartbeat.acks().size()>MAX_EVENTS)throw invalid();
        return transact(true,(state,now)->{
            String key=hash(heartbeat.deviceId());
            Guest previous=state.guests().get(key);
            if(previous!=null&&(now<previous.lastSeen()||now-previous.lastSeen()<3))throw rate();
            if(previous==null&&state.guests().size()>=MAX_SESSIONS)throw full();
            if(previous==null&&state.guests().keySet().stream().anyMatch(k->studentId(k).equals(studentId(key))))
                throw conflict();
            Guest g=previous==null?Guest.fresh(now):previous.seen(now);
            state.guests().put(key,g);
            var accepted=new ArrayList<Integer>();
            if(gate.eventId().equals(heartbeat.eventId()))for(Ack ack:heartbeat.acks()){
                if(ack==null||ack.id()<1||ack.id()>state.events().size())continue;
                Stored e=state.events().get(ack.id()-1);
                if(g.offered().contains(ack.id())&&accepts(e.kind(),ack.outcome())
                        &&(now<e.expiresAt()||g.acks().containsKey(ack.id()))){
                    g.acks().putIfAbsent(ack.id(),ack.outcome());
                    accepted.add(ack.id());
                }
            }
            // 마지막 reset 및 reset 이후 최신 salary를 보존하여 재접속 시 현재 상태를 동기화.
            Stored reset=state.events().stream().filter(e->e.live(now)&&e.kind()==Kind.RESET).max(ORDER).orElse(null);
            Stored salary=state.events().stream().filter(e->e.live(now)&&e.kind()==Kind.SALARY_START
                    &&(reset==null||ORDER.compare(e,reset)>0)).max(ORDER).orElse(null);
            var notices=state.events().stream().filter(e->e.live(now)&&e.kind()==Kind.ANNOUNCEMENT&&selected(e.command(),key)).sorted(ORDER).toList();
            if(reset!=null)g.offered().add(reset.id());
            if(salary!=null)g.offered().add(salary.id());
            for(Stored e:notices)g.offered().add(e.id());
            return new GuestView(gate.eventId(),now,gate.expiresAt(),POLL_SECONDS,
                    reset==null?null:reset.publicEvent(),salary==null?null:salary.publicEvent(),
                    notices.stream().map(Stored::publicEvent).toList(),List.copyOf(accepted));
        });
    }

    private static EventStatus status(State s,Stored e,long now){
        int target=0,offered=0,ack=0,displayed=0,suppressed=0,late=0;
        for(Guest g:s.guests().values()){
            Outcome outcome=g.acks().get(e.id());
            if(g.targets().contains(e.id())){
                target++;
                if(g.offered().contains(e.id()))offered++;
                if(outcome!=null){ack++;if(outcome==Outcome.DISPLAYED)displayed++;if(outcome==Outcome.SUPPRESSED)suppressed++;}
            }else if(outcome!=null)late++;
        }
        String state=now>=e.expiresAt()?"EXPIRED":e.publishedAt()==null?"SCHEDULED":"PUBLISHED";
        return new EventStatus(e.id(),e.command().requestId(),e.kind(),state,e.command().title(),e.command().body(),e.acceptedAt(),e.startsAt(),e.publishedAt(),
                e.expiresAt(),target,offered,ack,displayed,suppressed,target-ack,late);
    }

    public AdminView status(){
        return transact(false,(s,now)->new AdminView(gate.eventId(),now,gate.expiresAt(),countOnline(s,now),
                s.guests().size(),s.guests().values().stream().map(Guest::lastSeen).max(Long::compareTo).orElse(null),
                MAX_SESSIONS,MAX_EVENTS,s.events().stream().map(e->status(s,e,now)).toList(),
                s.guests().entrySet().stream()
                        .map(entry->new StudentPresence(studentId(entry.getKey()),online(entry.getValue(),now),entry.getValue().lastSeen()))
                        .sorted(Comparator.comparing(StudentPresence::online).reversed()
                                .thenComparing(Comparator.comparingLong(StudentPresence::lastSeenAtEpochSeconds).reversed())
                                .thenComparing(StudentPresence::studentId)).toList()));
    }
    private Stored existing(State s,Command c){
        var found=s.events().stream().filter(e->e.command().requestId().equals(c.requestId())).findFirst().orElse(null);
        if(found!=null&&!found.command().equals(c))throw conflict();return found;
    }
    private long starts(Command c,long now){
        long start=c.startsAtEpochSeconds()==null?now:c.startsAtEpochSeconds();
        if(start<now||start-now>MAX_SCHEDULE_SECONDS||start>=gate.expiresAt())throw invalid();
        if(c.kind()==Kind.ANNOUNCEMENT&&start+c.ttlSeconds()>gate.expiresAt())throw invalid();
        return start;
    }
    public Preview preview(Command c){
        PresentationDtos.validate(c);
        return transact(false,(s,now)->{
            requireKnownStudents(s,c);
            if(existing(s,c)==null){if(s.events().size()>=MAX_EVENTS)throw full();starts(c,now);}
            long expiry=Math.min(now+120,gate.expiresAt());
            String ticket=admin.seal(JSON.writeValueAsBytes(new Ticket(CONTRACT,gate.eventId(),c,expiry)));
            return new Preview(gate.eventId(),c.requestId(),c.kind(),c.title(),c.body(),c.startsAtEpochSeconds(),
                    c.ttlSeconds(),estimate(s,c,now),expiry,ticket);
        });
    }
    public Confirm confirm(String signed){
        gate.requireActive();
        Ticket ticket;
        try {ticket=JSON.readValue(admin.open(signed),Ticket.class);}
        catch(RuntimeException invalidTicket){throw invalid();}
        if(ticket==null||!CONTRACT.equals(ticket.contract())||!gate.eventId().equals(ticket.eventId()))throw invalid();
        Command c=ticket.command();PresentationDtos.validate(c);
        Confirm confirmed=transact(false,(s,now)->{
            if(ticket.expiresAtEpochSeconds()<=now||ticket.expiresAtEpochSeconds()>gate.expiresAt())throw invalid();
            requireKnownStudents(s,c);
            Stored e=existing(s,c);
            if(e==null){
                if(s.events().size()>=MAX_EVENTS)throw full();
                long start=starts(c,now);
                long expiry=c.kind()==Kind.ANNOUNCEMENT?start+c.ttlSeconds():gate.expiresAt();
                e=new Stored(s.events().size()+1,c,now,start,expiry,null);
                s.events().add(e);
                publishDue(s,now);
                e=s.events().get(e.id()-1);
            }
            return new Confirm(gate.eventId(),status(s,e,now));
        });
        LOG.info("PAYDAY_PRESENTATION_COMMAND event={} broadcast={} type={} state={}",confirmed.eventId(),
                confirmed.event().id(),confirmed.event().kind(),confirmed.event().state());
        return confirmed;
    }

    /** 활성 행사 유무와 독립적인 물리 TTL. 금융 DB/고객 행을 삭제하지 않는다. */
    public void purgeExpired(){
        try{
            tx.executeWithoutResult(status->{
                limits();
                jdbc.update("DELETE FROM public.presentation_state WHERE id=1 AND expires_at<=clock_timestamp()");
            });
        }catch(DataAccessException|TransactionException failure){LOG.warn("PAYDAY_PRESENTATION_EXPIRY_UNAVAILABLE");}
    }
}
