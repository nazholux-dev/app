package com.nazholux.app;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.database.Cursor;
import android.os.Environment;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.WindowManager;

import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * پلاگین «NazholuxAlert» برای سایت (public/js/native-bridge.js و alerts.js):
 *  getPendingAlert()        → اعلانی که برنامه با آن باز شد { alert: {...} }
 *  checkStatus()            → { fullScreen, overlay, notifications }
 *  openFullScreenSettings() → صفحهٔ اجازهٔ «اعلان تمام‌صفحه» (اندروید ۱۴+)
 *  openOverlaySettings()    → صفحهٔ «نمایش روی برنامه‌های دیگر»
 *  releaseLockScreen({dismissKeyguard}) → پایان حالت روی صفحهٔ قفل
 *  رویداد 'alertOpened'     → برنامه با اعلان تمام‌صفحه باز/جلو آورده شد
 *  downloadUpdate({url})    → به‌روزرسانی: apk داخل اپ دانلود و نصب می‌شود؛ zip/سایر لینک‌ها در مرورگر
 *  openExternal({url})      → باز کردن لینک در مرورگر گوشی
 */
@CapacitorPlugin(name = "NazholuxAlert")
public class NazholuxAlertPlugin extends Plugin {
    private static volatile boolean appVisible = false;
    private JSObject pending = null;
    private String pendingUpdateUrl = null;
    private long downloadId = -1;
    private BroadcastReceiver downloadReceiver = null;

    public static boolean isAppVisible() { return appVisible; }

    @Override
    public void load() {
        AlertNotifier.ensureChannel(getContext());
        handleIntent(getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent intent) {
        super.handleOnNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        appVisible = true;
        // برگشت از صفحهٔ «اجازهٔ نصب از این منبع»
        if (pendingUpdateUrl != null && canInstallPackages()) {
            String u = pendingUpdateUrl; pendingUpdateUrl = null;
            startApkDownload(u);
        }
    }

    @Override
    protected void handleOnPause() {
        super.handleOnPause();
        appVisible = false;
    }

    @Override
    protected void handleOnStop() {
        super.handleOnStop();
        appVisible = false;
    }

    private void handleIntent(Intent intent) {
        if (intent == null || !AlertNotifier.ACTION_ALERT.equals(intent.getAction())) return;
        JSObject a = new JSObject();
        for (String k : new String[]{"alert", "type", "title", "body", "link", "notificationId"}) {
            String v = intent.getStringExtra("nzx_" + k);
            a.put(k, v != null ? v : "");
        }
        pending = a;
        int notifId = intent.getIntExtra("nzx_notif_id", 0);
        if (notifId != 0) NotificationManagerCompat.from(getContext()).cancel(notifId);
        intent.setAction(Intent.ACTION_MAIN);          // دوباره پردازش نشود (چرخش صفحه و …)
        setLockScreenMode(true);
        notifyListeners("alertOpened", a);
    }

    /** نمایش روی صفحهٔ قفل + روشن کردن صفحه، تا کاربر صفحهٔ تمام‌صفحه را ببیند. */
    private void setLockScreenMode(boolean on) {
        final Activity act = getActivity();
        if (act == null) return;
        act.runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT >= 27) {
                act.setShowWhenLocked(on);
                act.setTurnScreenOn(on);
            } else {
                int f = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON;
                if (on) act.getWindow().addFlags(f); else act.getWindow().clearFlags(f);
            }
            if (on) act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    @PluginMethod
    public void getPendingAlert(PluginCall call) {
        JSObject r = new JSObject();
        if (pending != null) r.put("alert", pending);
        pending = null;
        call.resolve(r);
    }

    @PluginMethod
    public void checkStatus(PluginCall call) {
        Context ctx = getContext();
        JSObject r = new JSObject();
        r.put("fullScreen", AlertNotifier.canUseFullScreen(ctx));
        r.put("overlay", Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx));
        r.put("notifications", NotificationManagerCompat.from(ctx).areNotificationsEnabled());
        r.put("sdk", Build.VERSION.SDK_INT);
        call.resolve(r);
    }

