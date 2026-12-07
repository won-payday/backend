package com.won.payday.notification.service;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** RFC 8291/8188/8292의 프로토콜 조합. 암호 원시 연산은 JCA에 위임한다. */
final class PushCrypto {
    static final SecureRandom RANDOM = new SecureRandom();
    private PushCrypto() {}

    static byte[] decode(String value, int length) {
        if (value == null || !value.matches("[A-Za-z0-9_-]+={0,2}"))
            throw new IllegalArgumentException("잘못된 키 형식");
        byte[] decoded = Base64.getUrlDecoder().decode(value);
        if (decoded.length != length || !b64(decoded).equals(value.replaceAll("=+$", "")))
            throw new IllegalArgumentException("잘못된 키 길이");
        return decoded;
    }

    static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] ascii(String text) { return text.getBytes(StandardCharsets.US_ASCII); }

    private static ECParameterSpec parameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    static PublicKey publicKey(byte[] raw) throws GeneralSecurityException {
        if (raw.length != 65 || raw[0] != 4) throw new InvalidKeyException("P-256 공개키 형식");
        var params = parameters();
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw,1,33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw,33,65));
        BigInteger p = ((ECFieldFp) params.getCurve().getField()).getP();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0
                || !y.multiply(y).mod(p).equals(x.pow(3).add(params.getCurve().getA().multiply(x))
                    .add(params.getCurve().getB()).mod(p)))
            throw new InvalidKeyException("P-256 공개키 좌표");
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x,y), params));
    }

    static PrivateKey privateKey(byte[] raw) throws GeneralSecurityException {
        var p = parameters();
        var scalar = new BigInteger(1, raw);
        if (raw.length != 32 || scalar.signum() <= 0 || scalar.compareTo(p.getOrder()) >= 0)
            throw new InvalidKeyException("P-256 개인키 형식");
        return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(scalar,p));
    }

    private static byte[] coordinate(BigInteger v) {
        byte[] bytes = v.toByteArray(), fixed = new byte[32];
        int n = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - n, fixed, 32-n, n);
        return fixed;
    }

    static byte[] rawPublic(PublicKey key) {
        var point = ((ECPublicKey) key).getW();
        return concat(new byte[]{4}, coordinate(point.getAffineX()), coordinate(point.getAffineY()));
    }

    static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) length = Math.addExact(length, part.length);
        ByteBuffer out = ByteBuffer.allocate(length);
        for (byte[] part : parts) out.put(part);
        return out.array();
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key,"HmacSHA256"));
        return mac.doFinal(data);
    }

    static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] aad, byte[] input)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key,"AES"), new GCMParameterSpec(128,nonce));
        if (aad != null) cipher.updateAAD(aad);
        return cipher.doFinal(input);
    }

    static byte[] random(int size) {
        byte[] value = new byte[size];
        RANDOM.nextBytes(value);
        return value;
    }

    static byte[] encrypt(byte[] payload, byte[] receiver, byte[] auth) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        KeyPair ephemeral = generator.generateKeyPair();
        return encrypt(payload, receiver, auth, ephemeral.getPrivate(), rawPublic(ephemeral.getPublic()), random(16));
    }

    // 고정된 RFC 테스트 벡터의 재현에도 사용한다. 실제 발송에서는 매번 새 키와 salt를 생성한다.
    static byte[] encrypt(byte[] payload, byte[] receiver, byte[] auth, PrivateKey sender,
                          byte[] senderPublic, byte[] salt) throws GeneralSecurityException {
        if (payload.length > 3993 || auth.length != 16 || salt.length != 16 || senderPublic.length != 65)
            throw new IllegalArgumentException("푸시 암호화 입력");
        KeyAgreement ecdh = KeyAgreement.getInstance("ECDH");
        ecdh.init(sender);
        ecdh.doPhase(publicKey(receiver),true);
        byte[] ikm = hmac(hmac(auth,ecdh.generateSecret()),
                concat(ascii("WebPush: info"),new byte[]{0},receiver,senderPublic,new byte[]{1}));
        byte[] prk = hmac(salt,ikm);
        byte[] cek = Arrays.copyOf(hmac(prk,concat(ascii("Content-Encoding: aes128gcm"),new byte[]{0,1})),16);
        byte[] nonce = Arrays.copyOf(hmac(prk,concat(ascii("Content-Encoding: nonce"),new byte[]{0,1})),12);
        byte[] ciphertext = gcm(Cipher.ENCRYPT_MODE,cek,nonce,null,concat(payload,new byte[]{2}));
        byte[] header = ByteBuffer.allocate(86).put(salt).putInt(4096).put((byte)65).put(senderPublic).array();
        return concat(header,ciphertext);
    }

    static byte[] sign(PrivateKey key, byte[] value) throws GeneralSecurityException {
        Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(key,RANDOM);
        signer.update(value);
        return signer.sign();
    }

    static void validatePair(PublicKey publicKey, PrivateKey privateKey) throws GeneralSecurityException {
        byte[] probe = ascii("payday-push-key-check");
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(publicKey);
        verifier.update(probe);
        if (!verifier.verify(sign(privateKey,probe))) throw new InvalidKeyException("VAPID 키 불일치");
    }
}
