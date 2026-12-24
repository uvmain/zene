package com.ianbaron.zene;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.cast.Cast;
import androidx.media3.cast.CastPlayer;
import androidx.media3.cast.RemoteCastPlayer;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.TeeAudioProcessor;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.mp3.Mp3Extractor;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;

@UnstableApi
public final class ZenePlaybackService extends MediaSessionService {
    static final String CLEAR_COMMAND = "com.ianbaron.zene.CLEAR_SESSION";
    private Player player;
    private MediaSession session;
    private NativeStore store;
    private NativeBackend backend;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean counted;
    private boolean restoring;
    private boolean queueDirty = true;
    private int ticks;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player == null) return;
            if (player.isPlaying()) {
                long duration = player.getDuration();
                MediaItem current = player.getCurrentMediaItem();
                if (duration <= 0 && current != null && current.mediaMetadata.extras != null) {
                    try {
                        JSONObject item = new JSONObject(current.mediaMetadata.extras.getString("item", "{}"));
                        duration = (long) (item.optDouble("duration", 0) * 1000);
                    } catch (Exception ignored) { }
                }
                if (!counted && duration > 0 && player.getCurrentPosition() >= duration / 2) {
                    MediaItem item = current;
                    if (item != null) {
                        String id = item.mediaId;
                        Bundle extras = item.mediaMetadata.extras;
                        if (extras != null) {
                            try {
                                JSONObject data = new JSONObject(new JSONObject(extras.getString("item", "{}")).optString("data", "{}"));
                                id = data.optString("musicBrainzId", id);
                            } catch (Exception ignored) { }
                        }
                        try {
                            String account = store.enqueueScrobble(id);
                            counted = true;
                            persist();
                            ScrobbleWorker.schedule(getApplicationContext(), account);
                        } catch (Exception ignored) { }
                    }
                }
                if (++ticks % 5 == 0) persist();
            }
            handler.postDelayed(this, 1000);
        }
    };

    static MediaItem item(JSONObject json) throws Exception {
        String id = json.getString("id");
        String type = json.getString("type");
        if (id.isEmpty() || !("song".equals(type) || "podcast".equals(type))) throw new IllegalArgumentException("Invalid item");
        Bundle extras = new Bundle();
        extras.putString("item", json.toString());
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .setTitle(json.optString("title")).setArtist(json.optString("artist"))
                .setAlbumTitle(json.optString("album")).setExtras(extras);
        String art = json.optString("artwork");
        if (!art.isEmpty()) {
            android.net.Uri uri = android.net.Uri.parse(art);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null)
                metadata.setArtworkUri(uri.buildUpon().clearQuery().build());
        }
        android.net.Uri uri = new android.net.Uri.Builder().scheme("zene").authority(type)
                .appendQueryParameter("id", id).build();
        return new MediaItem.Builder().setMediaId(id).setUri(uri).setMediaMetadata(metadata.build()).build();
    }

    @Override public void onCreate() {
        super.onCreate();
        store = new NativeStore(this);
        backend = new NativeBackend(store);
        DefaultDataSource.Factory base = new DefaultDataSource.Factory(this, new DefaultHttpDataSource.Factory()
                .setCrossProtocolRedirectsForceOriginal(true));
        ResolvingDataSource.Factory resolver = new ResolvingDataSource.Factory(base, backend::resolve);
        // Live MP3 transcodes have no length or seek table. HTTP 200 responses are replayed and
        // skipped to the requested byte; cached 206 responses can seek directly.
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory()
                .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING_ALWAYS);
        DefaultRenderersFactory renderers = visualizerRenderers(this, VisualizerAudioBuffer.INSTANCE);
        ExoPlayer localPlayer = new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(resolver, extractors))
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build();
        RemoteCastPlayer remotePlayer = new RemoteCastPlayer.Builder(this)
                .setMediaItemConverter(new CastItemConverter(store)).build();
        player = new CastPlayer.Builder(this).setLocalPlayer(localPlayer).setRemotePlayer(remotePlayer).build();
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
                if (!restoring) counted = false;
            }
            @Override public void onEvents(Player p, Player.Events events) {
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueDirty = true;
                if (!restoring) persist();
            }
        });
        restore();
        ScrobbleWorker.schedulePending(getApplicationContext(), store);
        session = new MediaSession.Builder(this, player).setCallback(new MediaSession.Callback() {
            @Override public MediaSession.ConnectionResult onConnect(MediaSession session, MediaSession.ControllerInfo controller) {
                MediaSession.ConnectionResult.AcceptedResultBuilder result =
                        new MediaSession.ConnectionResult.AcceptedResultBuilder(session);
                if (!getPackageName().equals(controller.getPackageName())) {
                    Player.Commands commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).remove(Player.COMMAND_SET_MEDIA_ITEM).build();
                    result.setAvailablePlayerCommands(commands);
                } else {
                    result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                            .add(new SessionCommand(CLEAR_COMMAND, Bundle.EMPTY)).build());
                }
                return result.build();
            }
            @Override public ListenableFuture<SessionResult> onCustomCommand(MediaSession session,
                    MediaSession.ControllerInfo controller, SessionCommand command, Bundle args) {
                if (!getPackageName().equals(controller.getPackageName()) || !CLEAR_COMMAND.equals(command.customAction))
                    return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED));
                player.stop();
                player.clearMediaItems();
                Cast.getSingletonInstance(getApplicationContext()).endCurrentSession(true);
                int result = store.clearSession(args.getBoolean("clearConfig"))
                        ? SessionResult.RESULT_SUCCESS : SessionResult.RESULT_ERROR_UNKNOWN;
                return Futures.immediateFuture(new SessionResult(result));
            }
            @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                    MediaSession session, MediaSession.ControllerInfo controller) {
                ArrayList<MediaItem> items = new ArrayList<>();
                for (int i = 0; i < player.getMediaItemCount(); i++) items.add(player.getMediaItemAt(i));
                if (items.isEmpty()) return Futures.immediateFailedFuture(new IllegalStateException("No saved queue"));
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        items, player.getCurrentMediaItemIndex(), player.getCurrentPosition()));
            }
        }).build();
        handler.postDelayed(tick, 1000);
    }

    static DefaultRenderersFactory visualizerRenderers(android.content.Context context, VisualizerAudioBuffer buffer) {
        return new DefaultRenderersFactory(context) {
            @Override protected AudioSink buildAudioSink(android.content.Context context,
                    boolean enableFloatOutput, boolean enableAudioOutputPlaybackParams) {
                return new DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                        .setAudioProcessors(new AudioProcessor[] { new TeeAudioProcessor(buffer) })
                        .build();
            }
        };
    }

    private void restore() {
        restoring = true;
        try {
            JSONObject state = store.queue();
            JSONArray items = state.optJSONArray("items");
            ArrayList<MediaItem> media = new ArrayList<>();
            if (items != null) for (int i = 0; i < items.length(); i++) media.add(item(items.getJSONObject(i)));
            if (!media.isEmpty()) {
                int index = Math.max(0, Math.min(state.optInt("index"), media.size() - 1));
                player.setMediaItems(media, index, Math.max(0, state.optLong("position")));
                player.setRepeatMode(state.optInt("repeat"));
                player.setShuffleModeEnabled(state.optBoolean("shuffle"));
                counted = state.optBoolean("counted");
                player.prepare();
            }
        } catch (Exception ignored) { }
        restoring = false;
    }

    private void persist() {
        if (player == null) return;
        try {
            JSONArray items = null;
            if (queueDirty) {
                items = new JSONArray();
                for (int i = 0; i < player.getMediaItemCount(); i++) {
                    Bundle extras = player.getMediaItemAt(i).mediaMetadata.extras;
                    if (extras != null) items.put(new JSONObject(extras.getString("item", "{}")));
                }
            }
            JSONObject state = new JSONObject()
                    .put("index", player.getCurrentMediaItemIndex()).put("position", player.getCurrentPosition())
                    .put("repeat", player.getRepeatMode()).put("shuffle", player.getShuffleModeEnabled()).put("counted", counted);
            store.saveQueue(state, items);
            queueDirty = false;
        } catch (Exception ignored) { }
    }

    @Nullable @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return controllerInfo.isTrusted() || getPackageName().equals(controllerInfo.getPackageName()) ? session : null;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        persist();
        if (session != null) session.release();
        if (player != null) player.release();
        player = null;
        super.onDestroy();
    }
}
