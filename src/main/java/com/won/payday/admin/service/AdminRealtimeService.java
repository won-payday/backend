package com.won.payday.admin.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.notification.service.PushService;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Best-effort 변경 신호만 전달한다. 업무 트랜잭션/기존 목록 검산/금융 권한과 독립. */
@Component
public final class AdminRealtimeService {
    private static final String CHANNEL="payday_admin_roster_v1";
    private static final String PAYLOAD="1";
    private static final String FRAME="{\"v\":1}";
    private static final int MAX_STREAMS=4;
    private static final long LEASE_SECONDS=300;
    // 실제 TCP 종료 감지는 보장하지 않되 다음 송신 확인을 앞당긴다.
    private static final long KEEPALIVE_SECONDS=5;
    private final AdminAccess access;
    private final boolean enabled;
    private final BooleanSupplier observePresence;
    private final ConnectionFactory connections;
    private final AtomicBoolean pending=new AtomicBoolean();
    private final AtomicLong generation=new AtomicLong();
    private final AtomicLong epoch=new AtomicLong();
    private final ThreadPoolExecutor writers=new ThreadPoolExecutor(MAX_STREAMS,MAX_STREAMS,0,TimeUnit.SECONDS,
            new SynchronousQueue<>(),Thread.ofPlatform().daemon().name("admin-sse-writer-",0).factory());
    private volatile boolean running;
    private volatile boolean healthy;
    private Thread listener;

    @FunctionalInterface
    interface ConnectionFactory { Connection open() throws SQLException; }

    @Autowired
    public AdminRealtimeService(AdminAccess access,
            @Value("${app.admin.sse.enabled:false}") boolean enabled,
            @Value("${app.admin.sse.approved:false}") boolean approved,
            ObjectProvider<PushService> push,
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password) {
        this(access,enabled&&approved,()->presenceEnabled(push),()->{
            // 업무 Hikari pool에서 LISTEN 연결을 빌려 두지 않는다.
            // URL의 JDBC 옵션은 유지하지만 Hikari 전용 data-source-properties는 상속하지 않는다.
            // 별도 연결의 SSL/primary/timeout/연결 여유는 Infra #33의 활성화 전 확인 대상이다.
            Properties properties=new Properties();
            properties.setProperty("user",username);
            properties.setProperty("password",password);
            properties.setProperty("connectTimeout","3");
            properties.setProperty("socketTimeout","5");
            return DriverManager.getConnection(url,properties);
        });
    }

    AdminRealtimeService(AdminAccess access,boolean enabled,boolean observePresence,ConnectionFactory connections) {
        this(access,enabled,()->observePresence,connections);
    }

    AdminRealtimeService(AdminAccess access,boolean enabled,BooleanSupplier observePresence,ConnectionFactory connections) {
        this.access=access;this.enabled=enabled;this.observePresence=observePresence;this.connections=connections;
    }

    static boolean presenceEnabled(ObjectProvider<PushService> push) {
        var service=push.getIfAvailable();
        return service!=null&&service.inAppEnabled();
    }

    // 선택적 의존성을 업무 트랜잭션 밖의 실패로 전파하지 않는다.
    public static void changedFrom(ObjectProvider<AdminRealtimeService> provider) {
        if(provider==null||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!TransactionSynchronizationManager.isSynchronizationActive())return;
        try {changed(provider.getIfAvailable());}
        catch(RuntimeException ignored) { /* 기존 주기 조회에서 복구 */ }
    }

    @PostConstruct
    synchronized void start() {
        if(!enabled||running)return;
        running=true;
        listener=Thread.ofPlatform().daemon().name("admin-sse-listener").start(this::listen);
    }

