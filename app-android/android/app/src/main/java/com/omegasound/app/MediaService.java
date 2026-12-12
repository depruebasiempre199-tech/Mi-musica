package com.omegasound.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Mantiene la música sonando con la pantalla apagada y muestra los controles. */
public class MediaService extends Service {
    static volatile boolean running;
    static final String ACT_UPDATE = "omega.update";
    static final String ACT_PLAY = "omega.play";
    static final String ACT_PAUSE = "omega.pause";
    static final String ACT_NEXT = "omega.next";
    static final String ACT_PREV = "omega.prev";
    static final String ACT_CLOSE = "omega.close";
    private static final String CH = "omega_play";
    private static final int NID = 7;

    private MediaSessionCompat session;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private String artUrl = "";
    private Bitmap art;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        if (Build.VERSION.SDK_INT >= 26) {
            final NotificationChannel c = new NotificationChannel(CH, "Música",
                    NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        session = new MediaSessionCompat(this, "OmegaSound");
        session.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { OmegaPlugin.emit("play", 0); }
            @Override public void onPause() { OmegaPlugin.emit("pause", 0); }
            @Override public void onSkipToNext() { OmegaPlugin.emit("next", 0); }
            @Override public void onSkipToPrevious() { OmegaPlugin.emit("prev", 0); }
            @Override public void onStop() { OmegaPlugin.emit("pause", 0); }
            @Override public void onSeekTo(final long ms) {
                OmegaPlugin.emit("seek", ms / 1000.0);
                MediaState.position = ms / 1000.0;
                MediaState.stamp = System.currentTimeMillis();
                apply();
            }
        });
        session.setActive(true);
        final PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmegaSound:play");
        wake.setReferenceCounted(false);
        final WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "OmegaSound:wifi");
            wifi.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(final Intent intent, final int flags, final int startId) {
        final String a = intent == null ? null : intent.getAction();
        if (ACT_CLOSE.equals(a)) {
            OmegaPlugin.emit("pause", 0);
            MediaState.playing = false;
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACT_PLAY.equals(a)) {
            OmegaPlugin.emit("play", 0);
        } else if (ACT_PAUSE.equals(a)) {
            OmegaPlugin.emit("pause", 0);
        } else if (ACT_NEXT.equals(a)) {
            OmegaPlugin.emit("next", 0);
        } else if (ACT_PREV.equals(a)) {
            OmegaPlugin.emit("prev", 0);
        }
        apply();
        return START_NOT_STICKY;
    }

    private PendingIntent act(final String action, final int code) {
        final Intent i = new Intent(this, MediaService.class).setAction(action);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void apply() {
        final boolean playing = MediaState.playing;
        final double elapsed = playing ? (System.currentTimeMillis() - MediaState.stamp) / 1000.0 : 0;
        final long posMs = (long) ((MediaState.position + Math.max(0, elapsed)) * 1000);

        if (!MediaState.image.equals(artUrl)) {
            artUrl = MediaState.image;
            art = null;
            loadArt(artUrl);
        }

        final MediaMetadataCompat.Builder md = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, MediaState.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, MediaState.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "OmegaSound");
        if (!MediaState.live && MediaState.duration > 0) {
            md.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, (long) (MediaState.duration * 1000));
        }
        if (art != null) {
            md.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(md.build());

        long actions = PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE
                | PlaybackStateCompat.ACTION_PLAY_PAUSE | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS | PlaybackStateCompat.ACTION_STOP;
        if (!MediaState.live) {
            actions |= PlaybackStateCompat.ACTION_SEEK_TO;
        }
        session.setPlaybackState(new PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED,
                        MediaState.live ? PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN : posMs,
                        playing ? 1f : 0f)
                .build());

        final Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        final PendingIntent content = open == null ? null : PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        final NotificationCompat.Builder n = new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_omega)
                .setContentTitle(MediaState.title)
                .setContentText(MediaState.artist)
                .setLargeIcon(art)
                .setContentIntent(content)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(playing)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDeleteIntent(act(ACT_CLOSE, 5))
                .addAction(android.R.drawable.ic_media_previous, "Anterior", act(ACT_PREV, 1))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pausa" : "Reproducir", act(playing ? ACT_PAUSE : ACT_PLAY, 2))
                .addAction(android.R.drawable.ic_media_next, "Siguiente", act(ACT_NEXT, 3))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cerrar", act(ACT_CLOSE, 4))
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        final Notification notif = n.build();
        try {
            ServiceCompat.startForeground(this, NID, notif,
                    Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0);
        } catch (final Exception e) {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, notif);
        }

        if (playing) {
            if (!wake.isHeld()) {
                wake.acquire(6 * 60 * 60 * 1000L);
            }
            if (wifi != null && !wifi.isHeld()) {
                wifi.acquire();
            }
        } else {
            if (wake.isHeld()) {
                wake.release();
            }
            if (wifi != null && wifi.isHeld()) {
                wifi.release();
            }
        }
    }

    private void loadArt(final String url) {
        if (url == null || !url.startsWith("https://")) {
            return;
        }
        ex.execute(() -> {
            try (okhttp3.Response r = Dl.CLIENT.newCall(new okhttp3.Request.Builder().url(url).build()).execute()) {
                if (!r.isSuccessful() || r.body() == null) {
                    return;
                }
                final byte[] b = r.body().bytes();
                Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                if (bm == null) {
                    return;
                }
                final int max = 512;
                if (bm.getWidth() > max || bm.getHeight() > max) {
                    final float s = Math.min(max / (float) bm.getWidth(), max / (float) bm.getHeight());
                    bm = Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * s),
                            Math.round(bm.getHeight() * s), true);
                }
                final Bitmap fin = bm;
                main.post(() -> {
                    if (url.equals(artUrl) && running) {
                        art = fin;
                        apply();
                    }
                });
            } catch (final Exception ignored) { }
        });
    }

    @Override
    public void onTaskRemoved(final Intent rootIntent) {
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (wake != null && wake.isHeld()) {
                wake.release();
            }
            if (wifi != null && wifi.isHeld()) {
                wifi.release();
            }
            session.setActive(false);
            session.release();
        } catch (final Exception ignored) { }
        ex.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(final Intent intent) {
        return null;
    }
}
