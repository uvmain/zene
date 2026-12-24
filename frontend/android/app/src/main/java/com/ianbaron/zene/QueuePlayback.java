package com.ianbaron.zene;

import androidx.media3.common.MediaItem;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import java.util.List;

@UnstableApi
final class QueuePlayback {
    static void setQueue(Player player, List<MediaItem> items, int index, int repeat,
            boolean shuffle, boolean autoPlay) {
        player.pause();
        player.stop();
        player.setRepeatMode(repeat);
        player.setShuffleModeEnabled(shuffle);
        if (items.isEmpty()) player.clearMediaItems();
        else {
            boolean remote = player.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE;
            // Cast includes the current playWhenReady value in its asynchronous load request.
            if (remote) player.setPlayWhenReady(autoPlay);
            player.setMediaItems(items, index, 0);
            player.prepare();
            if (autoPlay && !remote) player.play();
        }
    }

    private QueuePlayback() {}
}
