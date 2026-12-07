package com.won.payday.notification.service;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 선택 기능: 설정 오류는 기존 WAS를 중단하지 않으며 전송을 허용하지 않는다. */
@Component
public final class PushTransport {
    private static final Logger LOG = LoggerFactory.getLogger(PushTransport.class);
    enum Outcome { SENT, EXPIRED, FAILED, UNKNOWN }
    private final String publicKey;
    private final PrivateKey privateKey;
    private final String subject;
    private final byte[] storageKey;
    private final HttpClient http;

    public PushTransport(@Value("${app.push.enabled:false}") boolean enabled,
                         @Value("${app.push.vapid-public-key:}") String publicKey,
                         @Value("${app.push.vapid-private-key:}") String privateKey,
                         @Value("${app.push.subject:}") String subject,
                         @Value("${app.push.storage-key:}") String storageKey) {
        String pub = null, contact = null;
        PrivateKey prv = null;
        byte[] storage = null;
        if (enabled) {
            try {
                byte[] publicBytes = PushCrypto.decode(publicKey,65);
                PrivateKey candidate = PushCrypto.privateKey(PushCrypto.decode(privateKey,32));
                PushCrypto.validatePair(PushCrypto.publicKey(publicBytes),candidate);
                byte[] storageCandidate = PushCrypto.decode(storageKey,32);
                if (MessageDigest.isEqual(storageCandidate,PushCrypto.decode(privateKey,32))
                        || subject == null || subject.length() > 254
                        || !subject.matches("mailto:[A-Za-z0-9.!#$%&'*+/=?^_{}|~-]+@[A-Za-z0-9.-]+"))
                    throw new IllegalArgumentException("푸시 설정 확인");
                pub = PushCrypto.b64(publicBytes);
                prv = candidate;
                storage = storageCandidate;
                contact = subject;
            } catch (GeneralSecurityException | IllegalArgumentException invalid) {
                // 명시적 ON의 설정 오류만 시작 시 한 번 경고한다. 키/입력값/예외는 기록 금지.
                LOG.warn("PAYDAY_PUSH_CONFIG_INVALID");
            }
        }
        this.publicKey = pub;
        this.privateKey = prv;
        this.subject = contact;
        this.storageKey = storage;
        this.http = pub == null ? null : HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER)
                // 승인된 공급자 직접 연결만 지원. 프록시 필수 환경은 운영 활성화 전 별도 승인.
                .proxy(new ProxySelector() {
                    @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                    @Override public void connectFailed(URI uri, SocketAddress address, java.io.IOException error) {}
                }).build();
    }

    public boolean enabled() { return publicKey != null; }
    public String publicKey() { return publicKey; }

    static void validateSubscription(String endpoint, String p256dh, String auth) throws GeneralSecurityException {
        PushEndpoint.validate(endpoint);
        PushCrypto.publicKey(PushCrypto.decode(p256dh,65));
        PushCrypto.decode(auth,16);
    }

    static String endpointHash(String endpoint) throws GeneralSecurityException {
        return PushCrypto.b64(MessageDigest.getInstance("SHA-256").digest(PushCrypto.ascii(endpoint)));
    }

    /** 서버 측 저장 암호화. 고객/기기 AAD로 다른 행에 암호문을 옮기는 행위도 차단한다. */
    String seal(long owner, UUID device, String endpoint, String p256dh, String auth) throws GeneralSecurityException {
        validateSubscription(endpoint,p256dh,auth);
        byte[] nonce = PushCrypto.random(12);
        byte[] plain = (endpoint + "\n" + p256dh + "\n" + auth).getBytes(StandardCharsets.UTF_8);
        return PushCrypto.b64(PushCrypto.concat(nonce,
                PushCrypto.gcm(Cipher.ENCRYPT_MODE,storageKey,nonce,aad(owner,device),plain)));
    }

    String[] open(long owner, UUID device, String sealed) throws GeneralSecurityException {
        byte[] all = java.util.Base64.getUrlDecoder().decode(sealed);
        if (all.length < 29 || all.length > 4096) throw new GeneralSecurityException("구독 형식");
        byte[] plain = PushCrypto.gcm(Cipher.DECRYPT_MODE,storageKey,Arrays.copyOf(all,12),
                aad(owner,device),Arrays.copyOfRange(all,12,all.length));
        String[] parts = new String(plain,StandardCharsets.UTF_8).split("\n",-1);
        if (parts.length != 3) throw new GeneralSecurityException("구독 형식");
        validateSubscription(parts[0],parts[1],parts[2]);
        return parts;
    }

    private static byte[] aad(long owner, UUID device) {
        return PushCrypto.ascii("payday-push-v1:" + owner + ":" + device);
    }

    Outcome send(long owner, UUID device, String sealed, UUID notification) {
        if (!enabled()) return Outcome.FAILED;
        try {
            String[] sub = open(owner,device,sealed);
            URI endpoint = PushEndpoint.validate(sub[0]);
            // 고정된 공급자 호스트라도 사설/루프백 주소 해석은 거절한다.
            // 실제 네트워크 egress allowlist 또한 운영 활성화 전 검증해야 한다.
            for (InetAddress address : InetAddress.getAllByName(endpoint.getHost())) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                        || address.isSiteLocalAddress() || address.isMulticastAddress()
                        || (address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc))
                    return Outcome.FAILED;
            }
            String payload = "{\"notificationId\":\"" + notification + "\",\"type\":\"SALARY_DEPOSIT\"}";
            byte[] body = PushCrypto.encrypt(PushCrypto.ascii(payload),PushCrypto.decode(sub[1],65),PushCrypto.decode(sub[2],16));
            String origin = "https://" + endpoint.getHost();
            String header = PushCrypto.b64(PushCrypto.ascii("{\"typ\":\"JWT\",\"alg\":\"ES256\"}"));
            String claims = PushCrypto.b64(PushCrypto.ascii("{\"aud\":\"" + origin + "\",\"exp\":"
                    + Instant.now().plusSeconds(300).getEpochSecond() + ",\"sub\":\"" + subject + "\"}"));
            String input = header + "." + claims;
            String jwt = input + "." + PushCrypto.b64(PushCrypto.sign(privateKey,PushCrypto.ascii(input)));
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(3))
                    .header("Authorization","vapid t=" + jwt + ", k=" + publicKey)
                    .header("Content-Encoding","aes128gcm").header("Content-Type","application/octet-stream")
                    .header("TTL","60").header("Urgency","normal")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            int status = http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) return Outcome.EXPIRED;
            if (status >= 200 && status < 300) return Outcome.SENT;
            // 자동 재전송하지 않는다. 서버 응답과 실제 기기 표시 성공은 다르다.
            return Outcome.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Outcome.UNKNOWN;
        } catch (java.io.IOException e) {
            return Outcome.UNKNOWN;
        } catch (GeneralSecurityException | RuntimeException invalid) {
            return Outcome.FAILED;
        }
    }
}
