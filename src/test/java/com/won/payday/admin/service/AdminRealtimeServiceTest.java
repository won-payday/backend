package com.won.payday.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminRealtimeServiceTest {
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
