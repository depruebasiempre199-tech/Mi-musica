package com.omegasound.app;

import android.content.Intent;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import com.getcapacitor.PermissionState;
import com.getcapacitor.JSArray;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Puente entre la página de OmegaSound y Android (YouTube con NewPipe y controles de música). */
@CapacitorPlugin(name = "Omega", permissions = {
        @Permission(strings = { "android.permission.READ_MEDIA_AUDIO" }, alias = "audio"),
        @Permission(strings = { "android.permission.READ_EXTERNAL_STORAGE" }, alias = "storage")
})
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

    private static String musicAlias() {
        return android.os.Build.VERSION.SDK_INT >= 33 ? "audio" : "storage";
    }

    /** Busca toda la música del teléfono. ask=false no pide permiso, solo revisa. */
    @PluginMethod
    public void musicScan(final PluginCall call) {
        final String al = musicAlias();
        if (getPermissionState(al) != PermissionState.GRANTED) {
            if (Boolean.FALSE.equals(call.getBoolean("ask", true))) {
                final JSObject r = new JSObject(); r.put("denied", true); r.put("items", new JSArray()); call.resolve(r); return;
            }
            requestPermissionForAlias(al, call, "musicPermCb");
            return;
        }
        ex.execute(() -> doScan(call));
    }

    @PermissionCallback
    private void musicPermCb(final PluginCall call) {
        if (getPermissionState(musicAlias()) == PermissionState.GRANTED) ex.execute(() -> doScan(call));
        else { final JSObject r = new JSObject(); r.put("denied", true); r.put("items", new JSArray()); call.resolve(r); }
    }

    private void doScan(final PluginCall call) {
        try {
            final android.content.ContentResolver cr = getContext().getContentResolver();
            final android.net.Uri uri = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            final String[] proj = { android.provider.MediaStore.Audio.Media._ID, android.provider.MediaStore.Audio.Media.TITLE,
                android.provider.MediaStore.Audio.Media.ARTIST, android.provider.MediaStore.Audio.Media.ALBUM,
                android.provider.MediaStore.Audio.Media.ALBUM_ID, android.provider.MediaStore.Audio.Media.DURATION,
                android.provider.MediaStore.Audio.Media.DATA, android.provider.MediaStore.Audio.Media.DATE_ADDED };
            final String sel = android.provider.MediaStore.Audio.Media.IS_MUSIC + " != 0 AND " + android.provider.MediaStore.Audio.Media.DURATION + " >= 30000";
            final JSArray items = new JSArray();
            final java.io.File artDir = new java.io.File(getContext().getFilesDir(), "art");
            artDir.mkdirs();
            final java.util.Map<Long, String> arts = new java.util.HashMap<>();
            try (android.database.Cursor c = cr.query(uri, proj, sel, null, null)) {
                if (c != null) while (c.moveToNext()) {
                    final long id = c.getLong(0), albumId = c.getLong(4);
                    final String path = c.getString(6);
                    if (path == null || !new java.io.File(path).canRead()) continue;
                    String art = arts.get(albumId);
                    if (art == null) {
                        art = "";
                        if (arts.size() < 400) {
                            final java.io.File af = new java.io.File(artDir, albumId + ".jpg");
                            if (af.exists() && af.length() > 0) art = af.getAbsolutePath();
                            else try {
                                android.graphics.Bitmap bm = null;
                                final android.net.Uri tu = android.content.ContentUris.withAppendedId(uri, id);
                                if (android.os.Build.VERSION.SDK_INT >= 29) bm = cr.loadThumbnail(tu, new android.util.Size(300, 300), null);
                                else {
                                    final android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
                                    mr.setDataSource(path); final byte[] b = mr.getEmbeddedPicture(); mr.release();
                                    if (b != null) bm = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length);
                                }
                                if (bm != null) {
                                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(af)) { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, o); }
                                    art = af.getAbsolutePath();
                                }
                            } catch (final Exception ignored) { }
                        }
                        arts.put(albumId, art);
                    }
                    final JSObject t = new JSObject();
                    t.put("id", id); t.put("title", c.getString(1)); t.put("artist", c.getString(2)); t.put("album", c.getString(3));
                    t.put("duration", c.getLong(5) / 1000.0); t.put("path", path); t.put("added", c.getLong(7) * 1000); t.put("art", art);
                    items.put(t);
                }
            }
            final JSObject r = new JSObject(); r.put("items", items); call.resolve(r);
        } catch (final Exception e) {
            call.reject(msg(e));
        }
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