    @PreDestroy
    void stop() {
        Thread current;
        synchronized(this){running=false;loseConnection();current=listener;}
        writers.shutdownNow();
        if(current!=null){
            current.interrupt();
            try{current.join(6500);}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();}
        }
    }

    /** 호출자에게 DB I/O/발행 실패를 전파하지 않으며 rollback 시에는 발행하지 않는다. */
    public static void changed(AdminRealtimeService service) {
        if(service==null||!service.enabled||!service.running||!service.access.active()
                ||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!TransactionSynchronizationManager.isSynchronizationActive())return;
        try {
            if(TransactionSynchronizationManager.getSynchronizations().stream()
                    .noneMatch(s->s instanceof AfterCommit)) {
                TransactionSynchronizationManager.registerSynchronization(service.new AfterCommit());
            }
        } catch(RuntimeException ignored) {
            // 재연결/주기 정합 조회로 복구. 금융 처리 실패로 변환하지 않는다.
        }
    }

    private final class AfterCommit implements TransactionSynchronization {
        @Override public void afterCommit() { pending.set(true); }
    }

    private synchronized void loseConnection() {
        healthy=false;epoch.incrementAndGet();
    }

    // LISTEN 직후 반복 장애는 실패 간격을 계속 늘리고, 30초 안정 연결 후에만 초기화한다.
    static final class ReconnectBackoff {
        private static final long STABLE_NANOS=TimeUnit.SECONDS.toNanos(30);
        private long delay=500;
        long afterDisconnect(long connectedNanos) {
            if(connectedNanos>=STABLE_NANOS)reset();
            long wait=delay;
            delay=Math.min(10_000,delay*2);
            return wait;
        }
        void reset(){delay=500;}
    }

    private void listen() {
        var backoff=new ReconnectBackoff();
        while(running) {
            if(!access.active()){
                backoff.reset();
                if(!sleep(500))break;
                continue;
            }
            boolean established=false;
            long connectedAt=0;
            try(Connection connection=connections.open()) {
                connection.setAutoCommit(true);
                try(var statement=connection.createStatement()){
                    statement.setQueryTimeout(3);
                    statement.execute("LISTEN "+CHANNEL);
                }
                PGConnection postgres=connection.unwrap(PGConnection.class);
                synchronized(this){
                    if(!running)return;
                    healthy=true;
                }
                connectedAt=System.nanoTime();
                established=true;
                long nextPublish=connectedAt,nextPresence=nextPublish;
                String previousPresence=null;
                while(running&&access.active()){
                    long now=System.nanoTime();
                    if(now>=nextPublish&&pending.compareAndSet(true,false)){
                        try(var statement=connection.prepareStatement("SELECT pg_notify(?,?)")){
                            statement.setQueryTimeout(3);
                            statement.setString(1,CHANNEL);statement.setString(2,PAYLOAD);
                            statement.execute();
                        } catch(SQLException failure) {pending.set(true);throw failure;}
                        nextPublish=now+TimeUnit.MILLISECONDS.toNanos(500);
                    }
                    PGNotification[] received=postgres.getNotifications(500);
                    if(received!=null)for(PGNotification notification:received){
                        if(CHANNEL.equals(notification.getName())&&PAYLOAD.equals(notification.getParameter())){
                            generation.incrementAndGet();break;
                        }
                    }
                    // heartbeat마다 업무 목록을 재조회하지 않는다. 활성 stream에서만
                    // 공유 DB의 고객별 ONLINE/RECENT/OFFLINE 전환을 최대 2초마다 비교한다.
                    if(writers.getActiveCount()==0)previousPresence=null;
                    else if(System.nanoTime()>=nextPresence){
                        if(observePresence.getAsBoolean()){
                            String fingerprint=presenceFingerprint(connection);
                            if(!fingerprint.equals(previousPresence))generation.incrementAndGet();
                            previousPresence=fingerprint;
                        }else previousPresence=null;
                        nextPresence=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                    }
                }
            } catch(SQLException|RuntimeException unavailable) {
                // 자격/DB URL/SQL 예외 원문을 기록하지 않는다. stream 종료 후 FE polling 복귀.
            } finally {loseConnection();}
            if(!running||!sleep(backoff.afterDisconnect(established?System.nanoTime()-connectedAt:0)))break;
        }
    }

    private static String presenceFingerprint(Connection connection)throws SQLException {
        try(var statement=connection.createStatement()){
            statement.setQueryTimeout(3);
            try(var rs=statement.executeQuery("""
                    WITH stamp AS (SELECT clock_timestamp() AS now),
                    p AS (SELECT d.user_id,max(c.last_seen_at) AS seen,
                        bool_or(c.active AND c.last_seen_at>=stamp.now-interval '15 seconds'
                            AND c.last_seen_at<=stamp.now) AS online
                        FROM push_device d JOIN push_client c ON c.device_id=d.id CROSS JOIN stamp
                        GROUP BY d.user_id)
                    SELECT md5(coalesce(string_agg(p.user_id::text||':'||
                        CASE WHEN p.seen IS NULL OR p.seen>stamp.now THEN 'UNKNOWN'
                            WHEN p.online THEN 'ONLINE'
                            WHEN p.seen>stamp.now-interval '60 seconds' THEN 'RECENT'
                            ELSE 'OFFLINE' END,',' ORDER BY p.user_id),'')) FROM p CROSS JOIN stamp
                    """)){
                if(!rs.next())throw new SQLException("presence fingerprint missing");
                return rs.getString(1);
            }
        }
    }

    public synchronized SseEmitter subscribe() {
        access.requireActive();
        if(!enabled)throw new BusinessException(ErrorCode.NOT_FOUND);
        if(!running||!healthy)throw new BusinessException(ErrorCode.ADMIN_SSE_UNAVAILABLE);
        long remaining=Math.min(LEASE_SECONDS,access.expiresAt()-access.now());
        if(remaining<=0)throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(remaining);
        long connectionEpoch=epoch.get(),initialGeneration=generation.get();
        SseEmitter emitter=new SseEmitter(TimeUnit.SECONDS.toMillis(remaining));
        AtomicBoolean closed=new AtomicBoolean();
        emitter.onCompletion(()->closed.set(true));
        emitter.onTimeout(()->closed.set(true));
        emitter.onError(error->closed.set(true));
        try{
            writers.execute(()->sendLoop(emitter,closed,connectionEpoch,initialGeneration,deadline));
        }catch(RejectedExecutionException full){
            // 공통 GET 예산은 인증 필터에서 별도 검사한다. 이 코드는 stream 슬롯 부족만 의미한다.
            throw new BusinessException(ErrorCode.ADMIN_SSE_STREAM_LIMIT);
        }
        return emitter;
    }

    private void sendLoop(SseEmitter emitter,AtomicBoolean closed,long connectionEpoch,long seen,long deadline) {
        try{
            if(!canSend(closed,connectionEpoch,deadline)){emitter.complete();return;}
            send(emitter,"ready");
            long nextKeepalive=System.nanoTime()+TimeUnit.SECONDS.toNanos(KEEPALIVE_SECONDS);
            while(canSend(closed,connectionEpoch,deadline)){
                long current=generation.get();
                if(current!=seen){
                    send(emitter,"invalidate");seen=current;
                    nextKeepalive=System.nanoTime()+TimeUnit.SECONDS.toNanos(KEEPALIVE_SECONDS);
                }else if(System.nanoTime()>=nextKeepalive){
                    send(emitter,"keepalive");nextKeepalive=System.nanoTime()+TimeUnit.SECONDS.toNanos(KEEPALIVE_SECONDS);
                }
                if(!sleep(250))break;
            }
            if(!closed.get())emitter.complete();
        }catch(IOException|IllegalStateException disconnected){
            // 컨테이너 async completion/error 경계에 맡긴다. 예외 원문을 남기지 않는다.
        }finally{closed.set(true);}
    }

    private boolean canSend(AtomicBoolean closed,long connectionEpoch,long deadline){
        return !closed.get()&&running&&healthy&&epoch.get()==connectionEpoch
                &&access.active()&&deadline-System.nanoTime()>0;
    }

    private static void send(SseEmitter emitter,String event)throws IOException{
        emitter.send(SseEmitter.event().name(event).data(FRAME,MediaType.TEXT_PLAIN));
    }
    private static boolean sleep(long millis){
        try{Thread.sleep(millis);return true;}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();return false;}
    }

    boolean healthy(){return healthy;}
    long generation(){return generation.get();}
    boolean pending(){return pending.get();}
    int activeStreams(){return writers.getActiveCount();}
}
