package com.won.payday.member.service;

import com.won.payday.member.service.DemoInviteCredential.Kind;
import java.util.HashSet;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DemoInviteCredentialTest {
    @Test
    void independentCanonicalCredentials() {
        var seen = new HashSet<String>();
        for (int i = 0; i < 100; i++) {
            String qr = DemoInviteCredential.generate(Kind.QR);
            String pc = DemoInviteCredential.generate(Kind.PC_CODE);
            assertTrue(seen.add(qr));
            assertTrue(seen.add(pc));
            assertEquals(43, qr.length());
            assertEquals(qr, DemoInviteCredential.normalize(Kind.QR, qr));
            assertTrue(pc.matches("[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){2}"));
            assertEquals(pc.replace("-", ""), DemoInviteCredential.normalize(Kind.PC_CODE,
                    pc.toLowerCase(Locale.ROOT).replace("-", " ")));
            assertNull(DemoInviteCredential.normalize(Kind.QR, pc));
            assertNull(DemoInviteCredential.normalize(Kind.PC_CODE, qr));
        }
        for (String value : java.util.List.of("IIII-0000-0000", "OOOO-0000-0000", "LLLL-0000-0000",
                "UUUU-0000-0000", "ＡBCD-0000-0000", "ABCD\t0000 0000", "x".repeat(129))) {
            assertNull(DemoInviteCredential.normalize(Kind.PC_CODE, value));
        }
    }
}
