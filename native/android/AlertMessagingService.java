package com.nazholux.app;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/**
 * جایگزین سرویس پوش Capacitor.
 * پیام‌های «هشدار» (وظیفهٔ جدید / انبار) از سرور به‌صورت data-only می‌آیند؛ اگر برنامه
 * روی صفحه نباشد، اینجا اعلان تمام‌صفحه ساخته می‌شود (صفحه روشن می‌شود و برنامه باز می‌شود).
 * سپس پیام مثل قبل به پلاگین PushNotifications داده می‌شود تا اگر برنامه باز است،
 * صفحهٔ تمام‌صفحهٔ داخل برنامه (InAppAlert) نمایش داده شود.
 *
 * در AndroidManifest.xml باید جایگزین com.capacitorjs.plugins.pushnotifications.MessagingService شود.
 */
public class AlertMessagingService extends com.capacitorjs.plugins.pushnotifications.MessagingService {

    @Override
    public void onMessageReceived(@NonNull RemoteMessage remoteMessage) {
        Map<String, String> data = remoteMessage.getData();
        String alert = data != null ? data.get("alert") : null;
        boolean isAlert = alert != null && !alert.isEmpty();

        if (isAlert && remoteMessage.getNotification() == null && !NazholuxAlertPlugin.isAppVisible()) {
            try {
                AlertNotifier.show(getApplicationContext(), data);
            } catch (Throwable ignored) {
                // نمایش اعلان هرگز نباید سرویس را از کار بیندازد
            }
        }
        super.onMessageReceived(remoteMessage);
    }
}
