package com.ianbaron.zene;

import android.app.Application;
import androidx.media3.cast.Cast;
import androidx.media3.common.util.UnstableApi;

@UnstableApi
public final class ZeneApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Cast.getSingletonInstance(this).initialize();
    }
}
