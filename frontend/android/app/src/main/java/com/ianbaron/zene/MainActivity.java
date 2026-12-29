package com.ianbaron.zene;

import android.Manifest;
import android.app.AlertDialog;
import android.app.SearchManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import androidx.media3.cast.MediaRouteButtonFactory;
import androidx.media3.common.util.UnstableApi;
import androidx.mediarouter.app.MediaRouteButton;
import com.getcapacitor.BridgeActivity;
import com.google.common.util.concurrent.ListenableFuture;

@UnstableApi
public class MainActivity extends BridgeActivity {
    private MediaRouteButton routeButton;
    private ListenableFuture<Void> routeButtonSetup;
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(ZenePlayerPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        routeButton = new MediaRouteButton(this);
        routeButton.setAlpha(0f);
        routeButton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addContentView(routeButton, new ViewGroup.LayoutParams(1, 1));
        routeButtonSetup = MediaRouteButtonFactory.setUpMediaRouteButton(this, routeButton);
        if (savedInstanceState == null) handleVoiceSearch(getIntent());
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 37
                && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK)
                        != PackageManager.PERMISSION_GRANTED) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
                new AlertDialog.Builder(this)
                        .setMessage(R.string.local_network_rationale)
                        .setPositiveButton(R.string.local_network_continue,
                                (dialog, which) -> localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            } else {
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
            }
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleVoiceSearch(intent);
    }

    private void handleVoiceSearch(Intent intent) {
        if (intent == null || !MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH.equals(intent.getAction())) return;
        String query = intent.getStringExtra(SearchManager.QUERY);
        String search = query == null ? "" : query;
        Bundle voiceExtras = new Bundle();
        for (String key : new String[] { MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.EXTRA_MEDIA_ARTIST,
                MediaStore.EXTRA_MEDIA_ALBUM }) {
            String value = intent.getStringExtra(key);
            if (value != null && value.length() <= 512) voiceExtras.putString(key, value);
        }
        VoiceSearchDispatcher.play(getApplicationContext(), search, voiceExtras);
    }

    void showCastPicker(PluginCallResult result) {
        routeButtonSetup.addListener(() -> {
            try {
                routeButtonSetup.get();
                if (!routeButton.performClick()) throw new IllegalStateException();
                result.complete(true);
            } catch (Exception e) {
                result.complete(false);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    interface PluginCallResult { void complete(boolean success); }
}
