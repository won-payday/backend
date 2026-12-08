package com.won.payday.notification.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import com.won.payday.mydata.service.TermsCatalog;
import com.won.payday.mydata.service.MockMydataService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PushCryptoTest {
    // RFC 8291 Appendix A의 공개 테스트 벡터. 운영 키/구독이 아니다.
    @Test @DisplayName("RFC 8291 공개 벡터의 헤더와 암호문이 일치한다")
    void rfc8291Vector() throws Exception {
        byte[] receiver = PushCrypto.decode("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4",65);
        byte[] sender = PushCrypto.decode("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",65);
        byte[] secret = PushCrypto.decode("BTBZMqHH6r4Tts7J_aSIgg",16);
        byte[] salt = PushCrypto.decode("DGv6ra1nlYgDCS1FRnbzlw",16);
        var key = PushCrypto.privateKey(PushCrypto.decode("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw",32));
        byte[] result = PushCrypto.encrypt(PushCrypto.ascii("When I grow up, I want to be a watermelon"),receiver,secret,key,sender,salt);
        assertEquals(144,result.length);
        assertEquals("8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ",
                PushCrypto.b64(java.util.Arrays.copyOfRange(result,86,result.length)));
        assertArrayEquals(salt,java.util.Arrays.copyOf(result,16));
    }

    @Test @DisplayName("임의 주소, 우회 경로, 리다이렉트 입력 후보를 거절한다")
    void endpointAllowlist() {
        for (String value : java.util.List.of("http://fcm.googleapis.com/fcm/send/test",
                "https://127.0.0.1/secret", "https://169.254.169.254/latest/meta-data/",
                "https://fcm.googleapis.com.attacker.example/fcm/send/x",
                "https://fcm.googleapis.com@localhost/fcm/send/x",
                "https://fcm.googleapis.com:444/fcm/send/x",
                "https://fcm.googleapis.com/fcm/send/../admin",
                "https://fcm.googleapis.com/fcm/send/%2e%2e",
                "https://fcm.googleapis.com/fcm/send/x?redirect=https://localhost"))
            assertThrows(IllegalArgumentException.class,() -> PushEndpoint.validate(value));
        assertDoesNotThrow(() -> PushEndpoint.validate("https://fcm.googleapis.com/fcm/send/test"));
        assertDoesNotThrow(() -> PushEndpoint.validate("https://fcm.googleapis.com/wp/test"));
        assertDoesNotThrow(() -> PushEndpoint.validate("https://web.push.apple.com/test"));
    }

    @Test @DisplayName("잘못된 VAPID 설정은 선택 기능만 비활성화한다")
    void invalidConfiguration(CapturedOutput output) {
        var transport = new PushTransport(true,"INVALID_PUBLIC_SENTINEL","INVALID_PRIVATE_SENTINEL",
                "mailto:team@example.invalid","INVALID_STORAGE_SENTINEL");
        assertFalse(transport.enabled());
        assertNull(transport.publicKey());
        assertEquals(1,output.getAll().split("PAYDAY_PUSH_CONFIG_INVALID",-1).length-1);
        assertFalse(output.getAll().contains("INVALID_PUBLIC_SENTINEL"));
        assertFalse(output.getAll().contains("INVALID_PRIVATE_SENTINEL"));
        assertFalse(output.getAll().contains("INVALID_STORAGE_SENTINEL"));
        assertFalse(output.getAll().contains("team@example.invalid"));
    }

    @Test @DisplayName("정상 OFF는 경고 없이 DB 조회도 하지 않는다")
    void explicitOffDoesNotWarn(CapturedOutput output) {
        var transport = new PushTransport(false,"unused","unused","unused","unused");
        var terms = mock(TermsCatalog.class);
        var mydata = mock(MockMydataService.class);
        var service = new PushService(null,transport,terms,mydata,"");
        assertFalse(service.config().enabled());
        assertFalse(service.config().inAppEnabled());
        assertFalse(service.deliveryEnabled());
        verifyNoInteractions(terms,mydata);
        assertFalse(output.getAll().contains("PAYDAY_PUSH_CONFIG_INVALID"));
    }

    @Test @DisplayName("키가 유효해도 시작 기준 누락·파싱 오류이면 고정 경고만 남기고 OFF")
    void invalidCutoff(CapturedOutput output) {
        var transport = org.mockito.Mockito.mock(PushTransport.class);
        org.mockito.Mockito.when(transport.enabled()).thenReturn(true);
        var terms = mock(TermsCatalog.class);
        var mydata = mock(MockMydataService.class);
        for (String value : java.util.List.of("","INVALID_CUTOFF_SENTINEL")) {
            assertFalse(new PushService(null,transport,terms,mydata,value).enabled());
        }
        verifyNoInteractions(terms,mydata);
        assertEquals(2,output.getAll().split("PAYDAY_PUSH_CONFIG_INVALID",-1).length-1);
        assertFalse(output.getAll().contains("INVALID_CUTOFF_SENTINEL"));
    }

    @Test @DisplayName("구독 암호문은 기기·고객에 묶이고 변조는 복호화되지 않는다")
    void storageProtection() throws Exception {
        var generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        var keys = generator.generateKeyPair();
        byte[] scalar = ((java.security.interfaces.ECPrivateKey)keys.getPrivate()).getS().toByteArray();
        byte[] fixed = new byte[32];
        int count = Math.min(32,scalar.length);
        System.arraycopy(scalar,scalar.length-count,fixed,32-count,count);
        String pub = PushCrypto.b64(PushCrypto.rawPublic(keys.getPublic()));
        var transport = new PushTransport(true,pub,PushCrypto.b64(fixed),"mailto:team@example.invalid",PushCrypto.b64(PushCrypto.random(32)));
        assertTrue(transport.enabled());
        var device = java.util.UUID.randomUUID();
        String endpoint = "https://fcm.googleapis.com/fcm/send/test";
        String auth = PushCrypto.b64(PushCrypto.random(16));
        String sealed = transport.seal(1,device,endpoint,pub,auth);
        assertFalse(sealed.contains(endpoint));
        assertArrayEquals(new String[]{endpoint,pub,auth},transport.open(1,device,sealed));
        assertThrows(java.security.GeneralSecurityException.class,() -> transport.open(2,device,sealed));
        assertThrows(java.security.GeneralSecurityException.class,() -> transport.open(1,java.util.UUID.randomUUID(),sealed));
        byte[] corrupted = java.util.Base64.getUrlDecoder().decode(sealed);
        corrupted[corrupted.length-1] ^= 1;
        assertThrows(java.security.GeneralSecurityException.class,() -> transport.open(1,device,PushCrypto.b64(corrupted)));
    }
}