    @PluginMethod
    public void openFullScreenSettings(PluginCall call) {
        Context ctx = getContext();
        Intent i;
        if (Build.VERSION.SDK_INT >= 34) {
            i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + ctx.getPackageName()));
        } else if (Build.VERSION.SDK_INT >= 26) {
            i = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, AlertNotifier.CHANNEL_ID);
        } else {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
        }
        startSettings(i, call);
    }

    @PluginMethod
    public void openOverlaySettings(PluginCall call) {
        Context ctx = getContext();
        Intent i = Build.VERSION.SDK_INT >= 23
                ? new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()))
                : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
        startSettings(i, call);
    }

    private void startSettings(Intent i, PluginCall call) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception e) {
            try {
                Intent f = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
                f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(f);
            } catch (Exception ignored) {}
        }
        call.resolve();
    }

    // ------------------------------------------------------------ به‌روزرسانی اپ
    @PluginMethod
    public void openExternal(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || !url.startsWith("https://")) { call.reject("invalid url"); return; }
        openInBrowser(url);
        call.resolve();
    }

    @PluginMethod
    public void downloadUpdate(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || !url.startsWith("https://")) { call.reject("invalid url"); return; }
        String path = Uri.parse(url).getPath();
        boolean isApk = path != null && path.toLowerCase().endsWith(".apk");
        if (!isApk) {                                   // zip یا صفحهٔ دانلود → مرورگر گوشی
            openInBrowser(url);
            call.resolve();
            return;
        }
        if (!canInstallPackages()) {                    // اندروید ۸+: اجازهٔ «نصب از این منبع»
            pendingUpdateUrl = url;
            Toast.makeText(getContext(), "اجازهٔ نصب برنامه را برای ناژولوکس روشن کنید و برگردید", Toast.LENGTH_LONG).show();
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { getContext().startActivity(i); } catch (Exception e) { pendingUpdateUrl = null; openInBrowser(url); }
            call.resolve();
            return;
        }
        startApkDownload(url);
        call.resolve();
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < 26 || getContext().getPackageManager().canRequestPackageInstalls();
    }

    private void openInBrowser(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception ignored) {}
    }

    private void startApkDownload(String url) {
        final Context ctx = getContext();
        try {
            final File apk = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "nazholux-update.apk");
            if (apk.exists()) apk.delete();
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle("به‌روزرسانی ناژولوکس");
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationUri(Uri.fromFile(apk));
            final DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            downloadId = dm.enqueue(req);
            if (downloadReceiver != null) { try { ctx.unregisterReceiver(downloadReceiver); } catch (Exception ignored) {} }
            downloadReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != downloadId) return;
                    boolean ok = false;
                    Cursor cur = dm.query(new DownloadManager.Query().setFilterById(downloadId));
                    if (cur != null) {
                        if (cur.moveToFirst()) ok = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL;
                        cur.close();
                    }
                    try { ctx.unregisterReceiver(this); } catch (Exception ignored) {}
                    downloadReceiver = null;
                    if (ok) installApk(apk);
                    else { Toast.makeText(ctx, "دانلود به‌روزرسانی ناموفق بود؛ در مرورگر باز می‌شود", Toast.LENGTH_LONG).show(); openInBrowser(url); }
                }
            };
            ContextCompat.registerReceiver(ctx, downloadReceiver, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED);
            Toast.makeText(ctx, "دانلود به‌روزرسانی شروع شد…", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            openInBrowser(url);
        }
    }

    private void installApk(File apk) {
        try {
            Context ctx = getContext();
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".updateprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(getContext(), "نصب به‌روزرسانی ممکن نشد", Toast.LENGTH_LONG).show();
        }
    }

    @PluginMethod
    public void releaseLockScreen(PluginCall call) {
        setLockScreenMode(false);
        boolean dismiss = Boolean.TRUE.equals(call.getBoolean("dismissKeyguard", false));
        Activity act = getActivity();
        if (dismiss && act != null && Build.VERSION.SDK_INT >= 26) {
            KeyguardManager km = (KeyguardManager) act.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                act.runOnUiThread(() -> km.requestDismissKeyguard(act, null));
            }
        }
        call.resolve();
    }
}
