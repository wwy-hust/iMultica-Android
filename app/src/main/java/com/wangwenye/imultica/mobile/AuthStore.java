package com.wangwenye.imultica.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class AuthStore {
    // Auth changes and draft reads/writes use the same lock, including the scope check.
    static final Object SESSION_LOCK = new Object();
    private static final String SESSION_ALIAS = "imultica-mobile-session";
    private static final String DRAFT_ALIAS = "imultica-mobile-drafts-v1";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final String CREDENTIAL = "credential";
    private static final String VERIFIED_ACCOUNT = "draft_account";
    private static final String DRAFT_SCOPE = "draft_scope";
    private static long loginGeneration;

    private AuthStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("session", Context.MODE_PRIVATE);
    }

    private static SecretKey key(String alias, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias, null);
        if (existing != null || !create) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    static boolean has(Context context) {
        synchronized (SESSION_LOCK) {
            return prefs(context).contains(CREDENTIAL);
        }
    }

    static String load(Context context) throws Exception {
        String credential;
        synchronized (SESSION_LOCK) {
            credential = prefs(context).getString(CREDENTIAL, null);
        }
        return credential == null ? "" : decryptCredential(credential);
    }

    private static String decryptCredential(String credential) throws Exception {
        SecretKey secret = key(SESSION_ALIAS, false);
        if (secret == null) throw new IOException("设备上的登录密钥已失效，请重新登录。");
        try {
            return new String(decrypt(secret, credential, null), StandardCharsets.UTF_8);
        } catch (Exception failure) {
            throw new IOException("设备上的登录凭据无法读取，请重新登录。", failure);
        }
    }

    static void save(Context context, String value) throws Exception {
        synchronized (SESSION_LOCK) {
            saveLocked(context, value, null);
        }
    }

    static void save(Context context, String value, String accountId) throws Exception {
        synchronized (SESSION_LOCK) {
            saveLocked(context, value, accountFingerprint(accountId));
        }
    }

    static long loginGeneration() {
        synchronized (SESSION_LOCK) {
            return loginGeneration;
        }
    }

    static boolean saveLogin(Context context, String value, String accountId, long expectedGeneration) throws Exception {
        synchronized (SESSION_LOCK) {
            if (loginGeneration != expectedGeneration) return false;
            saveLocked(context, value, accountFingerprint(accountId));
            return true;
        }
    }

    private static String accountFingerprint(String accountId) throws IOException {
        if (accountId == null || accountId.trim().isEmpty()) throw new IOException("无法确认登录账号。");
        return fingerprint(("account\n" + accountId.trim()).getBytes(StandardCharsets.UTF_8));
    }

    private static void saveLocked(Context context, String value, String verifiedAccount) throws Exception {
        SharedPreferences session = prefs(context);
        String priorCredential = session.getString(CREDENTIAL, null);
        String priorAccount = session.getString(VERIFIED_ACCOUNT, null);
        String priorStoredScope = session.getString(DRAFT_SCOPE, null);
        String priorScope = draftScope(priorCredential, priorStoredScope);
        boolean keepScope = false;
        if (priorScope != null) {
            if (verifiedAccount != null) {
                keepScope = priorStoredScope != null && !priorStoredScope.isEmpty() && verifiedAccount.equals(priorAccount);
            } else if (sameCredential(priorCredential, value)) {
                keepScope = true;
                verifiedAccount = priorAccount;
            }
        }
        String scope = keepScope ? priorScope : UUID.randomUUID().toString();
        String encrypted = encrypt(key(SESSION_ALIAS, true), value.getBytes(StandardCharsets.UTF_8), null);
        if (!session.edit().putString(CREDENTIAL, encrypted).putString(VERIFIED_ACCOUNT, verifiedAccount)
                .putString(DRAFT_SCOPE, scope).commit()) {
            session.edit().putString(CREDENTIAL, priorCredential).putString(VERIFIED_ACCOUNT, priorAccount)
                    .putString(DRAFT_SCOPE, priorStoredScope).apply();
            throw new IOException("手机未能保存登录凭据。");
        }
        loginGeneration++;
        if (!keepScope) ConversationDrafts.discard(context);
    }

    private static boolean sameCredential(String encrypted, String value) {
        try {
            return value.equals(decryptCredential(encrypted));
        } catch (Exception unreadableCredential) {
            return false;
        }
    }

    static void clear(Context context) {
        synchronized (SESSION_LOCK) {
            loginGeneration++;
            prefs(context).edit().remove(CREDENTIAL).remove(VERIFIED_ACCOUNT).remove(DRAFT_SCOPE).commit();
            ConversationDrafts.discard(context);
        }
    }

    static String captureDraftScope(Context context) {
        synchronized (SESSION_LOCK) {
            SharedPreferences session = prefs(context);
            return draftScope(session.getString(CREDENTIAL, null), session.getString(DRAFT_SCOPE, null));
        }
    }

    static boolean isDraftScopeCurrent(Context context, String scope) {
        synchronized (SESSION_LOCK) {
            return scope != null && scope.equals(captureDraftScope(context));
        }
    }

    private static String draftScope(String credential, String scope) {
        if (credential == null) return null;
        if (scope != null && !scope.isEmpty()) return scope;
        // Legacy installs already persisted this random IV with the credential; using it as
        // the opaque namespace avoids losing a committed draft if the process stops abruptly.
        int separator = credential.indexOf('.');
        return separator <= 0 ? null : "legacy." + credential.substring(0, separator);
    }

    static String encryptDraft(byte[] plain, String storageKey) throws Exception {
        return encrypt(key(DRAFT_ALIAS, true), plain, storageKey);
    }

    static byte[] decryptDraft(String envelope, String storageKey) throws Exception {
        SecretKey secret = key(DRAFT_ALIAS, false);
        if (secret == null) throw new IOException("设备上的草稿密钥已失效。");
        return decrypt(secret, envelope, storageKey);
    }

    private static String encrypt(SecretKey secret, byte[] plain, String associatedKey) throws Exception {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, secret);
        if (associatedKey != null) cipher.updateAAD(associatedKey.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "."
                + Base64.encodeToString(cipher.doFinal(plain), Base64.NO_WRAP);
    }

    private static byte[] decrypt(SecretKey secret, String envelope, String associatedKey) throws Exception {
        String[] pieces = envelope.split("\\.", 2);
        if (pieces.length != 2) throw new IOException("无法读取加密数据。");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, secret,
                new GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)));
        if (associatedKey != null) cipher.updateAAD(associatedKey.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP));
    }

    static String fingerprint(byte[] value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value);
            return Base64.encodeToString(hash, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("设备不支持 SHA-256。", unavailable);
        }
    }
}
