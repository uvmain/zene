package com.ianbaron.zene;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@UnstableApi
@RunWith(AndroidJUnit4.class)
public class QueuePlaybackTest {
    private static final class FakeCast {
        boolean playWhenReady;
        boolean loadAutoplay;
        boolean loaded;
        boolean cleared;
        int index = -1;
        int playbackType = DeviceInfo.PLAYBACK_TYPE_REMOTE;

        Player player() {
            return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[] { Player.class }, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getDeviceInfo": return new DeviceInfo.Builder(playbackType).build();
                            case "pause": playWhenReady = false; break;
                            case "play": playWhenReady = true; break;
                            case "setPlayWhenReady": playWhenReady = (boolean) args[0]; break;
                            case "setMediaItems":
                                loadAutoplay = playWhenReady;
                                loaded = true;
                                index = (int) args[1];
                                break;
                            case "clearMediaItems": cleared = true; break;
                        }
                        return null;
                    });
        }
    }

    @Test public void castQueueAutoplaysWhenRequested() {
        FakeCast cast = new FakeCast();
        List<MediaItem> tracks = List.of(MediaItem.fromUri("https://example.test/a"),
                MediaItem.fromUri("https://example.test/b"));
        QueuePlayback.setQueue(cast.player(), tracks, 1, Player.REPEAT_MODE_ALL, false, true);
        assertTrue(cast.loaded);
        assertTrue(cast.loadAutoplay);
        assertEquals(1, cast.index);
    }

    @Test public void castQueueCanLoadPausedAndClear() {
        FakeCast cast = new FakeCast();
        QueuePlayback.setQueue(cast.player(), List.of(MediaItem.fromUri("https://example.test/a")),
                0, Player.REPEAT_MODE_OFF, false, false);
        assertTrue(cast.loaded);
        assertFalse(cast.loadAutoplay);
        cast.loaded = false;
        QueuePlayback.setQueue(cast.player(), Collections.emptyList(), 0, Player.REPEAT_MODE_OFF, false, true);
        assertTrue(cast.cleared);
        assertFalse(cast.loaded);
        assertFalse(cast.playWhenReady);
    }

    @Test public void localQueueStillStartsAfterLoading() {
        FakeCast local = new FakeCast();
        local.playbackType = DeviceInfo.PLAYBACK_TYPE_LOCAL;
        QueuePlayback.setQueue(local.player(), List.of(MediaItem.fromUri("https://example.test/a")),
                0, Player.REPEAT_MODE_OFF, false, true);
        assertTrue(local.loaded);
        assertFalse(local.loadAutoplay);
        assertTrue(local.playWhenReady);
    }
}
