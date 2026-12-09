package com.won.payday.admin.service;

import static com.won.payday.admin.dto.AdminDtos.*;
import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.global.exception.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AdminPayrollCapacityTest {
    private static String key(byte value) {
        byte[] raw=new byte[32];java.util.Arrays.fill(raw,value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    @Test void accepts100LargestSyntheticTargetsInSignedTicketAndBoundsLength() {
        Instant now=Instant.parse("2026-12-10T00:00:00Z");
        var access=new AdminAccess(Clock.fixed(now,ZoneOffset.UTC),true,true,key((byte)1),key((byte)2),
                "https://admin.example.invalid",now.minusSeconds(1).toString(),now.plusSeconds(600).toString(),
                "",key((byte)3),key((byte)4),key((byte)5),key((byte)6));
        var mapper=JsonMapper.builder().build();
        List<AdminPayrollService.Target> targets=IntStream.range(0,MAX_PAYROLL_TARGETS)
                .mapToObj(i->new AdminPayrollService.Target(Long.MAX_VALUE-i,"STU%07d".formatted(i),"STUDENT","P01",
                        "A".repeat(128),Long.MAX_VALUE)).toList();
        byte[] payload=mapper.writeValueAsBytes(new AdminPayrollService.Ticket(UUID.randomUUID(),"2026-12-10",
                now.plusSeconds(120).getEpochSecond(),targets));
        String signed=access.seal(payload);
        assertTrue(signed.length()>24000 && signed.length()<=MAX_PAYROLL_TICKET_LENGTH);
        assertArrayEquals(payload,access.open(signed));
        assertThrows(BusinessException.class,()->access.seal(new byte[MAX_PAYROLL_TICKET_LENGTH]));
        assertThrows(BusinessException.class,()->access.open("A".repeat(MAX_PAYROLL_TICKET_LENGTH+1)));
    }
}
