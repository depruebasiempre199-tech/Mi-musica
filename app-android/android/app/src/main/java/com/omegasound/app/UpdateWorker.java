package com.omegasound.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Revisa cada pocas horas si hay una versión nueva del APK y avisa con una notificación. */
public class UpdateWorker extends Worker {
    static final String CH = "omega_updates";
    private static final int NID = 21;
    private static final String API =
            "https://api.github.com/repos/depruebasiempre199-tech/Mi-musica/releases/tags/apk";

    public UpdateWorker(@NonNull final Context c, @NonNull final WorkerParameters p) {
        super(c, p);
    }

    /** Programa la revisión (se llama al abrir la app). */
    static void schedule(final Context ctx) {
        try {
            final PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(UpdateWorker.class, 6, TimeUnit.HOURS)
                    .setConstraints(new Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build();
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("omega-update",
                    ExistingPeriodicWorkPolicy.KEEP, req);
        } catch (final Exception ignored) { }
    }

    private static long installed(final Context ctx) {
        try {
            final PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (final Exception e) {
            return Long.MAX_VALUE;
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        final Context ctx = getApplicationContext();
        try (okhttp3.Response r = Dl.CLIENT.newCall(new okhttp3.Request.Builder().url(API)
                .header("Accept", "application/vnd.github+json").build()).execute()) {
            if (!r.isSuccessful() || r.body() == null) {
                return Result.success();
            }
            final JSONObject j = new JSONObject(r.body().string());
            final Matcher m = Pattern.compile("(\\d+)\\D*$").matcher(j.optString("name", ""));
            if (!m.find()) {
                return Result.success();
            }
            final long latest = Long.parseLong(m.group(1));
            String url = null;
            final JSONArray assets = j.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                final JSONObject a = assets.getJSONObject(i);
                if (a.optString("name").toLowerCase().endsWith(".apk")) {
                    url = a.optString("browser_download_url");
                }
            }
            if (url == null || latest <= installed(ctx)) {
                return Result.success();
            }
            final SharedPreferences sp = ctx.getSharedPreferences("omega", Context.MODE_PRIVATE);
            if (sp.getLong("notified", 0) >= latest) {
                return Result.success();
            }
            notifyUpdate(ctx, latest, url);
            sp.edit().putLong("notified", latest).apply();
        } catch (final Exception ignored) {
            // sin internet o GitHub no respondió: se intenta en la próxima vuelta
        }
        return Result.success();
    }

    private static void notifyUpdate(final Context ctx, final long latest, final String url) {
        if (Build.VERSION.SDK_INT >= 26) {
            final NotificationChannel c = new NotificationChannel(CH, "Actualizaciones",
                    NotificationManager.IMPORTANCE_DEFAULT);
            c.setShowBadge(true);
            ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        final PendingIntent download = PendingIntent.getActivity(ctx, 31,
                new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        final NotificationCompat.Builder n = new NotificationCompat.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_stat_omega)
                .setContentTitle("Nueva versión de OmegaSound")
                .setContentText("Toca para descargar la versión " + latest + ". No pierdes tus canciones.")
                .setStyle(new NotificationCompat.BigTextStyle().bigText(
                        "Toca para descargar la versión " + latest
                                + ". Cuando termine, ábrela y toca Actualizar. No pierdes tus canciones."))
                .setContentIntent(download)
                .setAutoCancel(true)
                .setNumber(1)
                .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
        try {
            NotificationManagerCompat.from(ctx).notify(NID, n.build());
        } catch (final SecurityException ignored) {
            // el usuario no dio permiso de notificaciones
        }
    }
}
