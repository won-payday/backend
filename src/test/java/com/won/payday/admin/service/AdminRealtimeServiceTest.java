package com.won.payday.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import com.won.payday.notification.service.PushService;
import com.won.payday.notification.service.PushTransport;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.TermsCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminRealtimeServiceTest {
    @Test
    void repeatedEarlyDisconnectsBackOffUntilStableConnection(){
        var backoff=new AdminRealtimeService.ReconnectBackoff();
        for(long expected:new long[]{500,1000,2000,4000,8000,10000,10000})
            assertEquals(expected,backoff.afterDisconnect(TimeUnit.MILLISECONDS.toNanos(50)));
        assertEquals(500,backoff.afterDisconnect(TimeUnit.SECONDS.toNanos(30)));
        assertEquals(1000,backoff.afterDisconnect(0));
        backoff.reset();
        assertEquals(500,backoff.afterDisconnect(0));
    }

    @Test
    @SuppressWarnings("unchecked")
    void presenceUsesEffectivePushConfigurationRatherThanRawFlag(){
        ObjectProvider<PushService> provider=mock(ObjectProvider.class);
        assertFalse(AdminRealtimeService.presenceEnabled(provider));
        var jdbc=mock(JdbcTemplate.class);
        var transport=mock(PushTransport.class);
        var terms=mock(TermsCatalog.class);
        var mydata=mock(MockMydataService.class);
        when(provider.getIfAvailable()).thenReturn(new PushService(jdbc,transport,terms,mydata,"",false,""));
        assertFalse(AdminRealtimeService.presenceEnabled(provider));
        when(provider.getIfAvailable()).thenReturn(new PushService(jdbc,transport,terms,mydata,"",true,"invalid"));
        assertFalse(AdminRealtimeService.presenceEnabled(provider));
        when(provider.getIfAvailable()).thenReturn(new PushService(jdbc,transport,terms,mydata,"",true,"2026-12-09T00:00:00+09:00"));
        assertTrue(AdminRealtimeService.presenceEnabled(provider));
    }

    @Test
    @SuppressWarnings("unchecked")
    void absentOrFailingProviderCannotBreakBusinessTransaction(){
        ObjectProvider<AdminRealtimeService> provider=mock(ObjectProvider.class);
        AdminRealtimeService.changedFrom(provider);
        verifyNoInteractions(provider);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try{
            AdminRealtimeService.changedFrom(null);
            AdminRealtimeService.changedFrom(provider);
            when(provider.getIfAvailable()).thenThrow(new IllegalStateException("optional bean unavailable"));
            assertDoesNotThrow(()->AdminRealtimeService.changedFrom(provider));
            assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        }finally{
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void disabledSignalDoesNotStartAConnectionOrRegisterSynchronization(){
        var access=mock(AdminAccess.class);
        when(access.active()).thenReturn(true);
        var service=new AdminRealtimeService(access,false,false,()->{throw new AssertionError("OFF opened DB");});
        service.start();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try{
            AdminRealtimeService.changed(service);
            AdminRealtimeService.changed(null);
            assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
            assertFalse(service.pending());assertFalse(service.healthy());
        }finally{
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
            service.stop();
        }
    }
}
