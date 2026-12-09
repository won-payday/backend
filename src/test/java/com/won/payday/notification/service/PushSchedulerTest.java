package com.won.payday.notification.service;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class PushSchedulerTest {
    @Test
    void skipsRacedCandidateThenProcessesNextAndStopsWhenEmpty() {
        PushService service=mock(PushService.class);
        PushTransport transport=mock(PushTransport.class);
        var at=OffsetDateTime.now();
        var device=new PushService.Device(1,2,UUID.randomUUID(),"sealed-test",at,null);
        var claim=new PushService.Claim(3,UUID.randomUUID(),device,at);
        when(service.claimNext()).thenReturn(PushService.ClaimAttempt.skipped(),
                PushService.ClaimAttempt.acquired(claim),PushService.ClaimAttempt.noWork());
        when(service.beginSend(claim)).thenReturn(true);
        when(transport.send(device.owner(),device.ref(),device.sealed(),claim.publicId()))
                .thenReturn(PushTransport.Outcome.SENT);
        var scheduler=new PushScheduler(service,transport);
        try {
            scheduler.tick();
            verify(service).sweep();
            verify(service,times(3)).claimNext();
            verify(service).beginSend(claim);
            verify(transport).send(device.owner(),device.ref(),device.sealed(),claim.publicId());
            verify(service).finish(claim,PushTransport.Outcome.SENT);
        } finally { scheduler.stop(); }
    }

    @Test
    void retriesAreBoundedAndEmptyDoesNotPollTenTimes() {
        PushService service=mock(PushService.class);
        PushTransport transport=mock(PushTransport.class);
        when(service.claimNext()).thenReturn(PushService.ClaimAttempt.skipped());
        var scheduler=new PushScheduler(service,transport);
        try {
            scheduler.tick();
            verify(service,times(10)).claimNext();
            clearInvocations(service);
            when(service.claimNext()).thenReturn(PushService.ClaimAttempt.noWork());
            scheduler.tick();
            verify(service).claimNext();
            verifyNoInteractions(transport);
        } finally { scheduler.stop(); }
    }
}
