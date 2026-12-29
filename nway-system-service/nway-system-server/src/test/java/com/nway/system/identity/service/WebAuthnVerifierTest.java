package com.nway.system.identity.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("WebAuthnVerifier：注册/登录断言校验")
class WebAuthnVerifierTest {

    private static final String RP_ID = "localhost";
    private static final String ORIGIN = "http://localhost:5173";
    private static final String CHALLENGE = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final String OTHER_CHALLENGE = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";

    @Test
    @DisplayName("ES256 注册响应校验通过并返回凭证信息")
    void verifiesEs256Registration() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(32);
        String credentialIdText = b64(credentialId);
        byte[] authData = registrationAuthData(credentialId, keyPair, 0x45, 0);
        String clientDataJSON = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));
        String publicKey = b64(keyPair.getPublic().getEncoded());

        WebAuthnVerifier.RegistrationResult result = WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataJSON, b64(authData), publicKey, WebAuthnVerifier.ALG_ES256);

        assertThat(result.credentialId()).isEqualTo(credentialIdText);
        assertThat(result.algorithm()).isEqualTo("ES256");
        assertThat(result.signCount()).isZero();
        assertThat(result.publicKey()).isEqualTo(publicKey);
    }

    @Test
    @DisplayName("ES256 登录断言签名校验通过并返回计数器")
    void verifiesEs256Assertion() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] authData = assertionAuthData(7);
        byte[] clientDataJsonBytes = clientDataJson("webauthn.get", CHALLENGE, ORIGIN);
        String signature = b64(sign(keyPair.getPrivate(), authData, clientDataJsonBytes));

        long signCount = WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, ORIGIN, b64(keyPair.getPublic().getEncoded()), "ES256",
                b64(clientDataJsonBytes), b64(authData), signature);

        assertThat(signCount).isEqualTo(7L);
    }

    @Test
    @DisplayName("拒绝 tampered 签名 / 错误 challenge / 错误 origin")
    void rejectsTamperedAssertion() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] authData = assertionAuthData(1);
        byte[] clientDataJsonBytes = clientDataJson("webauthn.get", CHALLENGE, ORIGIN);
        String validSignature = b64(sign(keyPair.getPrivate(), authData, clientDataJsonBytes));
        String publicKey = b64(keyPair.getPublic().getEncoded());

        assertThatThrownBy(() -> WebAuthnVerifier.verifyAssertion(
                OTHER_CHALLENGE, RP_ID, ORIGIN, publicKey, "ES256",
                b64(clientDataJsonBytes), b64(authData), validSignature))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);

        assertThatThrownBy(() -> WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, "http://evil.example.com", publicKey, "ES256",
                b64(clientDataJsonBytes), b64(authData), validSignature))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);

        byte[] tampered = authData.clone();
        tampered[tampered.length - 1] ^= 0x01;
        assertThatThrownBy(() -> WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, ORIGIN, publicKey, "ES256",
                b64(clientDataJsonBytes), b64(tampered), validSignature))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);
    }

    @Test
    @DisplayName("拒绝未完成用户验证（UV 缺失）的注册与断言")
    void rejectsWithoutUserVerification() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));
        String publicKey = b64(keyPair.getPublic().getEncoded());
        // flags = UP | AT，缺少 UV
        String authDataNoUv = b64(registrationAuthData(credentialId, keyPair, 0x41, 0));

        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataCreate, authDataNoUv, publicKey, WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class)
                .hasMessageContaining("用户验证");

        byte[] assertionAuthData = assertionAuthData(0);
        assertionAuthData[32] = 0x01; // 仅 UP
        byte[] clientDataGet = clientDataJson("webauthn.get", CHALLENGE, ORIGIN);
        String signature = b64(sign(keyPair.getPrivate(), assertionAuthData, clientDataGet));
        assertThatThrownBy(() -> WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, ORIGIN, publicKey, "ES256",
                b64(clientDataGet), b64(assertionAuthData), signature))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class)
                .hasMessageContaining("用户验证");
    }

    @Test
    @DisplayName("拒绝 rpIdHash 不匹配与 credentialId 不一致")
    void rejectsRpIdAndCredentialMismatch() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        String otherCredentialId = b64(randomBytes(16));
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));
        String authData = b64(registrationAuthData(credentialId, keyPair, 0x45, 0));
        String publicKey = b64(keyPair.getPublic().getEncoded());

        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, "other.rp.id", ORIGIN, credentialIdText, credentialIdText,
                clientDataCreate, authData, publicKey, WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);

        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, otherCredentialId, otherCredentialId,
                clientDataCreate, authData, publicKey, WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);
    }

    @Test
    @DisplayName("拒绝 iframe topOrigin 与非法 BE/BS 标记，断言拒绝 AT 标记")
    void rejectsTopOriginBackupFlagsAndAssertionAtFlag() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        String publicKey = b64(keyPair.getPublic().getEncoded());

        // topOrigin 非空：顶层页面不接受 iframe 凭证
        String clientDataWithTopOrigin = b64(("{\"type\":\"webauthn.create\",\"challenge\":\""
                + CHALLENGE + "\",\"origin\":\"" + ORIGIN
                + "\",\"crossOrigin\":true,\"topOrigin\":\"http://evil.example.com\"}")
                .getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataWithTopOrigin, b64(registrationAuthData(credentialId, keyPair, 0x45, 0)),
                publicKey, WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);

        // BE=0 但 BS=1 为规范禁止的组合
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));
        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataCreate, b64(registrationAuthData(credentialId, keyPair, 0x55, 0)),
                publicKey, WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);

        // 断言 authenticatorData 中 AT 标记必须为 0
        byte[] assertionAuthData = assertionAuthData(1);
        assertionAuthData[32] = 0x45; // UP | UV | AT
        byte[] clientDataGet = clientDataJson("webauthn.get", CHALLENGE, ORIGIN);
        String signature = b64(sign(keyPair.getPrivate(), assertionAuthData, clientDataGet));
        assertThatThrownBy(() -> WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, ORIGIN, publicKey, "ES256",
                b64(clientDataGet), b64(assertionAuthData), signature))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);
    }

    @Test
    @DisplayName("兼容带 UTF-8 BOM 的 clientDataJSON 并校验 userHandle")
    void toleratesBomAndVerifiesUserHandle() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        byte[] clientDataBytes = clientDataJson("webauthn.create", CHALLENGE, ORIGIN);
        byte[] withBom = new byte[3 + clientDataBytes.length];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(clientDataBytes, 0, withBom, 3, clientDataBytes.length);

        assertThat(WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                b64(withBom), b64(registrationAuthData(credentialId, keyPair, 0x45, 0)),
                b64(keyPair.getPublic().getEncoded()), WebAuthnVerifier.ALG_ES256)
                .credentialId()).isEqualTo(credentialIdText);

        String storedHandle = "opaque-user-handle";
        String assertionHandle = b64(storedHandle.getBytes(StandardCharsets.UTF_8));
        WebAuthnVerifier.verifyUserHandle(assertionHandle, storedHandle, true);
        WebAuthnVerifier.verifyUserHandle(null, storedHandle, false);
        assertThatThrownBy(() -> WebAuthnVerifier.verifyUserHandle(null, storedHandle, true))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);
        assertThatThrownBy(() -> WebAuthnVerifier.verifyUserHandle(
                b64("other".getBytes(StandardCharsets.UTF_8)), storedHandle, false))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class);
    }

    @Test
    @DisplayName("拒绝缺少 COSE 公钥或与认证器数据公钥不一致的注册响应")
    void rejectsMissingOrMismatchedCosePublicKey() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        KeyPair otherKeyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));

        // authData 缺少 COSE credentialPublicKey
        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataCreate, b64(registrationAuthDataWithoutCose(credentialId, 0x45, 0)),
                b64(keyPair.getPublic().getEncoded()), WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class)
                .hasMessageContaining("凭证公钥");

        // authData 公钥属于 keyPair，但提交的是 otherKeyPair 的 SPKI 公钥
        assertThatThrownBy(() -> WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText,
                clientDataCreate, b64(registrationAuthData(credentialId, keyPair, 0x45, 0)),
                b64(otherKeyPair.getPublic().getEncoded()), WebAuthnVerifier.ALG_ES256))
                .isInstanceOf(WebAuthnVerifier.VerificationException.class)
                .hasMessageContaining("不一致");
    }

    @Test
    @DisplayName("接受规范上限 1023 字节 credentialId")
    void acceptsMaxLengthCredentialId() throws Exception {
        KeyPair keyPair = generateEcKeyPair();
        byte[] credentialId = randomBytes(1023);
        String credentialIdText = b64(credentialId);
        assertThat(credentialIdText).hasSize(1364);
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));

        WebAuthnVerifier.RegistrationResult result = WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText, clientDataCreate,
                b64(registrationAuthData(credentialId, keyPair, 0x45, 0)),
                b64(keyPair.getPublic().getEncoded()), WebAuthnVerifier.ALG_ES256);

        assertThat(result.credentialId()).hasSize(1364);
    }

    @Test
    @DisplayName("RS256 注册与登录断言校验通过")
    void verifiesRs256RegistrationAndAssertion() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        byte[] credentialId = randomBytes(16);
        String credentialIdText = b64(credentialId);
        String clientDataCreate = b64(clientDataJson("webauthn.create", CHALLENGE, ORIGIN));

        WebAuthnVerifier.RegistrationResult result = WebAuthnVerifier.verifyRegistration(
                CHALLENGE, RP_ID, ORIGIN, credentialIdText, credentialIdText, clientDataCreate,
                b64(registrationAuthData(credentialId, keyPair, 0x45, 0)),
                b64(keyPair.getPublic().getEncoded()), WebAuthnVerifier.ALG_RS256);
        assertThat(result.algorithm()).isEqualTo("RS256");

        byte[] assertionAuthData = assertionAuthData(3);
        byte[] clientDataGet = clientDataJson("webauthn.get", CHALLENGE, ORIGIN);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(assertionAuthData);
        signer.update(WebAuthnVerifier.sha256(clientDataGet));
        long signCount = WebAuthnVerifier.verifyAssertion(
                CHALLENGE, RP_ID, ORIGIN, b64(keyPair.getPublic().getEncoded()), "RS256",
                b64(clientDataGet), b64(assertionAuthData), b64(signer.sign()));
        assertThat(signCount).isEqualTo(3L);
    }

    private static KeyPair generateEcKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static byte[] sign(PrivateKey privateKey, byte[] authData, byte[] clientDataJsonBytes) throws Exception {
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(privateKey);
        signature.update(authData);
        signature.update(WebAuthnVerifier.sha256(clientDataJsonBytes));
        return signature.sign();
    }

    private static byte[] registrationAuthData(byte[] credentialId, KeyPair keyPair, int flags, long signCount)
            throws Exception {
        byte[] base = registrationAuthDataWithoutCose(credentialId, flags, signCount);
        byte[] coseKey = coseKeyFromPublicKey(keyPair.getPublic());
        byte[] authData = Arrays.copyOf(base, base.length + coseKey.length);
        System.arraycopy(coseKey, 0, authData, base.length, coseKey.length);
        return authData;
    }

    private static byte[] registrationAuthDataWithoutCose(byte[] credentialId, int flags, long signCount) {
        byte[] rpIdHash = WebAuthnVerifier.sha256(RP_ID.getBytes(StandardCharsets.UTF_8));
        byte[] authData = new byte[55 + credentialId.length];
        System.arraycopy(rpIdHash, 0, authData, 0, 32);
        authData[32] = (byte) flags;
        writeUInt32(authData, 33, signCount);
        // aaguid 37..52 全 0
        authData[53] = (byte) ((credentialId.length >> 8) & 0xFF);
        authData[54] = (byte) (credentialId.length & 0xFF);
        System.arraycopy(credentialId, 0, authData, 55, credentialId.length);
        return authData;
    }

    private static byte[] coseKeyFromPublicKey(PublicKey publicKey) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (publicKey instanceof ECPublicKey ecPublicKey) {
            ECPoint point = ecPublicKey.getW();
            writeCborHead(out, 5, 5);
            writeCborInt(out, 1);
            writeCborInt(out, 2); // kty: EC2
            writeCborInt(out, 3);
            writeCborInt(out, WebAuthnVerifier.ALG_ES256);
            writeCborInt(out, -1);
            writeCborInt(out, 1); // crv: P-256
            writeCborInt(out, -2);
            writeCborBytes(out, unsignedFixed(point.getAffineX(), 32));
            writeCborInt(out, -3);
            writeCborBytes(out, unsignedFixed(point.getAffineY(), 32));
            return out.toByteArray();
        }
        if (publicKey instanceof RSAPublicKey rsaPublicKey) {
            writeCborHead(out, 5, 4);
            writeCborInt(out, 1);
            writeCborInt(out, 3); // kty: RSA
            writeCborInt(out, 3);
            writeCborInt(out, WebAuthnVerifier.ALG_RS256);
            writeCborInt(out, -1);
            writeCborBytes(out, unsignedBytes(rsaPublicKey.getModulus()));
            writeCborInt(out, -2);
            writeCborBytes(out, unsignedBytes(rsaPublicKey.getPublicExponent()));
            return out.toByteArray();
        }
        throw new IllegalArgumentException("unsupported key type");
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            return Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return bytes;
    }

    private static byte[] unsignedFixed(BigInteger value, int length) {
        byte[] bytes = unsignedBytes(value);
        if (bytes.length > length) {
            throw new IllegalArgumentException("coordinate too large");
        }
        byte[] padded = new byte[length];
        System.arraycopy(bytes, 0, padded, length - bytes.length, bytes.length);
        return padded;
    }

    private static void writeCborHead(ByteArrayOutputStream out, int major, long value) {
        int prefix = major << 5;
        if (value < 24) {
            out.write(prefix | (int) value);
        } else if (value <= 0xFF) {
            out.write(prefix | 24);
            out.write((int) value);
        } else if (value <= 0xFFFF) {
            out.write(prefix | 25);
            out.write((int) (value >> 8) & 0xFF);
            out.write((int) value & 0xFF);
        } else {
            out.write(prefix | 26);
            out.write((int) (value >> 24) & 0xFF);
            out.write((int) (value >> 16) & 0xFF);
            out.write((int) (value >> 8) & 0xFF);
            out.write((int) value & 0xFF);
        }
    }

    private static void writeCborInt(ByteArrayOutputStream out, long value) {
        if (value >= 0) {
            writeCborHead(out, 0, value);
        } else {
            writeCborHead(out, 1, -1 - value);
        }
    }

    private static void writeCborBytes(ByteArrayOutputStream out, byte[] bytes) {
        writeCborHead(out, 2, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    private static byte[] assertionAuthData(long signCount) {
        byte[] rpIdHash = WebAuthnVerifier.sha256(RP_ID.getBytes(StandardCharsets.UTF_8));
        byte[] authData = new byte[37];
        System.arraycopy(rpIdHash, 0, authData, 0, 32);
        authData[32] = 0x05; // UP | UV
        writeUInt32(authData, 33, signCount);
        return authData;
    }

    private static void writeUInt32(byte[] data, int offset, long value) {
        data[offset] = (byte) ((value >> 24) & 0xFF);
        data[offset + 1] = (byte) ((value >> 16) & 0xFF);
        data[offset + 2] = (byte) ((value >> 8) & 0xFF);
        data[offset + 3] = (byte) (value & 0xFF);
    }

    private static byte[] clientDataJson(String type, String challenge, String origin) {
        return ("{\"type\":\"" + type + "\",\"challenge\":\"" + challenge
                + "\",\"origin\":\"" + origin + "\",\"crossOrigin\":false}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new java.security.SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static String b64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
