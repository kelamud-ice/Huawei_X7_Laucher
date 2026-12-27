package id.sonny.launcher;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.HashMap;
import java.util.Map;

public class BadgeListener extends NotificationListenerService {
    public static final Map<String, Integer> COUNTS = new HashMap<>();
    public static Runnable onChange;

    private void recount() {
        COUNTS.clear();
        try {
            for (StatusBarNotification sbn : getActiveNotifications()) {
                String pkg = sbn.getPackageName();
                Integer c = COUNTS.get(pkg);
                COUNTS.put(pkg, c == null ? 1 : c + 1);
            }
        } catch (Exception ignored) {}
        if (onChange != null) onChange.run();
    }

    @Override public void onListenerConnected() { recount(); }
    @Override public void onNotificationPosted(StatusBarNotification sbn) { recount(); }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) { recount(); }
}
