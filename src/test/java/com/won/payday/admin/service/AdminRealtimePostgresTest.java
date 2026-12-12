package com.won.payday.admin.service;

import com.won.payday.admin.controller.AdminRealtimeController;
import com.won.payday.support.ReviewDatabase;
import java.time.Instant;
import java.sql.DriverManager;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="PAYDAY_ROLLING_SIGNUP_RUNTIME_TEST",matches="true")
class AdminRealtimePostgresTest {
    private static void await(BooleanSupplier condition)throws InterruptedException {
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
        while(!condition.getAsBoolean()&&end-System.nanoTime()>0)Thread.sleep(50);
        assertTrue(condition.getAsBoolean(),"SSE evidence not observed before deadline");
    }
    private static String body(MvcResult stream){
        return new String(stream.getResponse().getContentAsByteArray(),StandardCharsets.UTF_8);
    }
    private static AdminAccess active(){
        var access=mock(AdminAccess.class);
        when(access.active()).thenReturn(true);
        when(access.now()).thenAnswer(i->Instant.now().getEpochSecond());
        when(access.expiresAt()).thenAnswer(i->Instant.now().plusSeconds(60).getEpochSecond());
        return access;
    }

    @Test
    void twoIndependentListenersDeliverCommittedChangesAndNeverRollback()throws Exception{
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),
                password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        var access=active();
        AdminRealtimeService.ConnectionFactory factory=()->DriverManager.getConnection(url,user,password);
        var first=new AdminRealtimeService(access,true,false,factory);
        var second=new AdminRealtimeService(access,true,false,factory);
        var off=new AdminRealtimeService(access,false,false,factory);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(new DriverManagerDataSource(url,user,password)));
        var mvc=MockMvcBuilders.standaloneSetup(new AdminRealtimeController(second)).build();
        try{
            off.start();assertFalse(off.healthy());
            MockMvcBuilders.standaloneSetup(new AdminRealtimeController(off)).build()
                    .perform(get("/api/v1/internal/admin/events")).andExpect(status().isNotFound());
            first.start();second.start();
            await(()->first.healthy()&&second.healthy());
            var stream=mvc.perform(get("/api/v1/internal/admin/events")).andExpect(status().isOk())
                    .andExpect(request().asyncStarted()).andReturn();
            await(()->body(stream).contains("event:ready"));
            long baseline=second.generation();
            tx.executeWithoutResult(s->{AdminRealtimeService.changed(first);s.setRollbackOnly();});
            Thread.sleep(1100);
            assertEquals(baseline,second.generation());
            tx.executeWithoutResult(s->{AdminRealtimeService.changed(first);AdminRealtimeService.changed(first);});
            await(()->second.generation()>baseline);
            await(()->body(stream).contains("event:invalidate"));
            assertTrue(body(stream).contains("data:{\"v\":1}"));
            assertFalse(body(stream).contains("user_"));
            when(access.active()).thenReturn(false);
            mvc.perform(asyncDispatch(stream)).andExpect(status().isOk());
            System.out.println("ADMIN_REALTIME_POSTGRES_VERIFIED");
        }finally{first.stop();second.stop();off.stop();}
    }

    @Test
    void streamCapacityIsDistinctAndReleasedWhenWindowCloses()throws Exception{
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),
                password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        var access=active();
        var service=new AdminRealtimeService(access,true,false,()->DriverManager.getConnection(url,user,password));
        var mvc=MockMvcBuilders.standaloneSetup(new AdminRealtimeController(service)).build();
        var streams=new java.util.ArrayList<MvcResult>();
        try{
            service.start();await(service::healthy);
            for(int i=0;i<4;i++){
                var stream=mvc.perform(get("/api/v1/internal/admin/events"))
                        .andExpect(status().isOk()).andExpect(request().asyncStarted()).andReturn();
                streams.add(stream);
                await(()->body(stream).contains("event:ready"));
            }
            await(()->service.activeStreams()==4);
            mvc.perform(get("/api/v1/internal/admin/events"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("ADMIN_SSE_STREAM_LIMIT"))
                    .andExpect(header().string("Cache-Control","no-store"));
            await(()->body(streams.getFirst()).contains("event:keepalive"));
            when(access.active()).thenReturn(false);
            for(var stream:streams)mvc.perform(asyncDispatch(stream)).andExpect(status().isOk());
            await(()->service.activeStreams()==0&&!service.healthy());
            when(access.active()).thenReturn(true);
            await(service::healthy);
            var again=mvc.perform(get("/api/v1/internal/admin/events"))
                    .andExpect(status().isOk()).andExpect(request().asyncStarted()).andReturn();
            await(()->body(again).contains("event:ready"));
            when(access.active()).thenReturn(false);
            mvc.perform(asyncDispatch(again)).andExpect(status().isOk());
            await(()->service.activeStreams()==0);
            System.out.println("ADMIN_REALTIME_STREAM_CAPACITY_VERIFIED");
        }finally{service.stop();}
    }

    @Test
    void presenceChangesWithoutPerHeartbeatInvalidation()throws Exception{
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),
                password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        var presence=new java.util.concurrent.atomic.AtomicBoolean(false);
        var service=new AdminRealtimeService(active(),true,presence::get,()->DriverManager.getConnection(url,user,password));
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(new DriverManagerDataSource(url,user,password));
        Long owner=jdbc.queryForObject("SELECT min(id) FROM users",Long.class);
        assertNotNull(owner);
        Long device=jdbc.queryForObject("INSERT INTO push_device(user_id,device_ref,created_at) VALUES (?,gen_random_uuid(),clock_timestamp()) RETURNING id",Long.class,owner);
        assertNotNull(device);
        try{
            var mvc=MockMvcBuilders.standaloneSetup(new AdminRealtimeController(service)).build();
            service.start();await(service::healthy);
            var stream=mvc.perform(get("/api/v1/internal/admin/events")).andExpect(request().asyncStarted()).andReturn();
            await(()->body(stream).contains("event:ready"));
            Thread.sleep(2500);
            assertEquals(0,service.generation(),"disabled presence must not publish initial fingerprint");
            presence.set(true);
            await(()->service.generation()>0);
            long before=service.generation();
            jdbc.update("INSERT INTO push_client(device_id,client_ref,sequence,active,last_seen_at) VALUES (?,gen_random_uuid(),1,true,clock_timestamp())",device);
            await(()->service.generation()>before);
            long online=service.generation();
            jdbc.update("UPDATE push_client SET sequence=2,last_seen_at=clock_timestamp() WHERE device_id=?",device);
            Thread.sleep(2500);
            assertEquals(online,service.generation(),"ordinary heartbeat is not a state transition");
            jdbc.update("UPDATE push_client SET last_seen_at=clock_timestamp()-interval '20 seconds' WHERE device_id=?",device);
            await(()->service.generation()>online);
            long recent=service.generation();
            jdbc.update("UPDATE push_client SET last_seen_at=clock_timestamp()-interval '70 seconds' WHERE device_id=?",device);
            await(()->service.generation()>recent);
            assertTrue(body(stream).contains("event:invalidate"));
            System.out.println("ADMIN_REALTIME_PRESENCE_VERIFIED");
        }finally{
            service.stop();
            jdbc.update("DELETE FROM push_client WHERE device_id=?",device);
            jdbc.update("DELETE FROM push_device WHERE id=?",device);
        }
    }
}
