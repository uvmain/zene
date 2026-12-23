package com.ianbaron.zene;

import android.net.Uri;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

@UnstableApi
final class NativeBackend {
    private final NativeStore store;
    NativeBackend(NativeStore store) { this.store = store; }

    static String form(JSONObject config, String id) {
        return "apiKey=" + Uri.encode(config.optString("apiKey")) + "&c=zene-frontend&v=1.16.0&f=json&id=" + Uri.encode(id);
    }

    static HttpURLConnection openRequest(String url, String contentType, int length) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", contentType);
        conn.setFixedLengthStreamingMode(length);
        return conn;
    }

    static void sendRequest(HttpURLConnection conn, byte[] body) throws IOException {
        try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        int status = conn.getResponseCode();
        if (status < 200 || status >= 300) {
            throw new IOException("Server request failed (HTTP " + status + ")");
        }
    }

    static HttpURLConnection request(String url, String contentType, byte[] body) throws IOException {
        HttpURLConnection conn = openRequest(url, contentType, body.length);
        try { sendRequest(conn, body); }
        catch (IOException e) { conn.disconnect(); throw e; }
        return conn;
    }

    static String read(InputStream input, int limit) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > limit) throw new IOException("Server response too large");
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    private static long quality(JSONObject config, String key) {
        long n = config.optLong(key, 0);
        return n > 0 ? Math.min(n, 10000000L) * 1000 : 10000000000L;
    }

    private static JSONObject clientInfo(JSONObject config) throws Exception {
        JSONArray direct = new JSONArray();
        for (String[] profile : new String[][] {{"mp3","mp3"}, {"flac","flac"}, {"ogg","opus"}, {"webm","opus"}, {"mp4","aac"}}) {
            direct.put(new JSONObject().put("containers", new JSONArray().put(profile[0]))
                    .put("audioCodecs", new JSONArray().put(profile[1])).put("protocols", new JSONArray().put("http")));
        }
        JSONArray transcode = new JSONArray();
        transcode.put(new JSONObject().put("container","mp3").put("audioCodec","mp3").put("protocol","http"));
        return new JSONObject().put("name","zene-android").put("platform","Android")
                .put("maxAudioBitrate", quality(config,"directPlayMaxQuality"))
                .put("maxTranscodingAudioBitrate", quality(config,"transcodeStreamQuality"))
                .put("directPlayProfiles",direct).put("transcodingProfiles",transcode).put("codecProfiles",new JSONArray());
    }

    private static DataSpec direct(DataSpec spec, JSONObject config, String id) throws Exception {
        return spec.buildUpon().setUri(config.getString("serverUrl") + "/rest/stream.view")
                .setHttpMethod(DataSpec.HTTP_METHOD_POST)
                .setHttpBody((form(config, id) + "&format=raw").getBytes(StandardCharsets.UTF_8))
                .setHttpRequestHeaders(java.util.Collections.singletonMap("Content-Type", "application/x-www-form-urlencoded"))
                .build();
    }

    DataSpec resolve(DataSpec spec) throws IOException {
        if (!"zene".equals(spec.uri.getScheme())) return spec;
        try {
            String type = spec.uri.getHost();
            String id = spec.uri.getQueryParameter("id");
            if (id == null || !("song".equals(type) || "podcast".equals(type))) throw new IOException("Invalid media");
            JSONObject config = store.config();
            if ("podcast".equals(type)) {
                java.io.File file = store.podcast(config, id);
                if (store.downloads(config).has(id) && file.isFile())
                    return spec.buildUpon().setUri(Uri.fromFile(file)).build();
            }
            // The decision endpoint requires JSON, so its authentication is in the query.
            Uri decisionUrl = Uri.parse(config.getString("serverUrl") + "/rest/getTranscodeDecision").buildUpon()
                    .appendQueryParameter("apiKey",config.getString("apiKey")).appendQueryParameter("c","zene-frontend")
                    .appendQueryParameter("v","1.16.0").appendQueryParameter("f","json")
                    .appendQueryParameter("mediaId",id).appendQueryParameter("mediaType",type).build();
            JSONObject decision;
            try {
                HttpURLConnection conn = request(decisionUrl.toString(), "application/json",
                        clientInfo(config).toString().getBytes(StandardCharsets.UTF_8));
                JSONObject response;
                try { response = new JSONObject(read(conn.getInputStream(), 1024 * 1024)).getJSONObject("subsonic-response"); }
                finally { conn.disconnect(); }
                if (!"ok".equals(response.optString("status"))) throw new IOException("Server rejected playback");
                decision = response.getJSONObject("transcodeDecision");
            } catch (Exception e) {
                // Some servers cannot inspect a remote podcast until it has been downloaded.
                if ("podcast".equals(type)) return direct(spec, config, id);
                throw e;
            }
            String body = form(config, id);
            String path;
            if (decision.optBoolean("canDirectPlay")) {
                return direct(spec, config, id);
            } else if (decision.optBoolean("canTranscode") && !decision.optString("transcodeParams").isEmpty()) {
                path = "/rest/getTranscodeStream.view";
                body += "&mediaId=" + Uri.encode(id) + "&mediaType=" + Uri.encode(type)
                        + "&transcodeParams=" + Uri.encode(decision.getString("transcodeParams"));
            } else throw new IOException("Server cannot play this item");
            return spec.buildUpon().setUri(config.getString("serverUrl") + path)
                    .setHttpMethod(DataSpec.HTTP_METHOD_POST)
                    .setHttpBody(body.getBytes(StandardCharsets.UTF_8))
                    .setHttpRequestHeaders(java.util.Collections.singletonMap("Content-Type", "application/x-www-form-urlencoded"))
                    .build();
        } catch (Exception e) {
            throw new IOException("Unable to resolve media");
        }
    }

    boolean scrobble(JSONObject config, String id) {
        HttpURLConnection c = null;
        try {
            c = request(config.getString("serverUrl") + "/rest/scrobble",
                    "application/x-www-form-urlencoded", form(config,id).getBytes(StandardCharsets.UTF_8));
            JSONObject response = new JSONObject(read(c.getInputStream(), 1024 * 1024))
                    .getJSONObject("subsonic-response");
            return "ok".equals(response.optString("status"));
        } catch (Exception ignored) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
