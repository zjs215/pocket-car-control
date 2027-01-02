package com.otrong.carcontrol.phone;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class BrandPackStore {
    static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_ENVELOPE_CACHE = 48;
    // Trial signing keys. Their private halves are kept outside the source tree.
    private static final List<String> PUBLIC_KEYS = List.of(
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAErz+SnU80ZbpiBH/zlQK2QFXhkGtGBeTzH/RTRcBOhgOuSuiYXx8rb1+SaFgOK/0rhyApJP8iAFd4thBND/gDbQ==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwmL+Qd7zcDR8Dsgrtxpoq7Mvwy9aIS4j7hT35X6x8ARMTSzw6wpNcxnXJpGIfS61fPCzzgdc+jAso4P6Qv4Stw==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEL+fSkjVUL34JiAbPTJmbpY1mTXnbPNWtQBsDnpcOrUqSA4Appbsqvo0qFhHeVdDwMKVb5FF7OkybPrfqutcouA==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE7miGKGEKOjjeBQtNamOSiWfqqFZpz6CN+wEf7/y8MdiDYMZmCy1X6fDflz4rfvBtTmHbbvqC/YduZwtjRTY7Qg==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE0+AKrZIPr45lY7IoIR/DAhDuH+IZ8tmollRoSZgg/X+8Nih2WilWec6wvtUxaU5pU8WCT08Ou/7XlW/Zre7+Gw==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyrhaM+Fuh5yk1qRUOzfN20GciqyUxJF4CMg+adgN5FJsOZPIc/AYCP4eIYB3UU4h3BvPegE3Te0HF+ik/0LfBQ==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEnBEzvUi4yGe2y2wN8ZRFAx4qqHxWd3qKx4MKagOMCEe6uDx0SGCAU7aAzfvnp02CMZ7fPaIjpWq9uYKQDvhn0g==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAECnCl6xAF8PuFO7gvKUr0m3/TWws6H26y0MQAAR1xbM0QznNuzs6Iq2Cm2Afdb0i2EAlFf1uk85gR65lcJ86mww==",
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEN0ZvunQBKF8ajR78+ZbgXe0FS/+FnGhX8+hOw5m6j106vWnM3RN5f1/rt/TKgfdHLQfFm0jOVkfI12WyuwnegQ==",
            // Unified long-term brand-pack signing key (kid 50d365f3cdc03364); private half in GitHub Actions secret BRANDPACK_SIGN_KEY_PEM.
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEzyS2RH57vhtDdOAenxT0i+3PCY2TDMJwmww2JNePHmmZSxiJK7VBMzVW7pjoQxffRSiNiYtNSvSYpdoiKlMjOw=="
    );

    record TrustedKey(String kid, PublicKey publicKey) {}

    private static final List<TrustedKey> TRUSTED_KEYS;
    private static final Map<String, TrustedKey> KEYS_BY_ID;
    private static final Map<String, VerifiedPayload> ENVELOPE_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, VerifiedPayload> eldest) {
                    return size() > MAX_ENVELOPE_CACHE;
                }
            });

    static {
        try {
            var factory = KeyFactory.getInstance("EC");
            var decoder = Base64.getDecoder();
            var parsed = new ArrayList<TrustedKey>(PUBLIC_KEYS.size());
            var byId = new LinkedHashMap<String, TrustedKey>(PUBLIC_KEYS.size());
            for (String encodedKey : PUBLIC_KEYS) {
                byte[] der = decoder.decode(encodedKey);
                String kid = keyId(der);
                PublicKey pub = factory.generatePublic(new X509EncodedKeySpec(der));
                TrustedKey trusted = new TrustedKey(kid, pub);
                parsed.add(trusted);
                byId.put(kid, trusted);
            }
            TRUSTED_KEYS = List.copyOf(parsed);
            KEYS_BY_ID = Collections.unmodifiableMap(byId);
        } catch (GeneralSecurityException impossible) {
            throw new ExceptionInInitializerError(impossible);
        }
    }

    static String keyId(byte[] spkiDer) {
        return BrandIcons.sha256(spkiDer).substring(0, 16);
    }

    static List<String> trustedKeyIds() {
        return List.copyOf(KEYS_BY_ID.keySet());
    }

    interface StoreIo {
        byte[] read(File file) throws IOException;
        void write(File file, byte[] bytes) throws IOException;
        void warn(String message);
    }

    private static final StoreIo ANDROID_IO = new StoreIo() {
        @Override public byte[] read(File file) throws IOException {
            try (var input = new AtomicFile(file).openRead()) {
                return readBounded(input);
            }
        }

        @Override public void write(File file, byte[] bytes) throws IOException {
            AtomicFile target = new AtomicFile(file);
            var output = target.startWrite();
            try {
                output.write(bytes);
                target.finishWrite(output);
            } catch (IOException | RuntimeException failed) {
                target.failWrite(output);
                throw failed;
            }
        }

        @Override public void warn(String message) {
            android.util.Log.w("BrandPackStore", message);
        }
    };

    private final File directory;
    private final StoreIo io;

    record VerifiedPayload(byte[] payload, String sha256) {}
    record Prepared(BrandPack pack, byte[] envelope, boolean alreadyInstalled, boolean allowCatalogRestore) {
        Prepared(BrandPack pack, byte[] envelope, boolean alreadyInstalled) {
            this(pack, envelope, alreadyInstalled, false);
        }
    }

    BrandPackStore(Context context) {
        this(new File(context.getFilesDir(), "brand-packs"), ANDROID_IO);
    }

    BrandPackStore(File directory, StoreIo io) {
        this.directory = directory;
        this.io = io;
    }

    synchronized List<BrandPack> installed() {
        File[] files = directory.listFiles((dir, name) -> name.matches("[A-Z][A-Z0-9_]{1,23}\\.json(\\.bak)?"));
        if (files == null) return List.of();
        List<String> ids = new ArrayList<>();
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".json.bak")) name = name.substring(0, name.length() - 4);
            String id = name.substring(0, name.length() - 5);
            if (!ids.contains(id)) ids.add(id);
        }
        List<BrandPack> valid = new ArrayList<>();
        for (String id : ids) {
            BrandPack pack = installed(id);
            if (pack != null) valid.add(pack);
        }
        valid.sort(Comparator.comparing(BrandPack::id));
        return valid;
    }

    synchronized BrandPack installed(String id) {
        if (id == null || !id.matches("[A-Z][A-Z0-9_]{1,23}")) return null;
        File file = new File(directory, id + ".json");
        File backup = new File(directory, id + ".json.bak");
        if (!file.isFile() && !backup.isFile()) return null;
        try {
            BrandPack pack = verified(io.read(file));
            if (id.equals(pack.id()) && pack.hasVerifiedPayload()) return pack;
            io.warn("Ignoring mismatched installed brand pack");
        } catch (IOException invalid) {
            io.warn("Ignoring invalid installed brand pack");
        }
        return null;
    }

    synchronized Prepared prepare(InputStream input) throws IOException {
        return prepare(readBounded(input));
    }

    static boolean hasCompatibleOfficialIdentity(BrandPack previous, BrandPack target) {
        return previous != null
                && target != null
                && target.packageName().equals(previous.packageName())
                && target.certificate().equals(previous.certificate());
    }

    static Prepared prepareCatalogRestore(byte[] envelope, BrandPack installedPack) throws IOException {
        BrandPack pack = verified(envelope);
        if (installedPack != null && pack.id().equals(installedPack.id())) {
            if (pack.equals(installedPack)) {
                return new Prepared(installedPack, envelope, true, true);
            }
            if (!hasCompatibleOfficialIdentity(installedPack, pack)) {
                throw new IOException("适配包版本或官方组件身份冲突");
            }
        }
        return new Prepared(pack, envelope, false, true);
    }

    synchronized Prepared prepare(byte[] envelope) throws IOException {
        return prepareInternal(envelope, false);
    }

    synchronized Prepared prepareCatalogRestore(byte[] envelope) throws IOException {
        return prepareInternal(envelope, true);
    }

    private Prepared prepareInternal(byte[] envelope, boolean allowCatalogRestore) throws IOException {
        BrandPack pack = verified(envelope);
        for (BrandPack previous : installed()) {
            if (pack.id().equals(previous.id())) {
                if (!allowCatalogRestore && pack.version() < previous.version()) {
                    throw new IOException("已安装更新版本，不能降级");
                }
                if (pack.equals(previous)) return new Prepared(previous, envelope, true, allowCatalogRestore);
                if (!allowCatalogRestore && pack.version() == previous.version()) {
                    throw new IOException("适配包版本或官方组件身份冲突");
                }
                if (!hasCompatibleOfficialIdentity(previous, pack)) {
                    throw new IOException("适配包版本或官方组件身份冲突");
                }
            } else if (pack.hostId() == previous.hostId()) {
                throw new IOException("适配包宿主标识冲突");
            }
        }
        return new Prepared(pack, envelope, false, allowCatalogRestore);
    }

    synchronized BrandPack commit(Prepared prepared) throws IOException {
        if (prepared == null || prepared.pack() == null || !prepared.pack().hasVerifiedPayload()) {
            throw new IOException("适配包未经签名校验");
        }
        BrandPack verifiedEnvelopePack = verified(prepared.envelope());
        if (!verifiedEnvelopePack.equals(prepared.pack())) {
            throw new IOException("待提交适配包摘要与预检结果不一致");
        }
        BrandPack pack = verifiedEnvelopePack;
        boolean allowRestore = prepared.allowCatalogRestore();
        for (BrandPack previous : installed()) {
            if (pack.id().equals(previous.id())) {
                if (!allowRestore && pack.version() < previous.version()) {
                    throw new IOException("已安装更新版本，不能降级");
                }
                if (pack.equals(previous)) return previous;
                if (!allowRestore && pack.version() == previous.version()) {
                    throw new IOException("适配包版本或官方组件身份冲突");
                }
                if (!hasCompatibleOfficialIdentity(previous, pack)) {
                    throw new IOException("适配包版本或官方组件身份冲突");
                }
            } else if (pack.hostId() == previous.hostId()) {
                throw new IOException("适配包宿主标识冲突");
            }
        }
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("无法创建适配包目录");
        }
        io.write(new File(directory, pack.id() + ".json"), prepared.envelope());
        return pack;
    }

    synchronized BrandPack install(InputStream input) throws IOException {
        return commit(prepare(input));
    }

    synchronized byte[] readInstalledEnvelope(String id) {
        if (installed(id) == null) return null;
        try {
            return io.read(new File(directory, id + ".json"));
        } catch (IOException ignored) {
            return null;
        }
    }

    static VerifiedPayload verifyEnvelope(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) throw new IOException("适配包文件为空");
        if (bytes.length > MAX_BYTES) throw new IOException("适配包超过大小限制");
        String envelopeDigest = BrandIcons.sha256(bytes);
        VerifiedPayload cached = ENVELOPE_CACHE.get(envelopeDigest);
        if (cached != null) {
            return new VerifiedPayload(cached.payload().clone(), cached.sha256());
        }
        try {
            var envelope = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            Iterator<String> fields = envelope.keys();
            while (fields.hasNext()) {
                String field = fields.next();
                if (!"payload".equals(field) && !"signature".equals(field) && !"kid".equals(field)) {
                    throw new IOException("适配包格式或签名无效");
                }
            }
            if (!(envelope.opt("payload") instanceof String encodedPayload)
                    || !(envelope.opt("signature") instanceof String encodedSig)) {
                throw new IOException("适配包格式或签名无效");
            }
            var decoder = Base64.getDecoder();
            byte[] payload = decoder.decode(encodedPayload);
            if (payload.length == 0) throw new IOException("适配包内容为空");
            byte[] sigBytes = decoder.decode(encodedSig);
            if (envelope.has("kid")) {
                Object rawKid = envelope.get("kid");
                if (!(rawKid instanceof String kid) || !kid.matches("[0-9a-f]{16}")) {
                    throw new IOException("适配包格式或签名无效");
                }
                TrustedKey pinned = KEYS_BY_ID.get(kid);
                if (pinned == null || !verifySignature(pinned.publicKey(), payload, sigBytes)) {
                    throw new IOException("适配包签名无效");
                }
            } else {
                boolean matched = false;
                for (TrustedKey trusted : TRUSTED_KEYS) {
                    if (verifySignature(trusted.publicKey(), payload, sigBytes)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) throw new IOException("适配包签名无效");
            }
            String payloadSha256 = BrandIcons.sha256(payload);
            ENVELOPE_CACHE.put(envelopeDigest, new VerifiedPayload(payload.clone(), payloadSha256));
            return new VerifiedPayload(payload, payloadSha256);
        } catch (JSONException | IllegalArgumentException invalid) {
            throw new IOException("适配包格式或签名无效", invalid);
        }
    }

    private static boolean verifySignature(PublicKey key, byte[] payload, byte[] sigBytes) {
        try {
            var signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(key);
            signature.update(payload);
            return signature.verify(sigBytes);
        } catch (GeneralSecurityException invalid) {
            return false;
        }
    }

    static BrandPack verified(byte[] bytes) throws IOException {
        VerifiedPayload verified = verifyEnvelope(bytes);
        try {
            return BrandPack.parse(new JSONObject(new String(verified.payload(), StandardCharsets.UTF_8)), verified.sha256());
        } catch (JSONException invalid) {
            String detail = invalid.getMessage();
            throw new IOException(detail == null || detail.isBlank() ? "适配包格式无效" : detail, invalid);
        }
    }

    static byte[] readBounded(InputStream input) throws IOException {
        return readBounded(input, () -> false);
    }

    static byte[] readBounded(InputStream input, BooleanSupplier cancelled) throws IOException {
        if (input == null) throw new IOException("无法打开适配包");
        var content = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int size;
        while (true) {
            if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("已取消读取适配包");
            size = input.read(buffer);
            if (size == -1) break;
            if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("已取消读取适配包");
            if (content.size() + size > MAX_BYTES) throw new IOException("适配包超过大小限制");
            content.write(buffer, 0, size);
        }
        if (content.size() == 0) throw new IOException("适配包文件为空");
        return content.toByteArray();
    }
}
