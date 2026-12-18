package com.omegasound.app;

import android.content.Intent;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Puente entre la página de OmegaSound y Android (YouTube con NewPipe y controles de música). */
@CapacitorPlugin(name = "Omega")
public class OmegaPlugin extends Plugin {
    private static OmegaPlugin inst;
    private final ExecutorService ex = Executors.newFixedThreadPool(3);

    @Override
    public void load() {
        inst = this;
    }

    private static String msg(final Exception e) {
        final String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    @PluginMethod
    public void ytSearch(final PluginCall call) {
        final String q = call.getString("q", "");
        ex.execute(() -> {
            try {
                final JSObject r = new JSObject();
                r.put("items", Yt.search(q));
                call.resolve(r);
            } catch (final Exception e) {
                call.reject(msg(e));
            }
        });
    }

    @PluginMethod
    public void ytTrending(final PluginCall call) {
        ex.execute(() -> {
            try {
                final JSObject r = new JSObject();
                r.put("items", Yt.trending());
                call.resolve(r);
            } catch (final Exception e) {
                call.reject(msg(e));
            }
        });
    }

    @PluginMethod
    public void ytAudio(final PluginCall call) {
        final String id = call.getString("id", "");
        ex.execute(() -> {
            try {
                final JSObject r = new JSObject();
                r.put("path", Yt.audio(getContext(), id));
                call.resolve(r);
            } catch (final Exception e) {
                call.reject(msg(e));
            }
        });
    }

    @PluginMethod
    public void media(final PluginCall call) {
        MediaState.title = call.getString("title", "OmegaSound");
        MediaState.artist = call.getString("artist", "");
        MediaState.image = call.getString("image", "");
        MediaState.playing = Boolean.TRUE.equals(call.getBoolean("playing", false));
        MediaState.live = Boolean.TRUE.equals(call.getBoolean("live", false));
        MediaState.position = call.getDouble("position", 0d);
        MediaState.duration = call.getDouble("duration", 0d);
        MediaState.stamp = System.currentTimeMillis();
        final Intent i = new Intent(getContext(), MediaService.class)
                .setAction(MediaService.ACT_UPDATE);
        try {
            if (MediaService.running) {
                getContext().startService(i);
            } else if (MediaState.playing) {
                ContextCompat.startForegroundService(getContext(), i);
            }
        } catch (final Exception ignored) {
            // Android no dejó mostrar los controles en este momento
        }
        call.resolve();
    }

    /** Descarga un archivo de la tienda de temas y lo guarda en el teléfono (sin depender de CORS). */
    @PluginMethod
    public void skinGet(final PluginCall call) {
        final String url = call.getString("url", "");
        final String name = call.getString("name", "").replaceAll("[^A-Za-z0-9._-]", "_");
        final boolean fresh = Boolean.TRUE.equals(call.getBoolean("fresh", false));
        if (!url.startsWith("https://") || name.isEmpty()) { call.reject("Dirección no válida"); return; }
        ex.execute(() -> {
            try {
                final java.io.File dir = new java.io.File(getContext().getFilesDir(), "skins");
                if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("No se pudo crear la carpeta");
                final java.io.File f = new java.io.File(dir, name);
                if (fresh || !f.exists() || f.length() == 0) {
                    final okhttp3.Request req = new okhttp3.Request.Builder().url(url).build();
                    try (okhttp3.Response res = Dl.CLIENT.newCall(req).execute()) {
                        if (!res.isSuccessful() || res.body() == null) throw new java.io.IOException("Error " + res.code());
                        final String ct = res.header("Content-Type", "");
                        if (ct != null && ct.contains("text/html")) throw new java.io.IOException("No encontrado");
                        final java.io.File tmp = new java.io.File(dir, name + ".tmp");
                        try (java.io.InputStream in = res.body().byteStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                            final byte[] buf = new byte[16384]; int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                        if (f.exists() && !f.delete()) throw new java.io.IOException("No se pudo reemplazar");
                        if (!tmp.renameTo(f)) throw new java.io.IOException("No se pudo guardar");
                    }
                }
                final JSObject r = new JSObject();
                r.put("path", f.getAbsolutePath());
                call.resolve(r);
            } catch (final Exception e) {
                call.reject(msg(e));
            }
        });
    }

    @PluginMethod
    public void device(final PluginCall call) {
        JSObject r = new JSObject();
        String m = android.os.Build.MANUFACTURER, mo = android.os.Build.MODEL;
        if (m != null && mo != null && !mo.toLowerCase().startsWith(m.toLowerCase())) mo = m.substring(0, 1).toUpperCase() + m.substring(1) + " " + mo;
        r.put("model", mo == null ? "" : mo);
        r.put("android", android.os.Build.VERSION.RELEASE);
        try { r.put("hw", android.provider.Settings.Secure.getString(getContext().getContentResolver(), android.provider.Settings.Secure.ANDROID_ID)); } catch (Exception e) { r.put("hw", ""); }
        call.resolve(r);
    }

    @PluginMethod
    public void mediaStop(final PluginCall call) {
        try {
            getContext().stopService(new Intent(getContext(), MediaService.class));
        } catch (final Exception ignored) { }
        call.resolve();
    }

    /** Avisa a la página que se tocó un botón en la notificación o la pantalla de bloqueo. */
    static void emit(final String action, final double pos) {
        final OmegaPlugin p = inst;
        if (p == null) {
            return;
        }
        final JSObject d = new JSObject();
        d.put("action", action);
        d.put("pos", pos);
        p.notifyListeners("mediaAction", d, true);
    }
}
