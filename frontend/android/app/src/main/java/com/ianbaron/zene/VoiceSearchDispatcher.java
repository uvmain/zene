package com.ianbaron.zene;

import android.content.ComponentName;
import android.content.Context;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;

final class VoiceSearchDispatcher {
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static MediaBrowser browser;
    private static Runnable timeout;

    @OptIn(markerClass = UnstableApi.class)
    static void play(Context context, String query, Bundle extras) {
        release();
        MediaBrowser[] reference = new MediaBrowser[1];
        MediaBrowser next = new MediaBrowser(context.getApplicationContext(),
                new ComponentName(context, ZenePlaybackService.class), new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        if (browser != reference[0]) return;
                        try {
                            new MediaController(context, browser.getSessionToken())
                                    .getTransportControls().playFromSearch(query, extras);
                        } catch (RuntimeException e) {
                            release();
                        }
                    }

                    @Override public void onConnectionFailed() {
                        if (browser == reference[0]) release();
                    }
                }, null);
        reference[0] = next;
        browser = next;
        // Keep the service bound while an asynchronous search resolves and playback starts.
        timeout = VoiceSearchDispatcher::release;
        HANDLER.postDelayed(timeout, 180000);
        next.connect();
    }

    private static void release() {
        if (timeout != null) HANDLER.removeCallbacks(timeout);
        timeout = null;
        if (browser != null) browser.disconnect();
        browser = null;
    }

    private VoiceSearchDispatcher() {}
}
