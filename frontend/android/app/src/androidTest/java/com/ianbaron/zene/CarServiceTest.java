package com.ianbaron.zene;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class CarServiceTest {
    @Test public void legacyBrowserConnectsToLibraryRoot() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<MediaBrowser> browser = new AtomicReference<>();
        AtomicReference<String> root = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            MediaBrowser value = new MediaBrowser(context,
                    new ComponentName(context, ZenePlaybackService.class),
                    new MediaBrowser.ConnectionCallback() {
                        @Override public void onConnected() {
                            root.set(browser.get().getRoot());
                            connected.countDown();
                        }
                        @Override public void onConnectionFailed() { connected.countDown(); }
                    }, null);
            browser.set(value);
            value.connect();
        });
        try {
            assertTrue("Browser connection timed out", connected.await(15, TimeUnit.SECONDS));
            assertEquals(NativeCarCatalog.ROOT_ID, root.get());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> browser.get().disconnect());
        }
    }

    @Test public void carControllersSeePlayRandomButton() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<MediaBrowser> browser = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            browser.set(new MediaBrowser(context, new ComponentName(context, ZenePlaybackService.class),
                    new MediaBrowser.ConnectionCallback() {
                        @Override public void onConnected() { connected.countDown(); }
                    }, null));
            browser.get().connect();
        });
        try {
            assertTrue("Browser connection timed out", connected.await(15, TimeUnit.SECONDS));
            MediaController controller = new MediaController(context, browser.get().getSessionToken());
            long deadline = System.currentTimeMillis() + 15000;
            boolean found = false;
            while (!found && System.currentTimeMillis() < deadline) {
                PlaybackState state = controller.getPlaybackState();
                if (state != null) for (PlaybackState.CustomAction action : state.getCustomActions())
                    found |= ZenePlaybackService.RANDOM_COMMAND.equals(action.getAction());
                if (!found) Thread.sleep(50);
            }
            assertTrue("Play random action missing", found);
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> browser.get().disconnect());
        }
    }

    @Test public void voiceSearchKeepsTheServiceBoundWhileResolving() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeFalse(context.getSharedPreferences("zene_player", Context.MODE_PRIVATE).contains("config"));
        java.lang.reflect.Field field = VoiceSearchDispatcher.class.getDeclaredField("browser");
        java.lang.reflect.Method release = VoiceSearchDispatcher.class.getDeclaredMethod("release");
        field.setAccessible(true);
        release.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(
            () -> VoiceSearchDispatcher.play(context, "test", Bundle.EMPTY));
        try {
        long deadline = System.currentTimeMillis() + 15000;
        boolean connected = false;
        while (System.currentTimeMillis() < deadline) {
            AtomicReference<Boolean> state = new AtomicReference<>(false);
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    try {
                        MediaBrowser browser = (MediaBrowser) field.get(null);
                    state.set(browser != null && browser.isConnected());
                    } catch (IllegalAccessException e) {
                        throw new AssertionError(e);
                    }
                });
            if (state.get()) { connected = true; break; }
            Thread.sleep(50);
        }
        assertTrue("Voice browser connection timed out", connected);
        Thread.sleep(300);
        AtomicReference<Boolean> stillConnected = new AtomicReference<>(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                MediaBrowser browser = (MediaBrowser) field.get(null);
                stillConnected.set(browser != null && browser.isConnected());
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
        assertTrue("Voice search disconnected before resolving", stillConnected.get());
        } finally {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { release.invoke(null); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        }
    }
}
