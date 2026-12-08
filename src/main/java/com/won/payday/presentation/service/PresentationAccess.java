package com.won.payday.presentation.service;

import com.won.payday.admin.service.AdminAccess;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.presentation.dto.PresentationDtos;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 운영 승인 및 행사 기간에만 공개된 단일 익명 경로. 고객 인증과는 독립. */
@Component
public final class PresentationAccess {
    private final AdminAccess admin;
    private final UUID eventId;
    private final Semaphore inFlight=new Semaphore(4);
    private long second=-1;
    private int requests;
    public PresentationAccess(AdminAccess admin,
            @Value("${app.presentation.enabled:false}") boolean enabled,
            @Value("${app.presentation.access-controls-approved:false}") boolean approved,
            @Value("${app.presentation.event-id:}") String event){
        this.admin=admin;
        UUID candidate=null;
        if(enabled&&approved){
            try {UUID id=UUID.fromString(event);if(PresentationDtos.randomUuid(id)&&id.toString().equals(event))candidate=id;}
            catch(IllegalArgumentException ignored){}
        }
        eventId=candidate;
    }
    public boolean active(){return eventId!=null&&admin.active();}
    public void requireActive(){if(!active())throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);}
    public UUID eventId(){requireActive();return eventId;}
    public long startsAt(){requireActive();return admin.startsAt();}
    public long expiresAt(){requireActive();return admin.expiresAt();}
    public String origin(){requireActive();return admin.origin();}
    /** 로컬 선제 차단. Gateway 전역/IP 제한 및 DB 행사 전체 예산 별도. */
    public boolean enter(){
        if(!active()||!inFlight.tryAcquire())return false;
        synchronized(this){
            long now=admin.now();
            if(now<second){inFlight.release();return false;}
            if(now!=second){second=now;requests=0;}
            if(requests>=60){inFlight.release();return false;}
            requests++;
            return true;
        }
    }
    public void leave(){inFlight.release();}
}
