package com.won.payday.presentation;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.presentation.dto.PresentationDtos;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PresentationDtosTest {
    private byte[] bytes(String json){return json.getBytes(StandardCharsets.UTF_8);}
    @Test void strictAnonymousWire(){
        String id=UUID.randomUUID().toString();
        var beat=PresentationDtos.heartbeat(bytes("{\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[]}"));
        assertEquals(id,beat.deviceId().toString());
        for(String json:java.util.List.of(
                "{\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[],\"owner\":1}",
                "{\"deviceId\":\""+id+"\",\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[]}",
                "{\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[{\"id\":1.0,\"outcome\":\"DISPLAYED\"}]}",
                "{\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[{\"id\":1,\"outcome\":\"APPLIED\"},{\"id\":1,\"outcome\":\"APPLIED\"}]}",
                "{\"deviceId\":\""+id+"\",\"eventId\":null,\"acks\":[]}{}",
                "{\"deviceId\":\"not-a-uuid\",\"eventId\":null,\"acks\":[]}"))
            assertThrows(BusinessException.class,()->PresentationDtos.heartbeat(bytes(json)));
    }

    @Test void announcementIsPlainTextAndSalaryContainsNoAmount(){
        String id=UUID.randomUUID().toString();
        String prefix="{\"requestId\":\""+id+"\",\"kind\":\"ANNOUNCEMENT\",\"title\":\"안내\",\"body\":";
        String tail=",\"startsAtEpochSeconds\":null,\"ttlSeconds\":60}";
        var c=PresentationDtos.command(bytes(prefix+"\"발표 시작\""+tail));
        assertEquals(PresentationDtos.Kind.ANNOUNCEMENT,c.kind());
        assertThrows(BusinessException.class,()->PresentationDtos.command(bytes(prefix+"\"<script>\""+tail)));
        assertThrows(BusinessException.class,()->PresentationDtos.command(bytes(prefix+"\"안내\""+tail.replace("60","0"))));
        String salary="{\"requestId\":\""+id+"\",\"kind\":\"SALARY_START\",\"title\":null,\"body\":null,\"startsAtEpochSeconds\":null,\"ttlSeconds\":null}";
        assertEquals(PresentationDtos.Kind.SALARY_START,PresentationDtos.command(bytes(salary)).kind());
        assertThrows(BusinessException.class,()->PresentationDtos.command(bytes(salary.replace("\"body\":null","\"body\":\"2800000\""))));
        assertThrows(BusinessException.class,()->PresentationDtos.command(bytes(salary.replace("\"ttlSeconds\":null","\"ttlSeconds\":null,\"amountKrw\":2800000"))));
    }
}
