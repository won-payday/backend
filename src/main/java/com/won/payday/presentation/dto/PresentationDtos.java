package com.won.payday.presentation.dto;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 공개 요청의 타입/키/크기를 명시 검증. 운영자 명령과 학생 ACK는 서로 다른 계약이다. */
public final class PresentationDtos {
    private PresentationDtos() {}
    public static final int MAX_EVENTS=24;
    public static final int MAX_SESSIONS=300;
    public static final int MAX_SELECTED_STUDENTS=100;
    public static final int POLL_SECONDS=10;
    public static final int ONLINE_SECONDS=25;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public enum Kind { ANNOUNCEMENT, SALARY_START, RESET }
    public enum Outcome { APPLIED, DISPLAYED, SUPPRESSED }
    public record Ack(int id,Outcome outcome) {}
    public record Heartbeat(UUID deviceId,UUID eventId,List<Ack> acks) {
        @Override public String toString(){return "PresentationHeartbeat[REDACTED]";}
    }
    /** startsAtEpochSeconds=null 즉시. 공지에만 TTL 및 제목/본문 허용. */
    public record Command(UUID requestId,Kind kind,String title,String body,Long startsAtEpochSeconds,Integer ttlSeconds,
                          List<String> studentIds) {
        public Command {
            studentIds=studentIds==null?List.of():List.copyOf(studentIds);
        }
        public Command(UUID requestId,Kind kind,String title,String body,Long startsAtEpochSeconds,Integer ttlSeconds){
            this(requestId,kind,title,body,startsAtEpochSeconds,ttlSeconds,List.of());
        }
        @Override public String toString(){return "PresentationCommand[REDACTED]";}
    }
    public record Ticket(String contract,UUID eventId,Command command,long expiresAtEpochSeconds) {
        @Override public String toString(){return "PresentationTicket[REDACTED]";}
    }
    public record PublicEvent(int id,Kind kind,String title,String body,long startsAtEpochSeconds,
                              long publishedAtEpochSeconds,long expiresAtEpochSeconds) {}
    public record GuestView(UUID eventId,long observedAtEpochSeconds,long expiresAtEpochSeconds,int pollAfterSeconds,
                            PublicEvent reset,PublicEvent salarySignal,List<PublicEvent> announcements,List<Integer> acceptedAckIds) {}
    public record EventStatus(int id,UUID requestId,Kind kind,String state,String title,String body,long acceptedAtEpochSeconds,long startsAtEpochSeconds,
                              Long publishedAtEpochSeconds,long expiresAtEpochSeconds,int targets,int offered,
                              int acknowledged,int displayed,int suppressed,int unconfirmed,int lateAcknowledged) {}
    public record StudentPresence(String studentId,boolean online,long lastSeenAtEpochSeconds) {}
    public record AdminView(UUID eventId,long observedAtEpochSeconds,long expiresAtEpochSeconds,int onlineSessions,
                            int retainedSessions,Long lastSeenAtEpochSeconds,int sessionLimit,int eventLimit,
                            List<EventStatus> events,List<StudentPresence> students) {}
    public record Preview(UUID eventId,UUID requestId,Kind kind,String title,String body,Long startsAtEpochSeconds,
                          Integer ttlSeconds,int onlineEstimate,long expiresAtEpochSeconds,String ticket) {
        @Override public String toString(){return "PresentationPreview[REDACTED]";}
    }
    public record Confirm(UUID eventId,EventStatus event) {}

    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_INPUT);}
    private static Map<?,?> object(byte[] bytes){
        try {var v=JSON.readValue(bytes,Map.class);if(v==null)throw invalid();return v;}
        catch(RuntimeException failure){throw invalid();}
    }
    private static void keys(Map<?,?> map,String... fields){
        if(!map.keySet().equals(Set.of(fields)))throw invalid();
    }
    private static UUID uuid(Object value,boolean optional){
        if(value==null&&optional)return null;
        if(!(value instanceof String s)||!s.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw invalid();
        try {UUID id=UUID.fromString(s);if(id.variant()!=2||id.version()!=4)throw invalid();return id;}
        catch(IllegalArgumentException e){throw invalid();}
    }
    public static boolean randomUuid(UUID id){return id!=null&&id.variant()==2&&id.version()==4;}
    private static long integer(Object value){
        if(!(value instanceof Integer||value instanceof Long))throw invalid();
        return ((Number)value).longValue();
    }
    private static <E extends Enum<E>> E enumeration(Class<E> type,Object value){
        if(!(value instanceof String s))throw invalid();
        try{return Enum.valueOf(type,s);}catch(IllegalArgumentException e){throw invalid();}
    }
    private static String text(Object v,int max){
        if(!(v instanceof String s)||s.isBlank()||s.length()>max
                ||s.codePoints().anyMatch(cp->(Character.isISOControl(cp)&&cp!='\n')||cp==0x202e||cp==0x202d)
                ||s.indexOf('<')>=0||s.indexOf('>')>=0)throw invalid();
        return s.strip();
    }
    public static Heartbeat heartbeat(byte[] bytes){
        var m=object(bytes);keys(m,"deviceId","eventId","acks");
        if(!(m.get("acks") instanceof List<?> list)||list.size()>MAX_EVENTS)throw invalid();
        var result=new ArrayList<Ack>();var ids=new HashSet<Integer>();
        for(Object o:list){
            if(!(o instanceof Map<?,?> a))throw invalid();keys(a,"id","outcome");
            long n=integer(a.get("id"));if(n<1||n>MAX_EVENTS||!ids.add((int)n))throw invalid();
            result.add(new Ack((int)n,enumeration(Outcome.class,a.get("outcome"))));
        }
        return new Heartbeat(uuid(m.get("deviceId"),false),uuid(m.get("eventId"),true),List.copyOf(result));
    }
    public static Command command(byte[] bytes){
        var m=object(bytes);
        if(m.containsKey("studentIds"))keys(m,"requestId","kind","title","body","startsAtEpochSeconds","ttlSeconds","studentIds");
        else keys(m,"requestId","kind","title","body","startsAtEpochSeconds","ttlSeconds");
        Kind kind=enumeration(Kind.class,m.get("kind"));
        Long starts=m.get("startsAtEpochSeconds")==null?null:integer(m.get("startsAtEpochSeconds"));
        if(starts!=null&&starts<=0)throw invalid();
        String title=null,body=null;Integer ttl=null;
        if(kind==Kind.ANNOUNCEMENT){
            title=text(m.get("title"),80);body=text(m.get("body"),500);
            long n=integer(m.get("ttlSeconds"));if(n<30||n>900)throw invalid();ttl=(int)n;
        } else if(m.get("title")!=null||m.get("body")!=null||m.get("ttlSeconds")!=null)throw invalid();
        List<String> students=List.of();
        if(m.containsKey("studentIds")){
            if(!(m.get("studentIds") instanceof List<?> items))throw invalid();
            var selected=new ArrayList<String>();
            for(Object item:items){
                if(!(item instanceof String id)||!id.matches("[0-9a-f]{24}"))throw invalid();
                selected.add(id);
            }
            students=List.copyOf(selected);
        }
        Command command=new Command(uuid(m.get("requestId"),false),kind,title,body,starts,ttl,students);
        validate(command);
        return command;
    }
    public static void validate(Command c){
        if(c==null||!randomUuid(c.requestId())||c.kind()==null
                ||c.startsAtEpochSeconds()!=null&&c.startsAtEpochSeconds()<=0)throw invalid();
        if(c.studentIds().size()>MAX_SELECTED_STUDENTS
                ||new HashSet<>(c.studentIds()).size()!=c.studentIds().size()
                ||c.studentIds().stream().anyMatch(id->!id.matches("[0-9a-f]{24}"))
                ||c.kind()!=Kind.ANNOUNCEMENT&&!c.studentIds().isEmpty())throw invalid();
        if(c.kind()==Kind.ANNOUNCEMENT){
            if(!text(c.title(),80).equals(c.title())||!text(c.body(),500).equals(c.body())
                    ||c.ttlSeconds()==null||c.ttlSeconds()<30||c.ttlSeconds()>900)throw invalid();
        } else if(c.title()!=null||c.body()!=null||c.ttlSeconds()!=null)throw invalid();
    }
    public static String confirmation(byte[] bytes){
        var m=object(bytes);keys(m,"ticket");
        if(!(m.get("ticket") instanceof String s)||s.length()>12000||s.isBlank())throw invalid();return s;
    }
}
