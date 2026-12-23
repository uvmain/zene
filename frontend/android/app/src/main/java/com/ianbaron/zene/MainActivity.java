package com.ianbaron.zene;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(ZenePlayerPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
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
}
