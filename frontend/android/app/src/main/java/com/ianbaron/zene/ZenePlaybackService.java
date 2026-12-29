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
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaLibraryService.MediaLibrarySession;
import androidx.media3.session.MediaLibraryService.LibraryParams;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class ZenePlaybackService extends MediaLibraryService {
    static final String CLEAR_COMMAND = "com.ianbaron.zene.CLEAR_SESSION";
    static final String RANDOM_COMMAND = "com.ianbaron.zene.PLAY_RANDOM";
    private Player player;
    private MediaLibrarySession session;
    private NativeStore store;
    private NativeBackend backend;
    private NativeCarCatalog catalog;
    private final ExecutorService catalogExecutor = Executors.newFixedThreadPool(2);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int catalogGeneration;
    private int queueRequest;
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
        catalog = new NativeCarCatalog(store);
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
        session = new MediaLibrarySession.Builder(this, player, new MediaLibrarySession.Callback() {
            @Override public MediaSession.ConnectionResult onConnect(MediaSession session, MediaSession.ControllerInfo controller) {
                if (!isAllowedController(controller))
                    return MediaSession.ConnectionResult.reject();
                MediaSession.ConnectionResult.AcceptedResultBuilder result =
                        new MediaSession.ConnectionResult.AcceptedResultBuilder(session);
                androidx.media3.session.SessionCommands.Builder sessionCommands =
                        MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                                .add(new SessionCommand(RANDOM_COMMAND, Bundle.EMPTY));
                if (!isOwnController(controller)) {
                    Player.Commands commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build();
                    result.setAvailablePlayerCommands(commands);
                } else {
                    sessionCommands.add(new SessionCommand(CLEAR_COMMAND, Bundle.EMPTY));
                }
                return result.setAvailableSessionCommands(sessionCommands.build()).build();
            }
            @Override public ListenableFuture<SessionResult> onCustomCommand(MediaSession session,
                    MediaSession.ControllerInfo controller, SessionCommand command, Bundle args) {
                if (RANDOM_COMMAND.equals(command.customAction)) return playRandom(session, controller);
                if (!isOwnController(controller) || !CLEAR_COMMAND.equals(command.customAction))
                    return Futures.immediateFuture(new SessionResult(SessionError.ERROR_PERMISSION_DENIED));
                catalogGeneration++;
                player.stop();
                player.clearMediaItems();
                Cast.getSingletonInstance(getApplicationContext()).endCurrentSession(true);
                return Futures.immediateFuture(new SessionResult(store.clearSession(args.getBoolean("clearConfig"))
                        ? SessionResult.RESULT_SUCCESS : SessionError.ERROR_UNKNOWN));
            }
            @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                    MediaSession session, MediaSession.ControllerInfo controller) {
                ArrayList<MediaItem> items = new ArrayList<>();
                for (int i = 0; i < player.getMediaItemCount(); i++) items.add(player.getMediaItemAt(i));
                if (items.isEmpty()) return Futures.immediateFailedFuture(new IllegalStateException("No saved queue"));
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        items, player.getCurrentMediaItemIndex(), player.getCurrentPosition()));
            }

            @Override public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(
                    MediaLibrarySession session, MediaSession.ControllerInfo browser, @Nullable LibraryParams params) {
                MediaItem root = new MediaItem.Builder().setMediaId(NativeCarCatalog.ROOT_ID)
                        .setMediaMetadata(new MediaMetadata.Builder().setTitle(getString(R.string.car_library))
                                .setIsBrowsable(true).setIsPlayable(false).build()).build();
                return Futures.immediateFuture(LibraryResult.ofItem(root, params));
            }

            @Override public ListenableFuture<LibraryResult<MediaItem>> onGetItem(
                    MediaLibrarySession session, MediaSession.ControllerInfo browser, String mediaId) {
                if (NativeCarCatalog.ROOT_ID.equals(mediaId))
                    return onGetLibraryRoot(session, browser, null);
                return libraryRequest(() -> LibraryResult.ofItem(catalog.getItem(mediaId), null));
            }

            @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
                    MediaLibrarySession session, MediaSession.ControllerInfo browser, String parentId,
                    int page, int pageSize, @Nullable LibraryParams params) {
                return libraryRequest(() -> LibraryResult.ofItemList(catalog.browse(parentId), params));
            }

            @Override public ListenableFuture<LibraryResult<Void>> onSearch(
                    MediaLibrarySession session, MediaSession.ControllerInfo browser, String query,
                    @Nullable LibraryParams params) {
                ListenableFuture<LibraryResult<Void>> result = Futures.transform(
                        catalogRequest(() -> catalog.search(query).size()), count -> {
                            session.notifySearchResultChanged(browser, query, count, params);
                            return LibraryResult.ofVoid(params);
                        }, MoreExecutors.directExecutor());
                return Futures.catching(result, Exception.class,
                        error -> LibraryResult.ofError(catalogError(error)), MoreExecutors.directExecutor());
            }

            @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetSearchResult(
                    MediaLibrarySession session, MediaSession.ControllerInfo browser, String query,
                    int page, int pageSize, @Nullable LibraryParams params) {
                return libraryRequest(() -> LibraryResult.ofItemList(catalog.search(query), params));
            }

            @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
                    MediaSession session, MediaSession.ControllerInfo controller, List<MediaItem> mediaItems,
                    int startIndex, long startPositionMs) {
                queueRequest++;
                if (isOwnController(controller) && (mediaItems.size() != 1
                        || mediaItems.get(0).requestMetadata.searchQuery == null))
                    return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                            mediaItems, startIndex, startPositionMs));
                for (MediaItem item : mediaItems) {
                    if (item.localConfiguration != null || item.requestMetadata.mediaUri != null)
                        return Futures.immediateFailedFuture(new IllegalArgumentException("Invalid media request"));
                }
                if (DownloadCoordinator.INSTANCE.version() < 0)
                    return Futures.immediateFailedFuture(new IllegalStateException("Account changed"));
                if (mediaItems.size() == 1 && mediaItems.get(0).requestMetadata.searchQuery != null
                        && mediaItems.get(0).requestMetadata.searchQuery.trim().isEmpty()
                        && (mediaItems.get(0).requestMetadata.extras == null
                            || !mediaItems.get(0).requestMetadata.extras.containsKey(
                                    android.provider.MediaStore.EXTRA_MEDIA_FOCUS))
                        && player.getMediaItemCount() > 0) {
                    ArrayList<MediaItem> current = new ArrayList<>();
                    for (int i = 0; i < player.getMediaItemCount(); i++) current.add(player.getMediaItemAt(i));
                    return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                            current, player.getCurrentMediaItemIndex(), player.getCurrentPosition()));
                }
                return Futures.catchingAsync(catalogRequest(() -> catalog.resolve(mediaItems)), Exception.class,
                        error -> {
                            session.sendError(controller, catalogError(error));
                            return Futures.immediateFailedFuture(error);
                        }, MoreExecutors.directExecutor());
            }
        }).setMediaButtonPreferences(ImmutableList.of(new CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(R.drawable.ic_play_random)
                .setDisplayName(getString(R.string.car_play_random))
                .setSessionCommand(new SessionCommand(RANDOM_COMMAND, Bundle.EMPTY))
                .build())).build();
        handler.postDelayed(tick, 1000);
    }

    private ListenableFuture<SessionResult> playRandom(MediaSession mediaSession,
            MediaSession.ControllerInfo controller) {
        int request = ++queueRequest;
        ListenableFuture<SessionResult> result = Futures.transform(catalogRequest(catalog::random), queue -> {
            // A newer selection wins over a slow response.
            if (request != queueRequest) return new SessionResult(SessionResult.RESULT_INFO_SKIPPED);
            QueuePlayback.setQueue(player, queue.mediaItems, queue.startIndex,
                    player.getRepeatMode(), player.getShuffleModeEnabled(), true);
            // Start at the beginning of the shuffle order so that no track is left behind.
            if (player.getShuffleModeEnabled())
                player.seekToDefaultPosition(player.getCurrentTimeline().getFirstWindowIndex(true));
            return new SessionResult(SessionResult.RESULT_SUCCESS);
        }, MoreExecutors.directExecutor());
        return Futures.catching(result, Exception.class, error -> {
            SessionError sessionError = catalogError(error);
            mediaSession.sendError(controller, sessionError);
            return new SessionResult(sessionError);
        }, MoreExecutors.directExecutor());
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

    private boolean isOwnController(MediaSession.ControllerInfo controller) {
        return controller.getUid() == android.os.Process.myUid()
                && getPackageName().equals(controller.getPackageName());
    }

    private boolean isAllowedController(MediaSession.ControllerInfo controller) {
        if (controller.isTrusted() || isOwnController(controller)) return true;
        String name = controller.getPackageName();
        if (!"com.google.android.projection.gearhead".equals(name)
                && !"com.google.android.googlequicksearchbox".equals(name)) return false;
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            int uid = pm.getPackageUid(name, 0);
            int googleUid = pm.getPackageUid("com.google.android.gms", 0);
            return uid == controller.getUid()
                    && pm.checkSignatures(uid, googleUid) == android.content.pm.PackageManager.SIGNATURE_MATCH;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private <T> ListenableFuture<T> catalogRequest(Callable<T> operation) {
        SettableFuture<T> future = SettableFuture.create();
        int generation = catalogGeneration;
        long accountVersion = DownloadCoordinator.INSTANCE.version();
        if (accountVersion < 0)
            return Futures.immediateFailedFuture(new IllegalStateException("Account changed"));
        catalogExecutor.execute(() -> {
            T value = null;
            Exception failure = null;
            try { value = operation.call(); }
            catch (Exception e) { failure = e; }
            T result = value;
            Exception error = failure;
            handler.post(() -> {
                if (generation != catalogGeneration || !DownloadCoordinator.INSTANCE.isCurrent(accountVersion))
                    future.setException(new IllegalStateException("Account changed"));
                else if (error != null) future.setException(error);
                else future.set(result);
            });
        });
        return future;
    }

    private <T> ListenableFuture<LibraryResult<T>> libraryRequest(Callable<LibraryResult<T>> operation) {
        return Futures.catching(catalogRequest(operation), Exception.class,
                error -> LibraryResult.ofError(catalogError(error)), MoreExecutors.directExecutor());
    }

    private SessionError catalogError(Throwable error) {
        String message = error.getMessage() == null ? "" : error.getMessage();
        if (message.startsWith("Sign in to browse"))
            return new SessionError(SessionError.ERROR_SESSION_SETUP_REQUIRED, getString(R.string.car_setup_required));
        if (message.contains("(code 40)") || message.contains("(code 44)") || message.contains("HTTP 401"))
            return new SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, getString(R.string.car_sign_in_again));
        if (message.startsWith("No matching") || message.startsWith("No playable"))
            return new SessionError(SessionError.ERROR_BAD_VALUE, getString(R.string.car_no_results));
        if (message.startsWith("Account changed"))
            return new SessionError(SessionError.ERROR_INVALID_STATE, getString(R.string.car_account_changed));
        if (message.startsWith("Track list changed"))
            return new SessionError(SessionError.ERROR_INVALID_STATE, getString(R.string.car_list_changed));
        if (message.startsWith("Invalid") || message.startsWith("Unsupported") || message.startsWith("Select one"))
            return new SessionError(SessionError.ERROR_BAD_VALUE, getString(R.string.car_invalid_request));
        return new SessionError(SessionError.ERROR_IO, getString(R.string.car_server_unavailable));
    }

    @Nullable @Override public MediaLibrarySession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        // Media3 uses an anonymous placeholder for the legacy browser binder; onConnect checks the real caller.
        boolean legacyBinder = controllerInfo.getUid() == -1
                && MediaSession.ControllerInfo.LEGACY_CONTROLLER_PACKAGE_NAME.equals(controllerInfo.getPackageName());
        return legacyBinder || isAllowedController(controllerInfo) ? session : null;
    }

    @Override public void onDestroy() {
        catalogGeneration++;
        catalogExecutor.shutdownNow();
        handler.removeCallbacksAndMessages(null);
        persist();
        if (session != null) session.release();
        if (player != null) player.release();
        player = null;
        super.onDestroy();
    }
}
