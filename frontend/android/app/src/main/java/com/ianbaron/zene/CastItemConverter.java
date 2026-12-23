package com.ianbaron.zene;

import android.net.Uri;
import android.os.Bundle;
import androidx.media3.cast.DefaultMediaItemConverter;
import androidx.media3.cast.MediaItemConverter;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaQueueItem;
import org.json.JSONObject;

@UnstableApi
final class CastItemConverter implements MediaItemConverter {
    private final NativeStore store;
    private final DefaultMediaItemConverter delegate = new DefaultMediaItemConverter();

    CastItemConverter(NativeStore store) {
        this.store = store;
    }

    @Override public MediaQueueItem toMediaQueueItem(MediaItem item) {
        try {
            JSONObject config = store.config();
            Bundle extras = item.mediaMetadata.extras;
            JSONObject data = new JSONObject(extras.getString("item"));
            Uri.Builder uri = Uri.parse(config.getString("serverUrl") + "/rest/stream.view").buildUpon()
                    .appendQueryParameter("apiKey", config.getString("apiKey"))
                    .appendQueryParameter("c", "zene-android")
                    .appendQueryParameter("v", "1.16.0")
                    .appendQueryParameter("id", data.getString("id"));
            String mimeType = "audio/mpeg";
            if ("podcast".equals(data.getString("type"))) {
                uri.appendQueryParameter("format", "raw");
                JSONObject episode = new JSONObject(data.optString("data", "{}")).optJSONObject("podcastEpisode");
                if (episode != null && !episode.optString("contentType").isEmpty())
                    mimeType = episode.optString("contentType");
            } else {
                uri.appendQueryParameter("format", "mp3");
                long bitrate = config.optLong("transcodeStreamQuality", 256);
                uri.appendQueryParameter("maxBitRate", Long.toString(bitrate > 0 ? bitrate : 256));
            }
            MediaQueueItem remote = delegate.toMediaQueueItem(
                    item.buildUpon().setUri(uri.build()).setMimeType(mimeType).build());
            MediaInfo info = remote.getMedia();
            JSONObject custom = info.getCustomData();
            custom.put("zeneItem", data);
            MediaInfo.Builder builder = new MediaInfo.Builder(info.getContentId())
                    .setContentUrl(info.getContentUrl()).setContentType(info.getContentType())
                    .setMetadata(info.getMetadata()).setCustomData(custom)
                    .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED);
            double duration = data.optDouble("duration", 0);
            if (Double.isFinite(duration) && duration > 0 && duration < Long.MAX_VALUE / 1000.0)
                builder.setStreamDuration((long) (duration * 1000));
            return new MediaQueueItem.Builder(builder.build()).build();
        } catch (Exception e) {
            throw new IllegalStateException("Unable to prepare media for Chromecast", e);
        }
    }

    @Override public MediaItem toMediaItem(MediaQueueItem item) {
        try {
            JSONObject custom = item.getMedia().getCustomData();
            if (custom != null && custom.has("zeneItem"))
                return ZenePlaybackService.item(custom.getJSONObject("zeneItem"));
        } catch (Exception ignored) { }
        MediaItem converted = delegate.toMediaItem(item);
        Bundle extras = converted.mediaMetadata.extras;
        if (extras != null) {
            try { return ZenePlaybackService.item(new JSONObject(extras.getString("item"))); }
            catch (Exception ignored) { }
        }
        return converted;
    }
}
