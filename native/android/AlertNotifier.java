package com.nazholux.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import java.util.Map;

/**
 * ساخت اعلان «هشدار» با full-screen intent:
 *  • گوشی قفل یا صفحه خاموش → صفحه روشن می‌شود و برنامه تمام‌صفحه باز می‌شود (مثل تماس ورودی).
 *  • گوشی در حال استفاده → کادر heads-up بالای صفحه (مثل تلگرام) که تا زدن/کنار زدن می‌ماند.
 *  • اگر کاربر اجازهٔ «نمایش روی برنامه‌های دیگر» داده باشد، برنامه همان لحظه باز هم می‌شود.
 */
public final class AlertNotifier {
    public static final String CHANNEL_ID = "nazholux_alerts";
    public static final String ACTION_ALERT = "com.nazholux.app.ALERT";

    private AlertNotifier() {}

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "وظیفه و انبار (فوری)", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("وظیفهٔ جدید و رویدادهای انبار — نمایش روی صفحه و صفحهٔ قفل");
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 500, 250, 500, 250, 500});
        ch.enableLights(true);
        ch.setLightColor(Color.parseColor("#C9A24B"));
        ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
        nm.createNotificationChannel(ch);
    }

    /** آیا اندروید اجازهٔ full-screen intent را داده؟ (در اندروید ۱۴+ ممکن است خاموش باشد) */
    public static boolean canUseFullScreen(Context ctx) {
        if (Build.VERSION.SDK_INT >= 34) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            return nm != null && nm.canUseFullScreenIntent();
        }
        return true;
    }

    public static int notificationIdFor(Map<String, String> data) {
        String nid = data.get("notificationId");
        if (nid != null && !nid.isEmpty()) {
            try { return 700000 + (Integer.parseInt(nid) % 1000000); } catch (NumberFormatException ignored) {}
        }
        return 700000 + (int) (System.currentTimeMillis() % 1000000);
    }

    public static Intent buildIntent(Context ctx, Map<String, String> data, int notifId) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setAction(ACTION_ALERT);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        for (String k : new String[]{"alert", "type", "title", "body", "link", "notificationId"}) {
            String v = data.get(k);
            i.putExtra("nzx_" + k, v != null ? v : "");
        }
        i.putExtra("nzx_notif_id", notifId);
        return i;
    }

    public static void show(Context ctx, Map<String, String> data) {
        ensureChannel(ctx);
        int notifId = notificationIdFor(data);
        String title = nz(data.get("title"), "ناژولوکس");
        String body = nz(data.get("body"), "");

        Intent intent = buildIntent(ctx, data, notifId);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, notifId, intent, flags);

        int smallIcon = ctx.getResources().getIdentifier("ic_stat_nazholux", "drawable", ctx.getPackageName());
        if (smallIcon == 0) smallIcon = ctx.getApplicationInfo().icon;

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setColor(Color.parseColor("#C9A24B"))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(pi)
                .addAction(0, "warehouse".equals(data.get("alert")) ? "باز کردن انبار" : "مشاهدهٔ وظیفه", pi);
        if (canUseFullScreen(ctx)) b.setFullScreenIntent(pi, true);

        try {
            NotificationManagerCompat.from(ctx).notify(notifId, b.build());
        } catch (SecurityException ignored) {
            // POST_NOTIFICATIONS داده نشده
        }

        // باز شدن فوری برنامه (اختیاری): فقط اگر «نمایش روی برنامه‌های دیگر» مجاز باشد و
        // صفحهٔ گوشی روشن است (وقتی خاموش/قفل است، full-screen intent خودش برنامه را باز می‌کند).
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean screenOn = pm != null && pm.isInteractive();
            if (screenOn && Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(ctx)) {
                ctx.startActivity(intent);
            }
        } catch (Throwable ignored) {}
    }

    private static String nz(String s, String def) { return s == null || s.isEmpty() ? def : s; }
}
