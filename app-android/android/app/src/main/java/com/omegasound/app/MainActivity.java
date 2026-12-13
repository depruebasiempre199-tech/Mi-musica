package com.omegasound.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.EdgeToEdge;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(OmegaPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        UpdateWorker.schedule(this);
        // Botón atrás: primero cierra pantallas dentro de la app; si ya no hay nada, manda la app al fondo
        // (no la cierra, así la música sigue sonando)
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                final WebView w = getBridge() == null ? null : getBridge().getWebView();
                if (w != null && w.canGoBack()) {
                    w.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });
        // Android 13+: permiso para mostrar los controles de música en la barra y la pantalla de bloqueo
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    public void onDestroy() {
        // Si se cierra la app, se quitan también los controles de música
        try { stopService(new Intent(this, MediaService.class)); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
