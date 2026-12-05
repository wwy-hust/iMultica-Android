package com.wangwenye.imultica.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class AuthStore {
    private static final String ALIAS = "imultica-mobile-session";
    private static final String CIPHER = "AES/GCM/NoPadding";

    private AuthStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("session", Context.MODE_PRIVATE);
    }

    private static synchronized SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null || !create) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    static boolean has(Context context) {
        return prefs(context).contains("credential");
    }

    static String load(Context context) throws Exception {
        String credential = prefs(context).getString("credential", null);
        if (credential == null) return "";
        SecretKey secret = key(false);
        if (secret == null) throw new IOException("设备上的登录密钥已失效，请重新登录。");
        String[] pieces = credential.split("\\.", 2);
        if (pieces.length != 2) throw new IOException("设备上的登录凭据无法读取，请重新登录。");
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, secret,
                    new GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception failure) {
            throw new IOException("设备上的登录凭据无法读取，请重新登录。", failure);
        }
    }

    static void save(Context context, String value) throws Exception {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        String iv = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP);
        String encrypted = Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!prefs(context).edit().putString("credential", iv + "." + encrypted).commit()) {
            throw new IOException("手机未能保存登录凭据。");
        }
    }

    static void clear(Context context) {
        prefs(context).edit().remove("credential").apply();
    }
}
