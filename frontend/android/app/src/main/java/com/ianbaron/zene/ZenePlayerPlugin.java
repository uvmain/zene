package com.ianbaron.zene;

import android.content.ComponentName;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.common.util.concurrent.ListenableFuture;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;

@UnstableApi
@CapacitorPlugin(name = "ZenePlayer")
public final class ZenePlayerPlugin extends Plugin {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DownloadCoordinator downloads = DownloadCoordinator.INSTANCE;
    private NativeStore store;
    private MediaController controller;
    private ListenableFuture<MediaController> pending;
    private String error;
    private JSONArray cachedItems;
    private boolean visualizerRequested;
    private boolean activityResumed = true;
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            if (controller != null && controller.isPlaying()) emit();
            main.postDelayed(this, 1000);
        }
    };

    @Override public void load() {
        store = new NativeStore(getContext());
        main.postDelayed(progress, 1000);
    }

    private interface Action { void run(MediaController player) throws Exception; }
    private void connected(PluginCall call, Action action) {
        main.post(() -> {
            if (controller != null && controller.isConnected()) {
                execute(call, action, controller);
                return;
            }
            if (controller != null) {
                if (pending != null) MediaController.releaseFuture(pending);
                controller = null;
                pending = null;
            }
            if (pending == null) {
                SessionToken token = new SessionToken(getContext(),
                        new ComponentName(getContext(), ZenePlaybackService.class));
                pending = new MediaController.Builder(getContext(), token).buildAsync();
            }
            ListenableFuture<MediaController> future = pending;
            future.addListener(() -> {
                try {
                    MediaController value = future.get();
                    if (controller != value) {
                        controller = value;
                        cachedItems = null;
                        controller.addListener(new Player.Listener() {
                            @Override public void onPlayerError(PlaybackException e) {
                                error = "Playback failed (" + e.getErrorCodeName() + ")";
                            }
                            @Override public void onEvents(Player player, Player.Events events) {
                                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) cachedItems = null;
                                emit();
                            }
                        });
                    }
                    execute(call, action, value);
                } catch (Exception e) {
                    pending = null;
                    call.reject("Unable to connect to playback service");
                }
            }, ContextCompat.getMainExecutor(getContext()));
        });
    }

    private void execute(PluginCall call, Action action, MediaController player) {
        try { action.run(player); }
        catch (Exception e) { call.reject("Invalid request or player unavailable"); }
    }

    private interface Completion { void run() throws Exception; }
    private void clearPlayer(PluginCall call, MediaController player, boolean clearConfig,
            Completion completion, Runnable failure) {
        Bundle args = new Bundle();
        args.putBoolean("clearConfig", clearConfig);
        final ListenableFuture<SessionResult> result;
        try {
            result = player.sendCustomCommand(
                    new SessionCommand(ZenePlaybackService.CLEAR_COMMAND, Bundle.EMPTY), args);
        } catch (Exception e) {
            failure.run();
            call.reject("Unable to clear playback session");
            return;
        }
        result.addListener(() -> {
            try {
                if (result.get().resultCode != SessionResult.RESULT_SUCCESS) throw new IllegalStateException();
                completion.run();
            } catch (Exception e) {
                failure.run();
                call.reject("Unable to clear playback session");
            }
        }, ContextCompat.getMainExecutor(getContext()));
    }

    private void changeSession(PluginCall call, MediaController player, JSONObject newConfig) {
        if (!downloads.beginChange()) {
            call.reject("A session change is already in progress");
            return;
        }
        Runnable failure = downloads::endChange;
        clearPlayer(call, player, false, () -> downloads.execute(() -> {
            try {
                main.post(() -> {
                    if (newConfig == null) {
                        clearPlayer(call, player, true, () -> {
                            downloads.endChange();
                            error = null;
                            call.resolve();
                        }, failure);
                    } else {
                        try {
                            store.saveConfig(newConfig);
                            ScrobbleWorker.schedulePending(getContext(), store);
                            downloads.endChange();
                            error = null;
                            call.resolve();
                        } catch (Exception e) {
                            downloads.endChange();
                            call.reject("Unable to update playback session");
                        }
                    }
                });
            } catch (Exception e) {
                main.post(() -> {
                    downloads.endChange();
                    call.reject("Unable to update playback session");
                });
            }
        }), failure);
    }

    private JSObject state() {
        JSObject result = new JSObject();
        if (cachedItems == null) {
            cachedItems = new JSONArray();
            if (controller != null) {
                for (int i = 0; i < controller.getMediaItemCount(); i++) {
                    Bundle extras = controller.getMediaItemAt(i).mediaMetadata.extras;
                    try { if (extras != null) cachedItems.put(new JSONObject(extras.getString("item", "{}"))); }
                    catch (Exception ignored) { }
                }
            }
        }
        JSONArray items = cachedItems;
        result.put("items", items);
        result.put("index", controller == null || items.length() == 0 ? -1 : controller.getCurrentMediaItemIndex());
        result.put("position", controller == null ? 0 : controller.getCurrentPosition() / 1000.0);
        result.put("playing", controller != null && controller.isPlaying());
        result.put("shuffle", controller != null && controller.getShuffleModeEnabled());
        result.put("repeat", controller == null ? "off" : repeatString(controller.getRepeatMode()));
        boolean casting = controller != null
                && controller.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE;
        result.put("casting", casting);
        if (casting) {
            DeviceInfo info = controller.getDeviceInfo();
            if (info.maxVolume > info.minVolume) {
                result.put("castVolume", controller.isDeviceMuted() ? 0
                        : (double) (controller.getDeviceVolume() - info.minVolume)
                                / (info.maxVolume - info.minVolume));
            }
        }
        if (error != null) result.put("error", error);
        return result;
    }

    private void emit() {
        if (controller == null) return;
        boolean includeItems = cachedItems == null;
        JSObject current = state();
        if (!includeItems) current.remove("items");
        notifyListeners("state", current);
    }
    private static String repeatString(int mode) {
        return mode == Player.REPEAT_MODE_ONE ? "1" : mode == Player.REPEAT_MODE_ALL ? "all" : "off";
    }
    private static int repeatMode(String repeat) {
        if ("1".equals(repeat)) return Player.REPEAT_MODE_ONE;
        if ("all".equals(repeat)) return Player.REPEAT_MODE_ALL;
        if ("off".equals(repeat)) return Player.REPEAT_MODE_OFF;
        throw new IllegalArgumentException();
    }

    @PluginMethod public void configure(PluginCall call) {
        connected(call, p -> {
            String url = call.getString("serverUrl", "").trim();
            Uri uri = Uri.parse(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || call.getString("apiKey", "").isEmpty()) {
                call.reject("A valid HTTPS server URL and API key are required");
                return;
            }
            while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
            JSONObject config = new JSONObject().put("serverUrl", url).put("apiKey", call.getString("apiKey"))
                    .put("directPlayMaxQuality", call.getData().opt("directPlayMaxQuality"))
                    .put("transcodeStreamQuality", call.getData().opt("transcodeStreamQuality"))
                    .put("luckyDipCount", call.getData().opt("luckyDipCount"));
            if (downloads.version() < 0) {
                call.reject("A session change is already in progress");
                return;
            }
            JSONObject oldConfig = null;
            try { oldConfig = store.config(); }
            catch (Exception e) {
                if (store.prefs.contains("config")) throw e;
            }
            boolean changed = oldConfig == null || !store.account(oldConfig).equals(store.account(config));
            if (changed) {
                changeSession(call, p, config);
            } else {
                store.saveConfig(config);
                ScrobbleWorker.schedulePending(getContext(), store);
                call.resolve();
            }
        });
    }

    @PluginMethod public void setQueue(PluginCall call) {
        connected(call, p -> {
            store.config();
            JSONArray input = call.getArray("items");
            if (input == null) throw new IllegalArgumentException();
            ArrayList<MediaItem> items = new ArrayList<>();
            for (int i = 0; i < input.length(); i++) {
                JSONObject item = input.getJSONObject(i);
                if (!(item.opt("data") instanceof String) || !item.has("duration")) throw new IllegalArgumentException();
                items.add(ZenePlaybackService.item(item));
            }
            int index = call.getInt("index", 0);
            if (!items.isEmpty() && (index < 0 || index >= items.size())) throw new IllegalArgumentException();
            int repeat = repeatMode(call.getString("repeat", "off"));
            QueuePlayback.setQueue(p, items, index, repeat,
                    call.getBoolean("shuffle", false), call.getBoolean("autoPlay", false));
            error = null;
            call.resolve();
        });
    }

    @PluginMethod public void play(PluginCall call) { connected(call, p -> {
        if (p.getPlaybackState() == Player.STATE_IDLE) p.prepare();
        error = null; p.play(); call.resolve();
    }); }
    @PluginMethod public void pause(PluginCall call) { connected(call, p -> { p.pause(); call.resolve(); }); }
    @PluginMethod public void stop(PluginCall call) { connected(call, p -> { p.stop(); call.resolve(); }); }
    @PluginMethod public void next(PluginCall call) { connected(call, p -> { p.seekToNextMediaItem(); call.resolve(); }); }
    @PluginMethod public void previous(PluginCall call) { connected(call, p -> { p.seekToPrevious(); call.resolve(); }); }
    @PluginMethod public void seek(PluginCall call) { connected(call, p -> {
        double seconds = call.getData().optDouble("seconds", Double.NaN);
        if (!Double.isFinite(seconds) || seconds < 0 || seconds > Long.MAX_VALUE / 1000.0) throw new IllegalArgumentException();
        p.seekTo((long) (seconds * 1000)); call.resolve();
    }); }
    @PluginMethod public void setRepeat(PluginCall call) { connected(call, p -> {
        p.setRepeatMode(repeatMode(call.getString("repeat", ""))); call.resolve();
    }); }
    @PluginMethod public void setShuffle(PluginCall call) { connected(call, p -> {
        p.setShuffleModeEnabled(call.getBoolean("shuffle", false)); call.resolve();
    }); }
    @PluginMethod public void setVolume(PluginCall call) { connected(call, p -> {
        double volume = call.getData().optDouble("volume", Double.NaN);
        if (!Double.isFinite(volume) || volume < 0 || volume > 1) throw new IllegalArgumentException();
        if (p.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
            if (call.getBoolean("localOnly", false)) { call.resolve(); return; }
            DeviceInfo info = p.getDeviceInfo();
            p.setDeviceVolume(info.minVolume + (int) Math.round(volume * (info.maxVolume - info.minVolume)), 0);
            p.setDeviceMuted(volume == 0, 0);
        } else {
            p.setVolume((float) volume);
        }
        call.resolve();
    }); }
    @PluginMethod public void showCastPicker(PluginCall call) {
        main.post(() -> {
            if (!(getActivity() instanceof MainActivity)) {
                call.reject("Chromecast is unavailable");
                return;
            }
            ((MainActivity) getActivity()).showCastPicker(success -> {
                if (success) call.resolve();
                else call.reject("Chromecast is unavailable or no devices were found");
            });
        });
    }
    @PluginMethod public void setVisualizerEnabled(PluginCall call) {
        main.post(() -> {
            visualizerRequested = call.getBoolean("enabled", false);
            VisualizerAudioBuffer.INSTANCE.setEnabled(visualizerRequested && activityResumed);
            call.resolve();
        });
    }
    @PluginMethod public void getVisualizerSamples(PluginCall call) {
        String samples = Base64.encodeToString(VisualizerAudioBuffer.INSTANCE.snapshot(), Base64.NO_WRAP);
        call.resolve(new JSObject().put("samples", samples));
    }
    @PluginMethod public void getState(PluginCall call) { connected(call, p -> call.resolve(state())); }
    @PluginMethod public void clearSession(PluginCall call) { connected(call, p -> {
        changeSession(call, p, null);
    }); }

    private interface DownloadAction { void run(JSONObject config, String id, long version) throws Exception; }
    private void downloadAction(PluginCall call, boolean requireId, DownloadAction action) {
        String id = call.getString("id", "");
        if (requireId && id.isEmpty()) { call.reject("Podcast id is required"); return; }
        final long version = downloads.version();
        if (version < 0) { call.reject("A session change is already in progress"); return; }
        downloads.execute(() -> {
            try {
                if (!downloads.isCurrent(version)) throw new IllegalStateException();
                JSONObject config = store.config();
                action.run(config, id, version);
            }
            catch (Exception e) { call.reject("Podcast operation failed"); }
        });
    }

    @PluginMethod public void downloadPodcast(PluginCall call) {
        downloadAction(call, true, (config, id, version) -> {
            File dest = store.podcast(config, id);
            File partial = new File(dest.getParentFile(), dest.getName() + ".part");
            HttpURLConnection conn = null;
            try {
                byte[] body = NativeBackend.form(config, id).getBytes(StandardCharsets.UTF_8);
                conn = NativeBackend.openRequest(config.getString("serverUrl") + "/rest/download.view",
                        "application/x-www-form-urlencoded", body.length);
                if (!downloads.register(conn, version)) throw new IllegalStateException();
                NativeBackend.sendRequest(conn, body);
                String contentType = conn.getContentType();
                if (contentType != null && (contentType.contains("json") || contentType.contains("xml")))
                    throw new java.io.IOException("Server rejected download");
                try (InputStream input = conn.getInputStream(); FileOutputStream output = new FileOutputStream(partial)) {
                    byte[] buffer = new byte[65536];
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    output.getFD().sync();
                }
                downloads.finishDownload(version, () -> {
                    if (partial.length() == 0 || !partial.renameTo(dest)) throw new java.io.IOException("Storage failed");
                    JSONObject index = store.downloads(config);
                    index.put(id, true);
                    store.saveDownloads(config, index);
                });
                call.resolve();
            } finally {
                downloads.unregister(conn);
                if (conn != null) conn.disconnect();
                if (partial.exists()) partial.delete();
            }
        });
    }
    @PluginMethod public void hasPodcast(PluginCall call) {
        downloadAction(call, true, (config, id, version) -> call.resolve(new JSObject().put("stored",
                store.downloads(config).has(id) && store.podcast(config, id).isFile())));
    }
    @PluginMethod public void deletePodcast(PluginCall call) {
        downloadAction(call, true, (config, id, version) -> {
            File file = store.podcast(config, id);
            if (file.exists() && !file.delete()) throw new java.io.IOException("Storage failed");
            JSONObject index = store.downloads(config);
            index.remove(id);
            store.saveDownloads(config, index);
            call.resolve();
        });
    }
    @PluginMethod public void listPodcasts(PluginCall call) {
        downloadAction(call, false, (config, id, version) -> {
            JSONObject index = store.downloads(config);
            JSONArray ids = new JSONArray();
            Iterator<String> keys = index.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (store.podcast(config, key).isFile()) ids.put(key);
            }
            call.resolve(new JSObject().put("ids", ids));
        });
    }

    @Override protected void handleOnDestroy() {
        VisualizerAudioBuffer.INSTANCE.setEnabled(false);
        main.removeCallbacks(progress);
        if (pending != null) MediaController.releaseFuture(pending);
        controller = null;
        cachedItems = null;
        pending = null;
    }

    @Override protected void handleOnPause() {
        activityResumed = false;
        VisualizerAudioBuffer.INSTANCE.setEnabled(false);
    }

    @Override protected void handleOnResume() {
        activityResumed = true;
        if (visualizerRequested) VisualizerAudioBuffer.INSTANCE.setEnabled(true);
    }
}
