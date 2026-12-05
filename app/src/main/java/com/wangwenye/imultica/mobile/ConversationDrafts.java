package com.wangwenye.imultica.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** Local drafts captured for one authenticated account and workspace. */
final class ConversationDrafts {
    private static final String PREFS = "conversation_drafts";
    private static final String VISIBLE = ".visible";
    private static final String KEY_PREFIX = "draft-v1.";

    private final Context context;
    private final String accountScope;
    private final String scopeToken;
    private String lastKey;
    private String lastCiphertext;
    private String lastFingerprint;

    private ConversationDrafts(Context context, String workspaceId) {
        this.context = context;
        accountScope = workspaceId == null || workspaceId.isEmpty() ? null : AuthStore.captureDraftScope(context);
        scopeToken = accountScope == null ? "" : fingerprint("workspace\n" + accountScope + "\n" + workspaceId);
    }

    static ConversationDrafts open(Context context, String workspaceId) {
        return new ConversationDrafts(context.getApplicationContext(), workspaceId);
    }

    String scopeToken() {
        return scopeToken;
    }

    boolean isCurrent() {
        return accountScope != null && AuthStore.isDraftScopeCurrent(context, accountScope);
    }

    JSONObject load(String kind, String id) {
        String key = storageKey(kind, id);
        if (key == null) return null;
        synchronized (AuthStore.SESSION_LOCK) {
            if (!isCurrent()) return null;
            String encrypted = prefs(context).getString(key, null);
            if (encrypted == null) return null;
            try {
                byte[] plain = AuthStore.decryptDraft(encrypted, key);
                JSONObject payload = new JSONObject(new String(plain, StandardCharsets.UTF_8));
                remember(key, encrypted, AuthStore.fingerprint(plain));
                return payload;
            } catch (Exception unavailable) {
                return null;
            }
        }
    }

    boolean has(String kind, String id) {
        String key = storageKey(kind, id);
        if (key == null) return false;
        synchronized (AuthStore.SESSION_LOCK) {
            return isCurrent() && prefs(context).getBoolean(key + VISIBLE, false);
        }
    }

    boolean save(String kind, String id, JSONObject draft) {
        return save(kind, id, draft, false);
    }

    boolean save(String kind, String id, JSONObject draft, boolean durable) {
        String key = storageKey(kind, id);
        if (key == null) return false;
        synchronized (AuthStore.SESSION_LOCK) {
            if (!isCurrent()) return false;
            SharedPreferences drafts = prefs(context);
            String existing = drafts.getString(key, null);
            String marker = key + VISIBLE;
            if (draft == null) {
                if (durable || existing != null || drafts.contains(marker)) {
                    if (!write(drafts.edit().remove(key).remove(marker), durable)) return false;
                }
                if (key.equals(lastKey)) remember(null, null, null);
                return true;
            }
            try {
                byte[] plain = draft.toString().getBytes(StandardCharsets.UTF_8);
                String currentFingerprint = AuthStore.fingerprint(plain);
                boolean visible = draft.optBoolean("visible", true);
                String encrypted = existing;
                if (existing == null || !key.equals(lastKey) || !existing.equals(lastCiphertext)
                        || !currentFingerprint.equals(lastFingerprint)) {
                    encrypted = AuthStore.encryptDraft(plain, key);
                }
                if (durable || !encrypted.equals(existing) || visible != drafts.getBoolean(marker, false)) {
                    SharedPreferences.Editor edit = drafts.edit().putString(key, encrypted).putBoolean(marker, visible);
                    if (!write(edit, durable)) return false;
                }
                remember(key, encrypted, currentFingerprint);
                return true;
            } catch (Exception unavailable) {
                return false;
            }
        }
    }

    private static boolean write(SharedPreferences.Editor edit, boolean durable) {
        if (durable) return edit.commit();
        edit.apply();
        return true;
    }

    private void remember(String key, String encrypted, String payloadFingerprint) {
        lastKey = key;
        lastCiphertext = encrypted;
        lastFingerprint = payloadFingerprint;
    }

    private String storageKey(String kind, String id) {
        if (scopeToken.isEmpty() || id == null || id.isEmpty()
                || !("task".equals(kind) || "chat".equals(kind))) return null;
        return KEY_PREFIX + fingerprint(scopeToken + "\n" + kind + "\n" + id);
    }

    private static String fingerprint(String value) {
        return AuthStore.fingerprint(value.getBytes(StandardCharsets.UTF_8));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // The auth store calls this while holding SESSION_LOCK, after changing the account scope.
    static void discard(Context context) {
        prefs(context).edit().clear().apply();
    }
}
