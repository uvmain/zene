package com.ianbaron.zene;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class NativeStore {
    private static final String ALIAS = "zene-player-config";
    private static final Object KEY_LOCK = new Object();
    private static final Object STORE_LOCK = new Object();
    final Context context;
    final SharedPreferences prefs;

    NativeStore(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("zene_player", Context.MODE_PRIVATE);
    }

    private SecretKey key() throws Exception {
        synchronized (KEY_LOCK) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (!store.containsAlias(ALIAS)) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
                generator.generateKey();
            }
            return (SecretKey) store.getKey(ALIAS, null);
        }
    }

    private String encrypt(JSONObject value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] ciphertext = cipher.doFinal(value.toString().getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" +
                Base64.encodeToString(ciphertext, Base64.NO_WRAP);
    }

    private JSONObject decrypt(String encoded) throws Exception {
        if (encoded.isEmpty()) throw new Exception("No saved data");
        String[] parts = encoded.split(":", 2);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8));
    }

    void saveConfig(JSONObject config) throws Exception {
        synchronized (STORE_LOCK) {
            if (!prefs.edit().putString("config", encrypt(config)).commit()) throw new Exception("Storage failed");
        }
    }

    JSONObject config() throws Exception {
        synchronized (STORE_LOCK) { return decrypt(prefs.getString("config", "")); }
    }

    boolean clearSession(boolean clearConfig) {
        synchronized (STORE_LOCK) {
            SharedPreferences.Editor edit = prefs.edit().remove("queue").remove("queue_items");
            if (clearConfig) edit.remove("config");
            return edit.commit();
        }
    }

    JSONObject queue() throws Exception {
        synchronized (STORE_LOCK) {
            JSONObject state = decrypt(prefs.getString("queue", ""));
            if (!state.has("items")) {
                state.put("items", decrypt(prefs.getString("queue_items", "")).getJSONArray("items"));
            }
            return state;
        }
    }

    void saveQueue(JSONObject queue, JSONArray items) throws Exception {
        synchronized (STORE_LOCK) {
            SharedPreferences.Editor edit = prefs.edit().putString("queue", encrypt(queue));
            if (items != null) edit.putString("queue_items", encrypt(new JSONObject().put("items", items)));
            edit.apply();
        }
    }

    static String hash(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(java.util.Locale.US, "%02x", b & 255));
        return out.toString();
    }

    String account(JSONObject config) throws Exception {
        return hash(config.getString("serverUrl") + "\n" + config.getString("apiKey"));
    }

    private File podcastDirectory(JSONObject config) throws Exception {
        return new File(context.getFilesDir(), "podcasts/" + account(config));
    }

    File podcast(JSONObject config, String id) throws Exception {
        File dir = podcastDirectory(config);
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("Storage unavailable");
        return new File(dir, hash(id) + ".audio");
    }

    String indexKey(JSONObject config) throws Exception { return "downloads_" + account(config); }

    JSONObject downloads(JSONObject config) throws Exception {
        synchronized (STORE_LOCK) {
            String encoded = prefs.getString(indexKey(config), "");
            return encoded.isEmpty() ? new JSONObject() : decrypt(encoded);
        }
    }

    void saveDownloads(JSONObject config, JSONObject index) throws Exception {
        synchronized (STORE_LOCK) {
            if (!prefs.edit().putString(indexKey(config), encrypt(index)).commit()) throw new Exception("Storage failed");
        }
    }

    private String scrobbleKey(String account) { return "scrobbles_" + account; }

    private JSONObject scrobblesLocked(String account) throws Exception {
        String encoded = prefs.getString(scrobbleKey(account), "");
        return encoded.isEmpty() ? new JSONObject().put("events", new JSONArray()) : decrypt(encoded);
    }

    String enqueueScrobble(String id) throws Exception {
        synchronized (STORE_LOCK) {
            String account = account(config());
            JSONObject pending = scrobblesLocked(account);
            pending.getJSONArray("events").put(new JSONObject()
                    .put("eventId", java.util.UUID.randomUUID().toString()).put("id", id));
            if (!prefs.edit().putString(scrobbleKey(account), encrypt(pending)).commit())
                throw new Exception("Storage failed");
            return account;
        }
    }

    JSONObject firstScrobble(String account) throws Exception {
        synchronized (STORE_LOCK) {
            JSONArray events = scrobblesLocked(account).getJSONArray("events");
            return events.length() == 0 ? null : events.getJSONObject(0);
        }
    }

    void acknowledgeScrobble(String account, String eventId) throws Exception {
        synchronized (STORE_LOCK) {
            JSONObject pending = scrobblesLocked(account);
            JSONArray events = pending.getJSONArray("events");
            for (int i = 0; i < events.length(); i++) {
                if (eventId.equals(events.getJSONObject(i).optString("eventId"))) {
                    events.remove(i);
                    break;
                }
            }
            SharedPreferences.Editor edit = prefs.edit();
            if (events.length() == 0) edit.remove(scrobbleKey(account));
            else edit.putString(scrobbleKey(account), encrypt(pending));
            if (!edit.commit()) throw new Exception("Storage failed");
        }
    }
}
