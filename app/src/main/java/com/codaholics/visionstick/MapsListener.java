package com.codaholics.visionstick;

import android.app.Notification;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads turn-by-turn notifications from navigation apps and forwards LEFT / RIGHT
 * to MainActivity, which relays them to the stick's left/right indicators over Bluetooth.
 *
 * The user grants this once in Settings > Notification access (the app prompts for it).
 */
public class MapsListener extends NotificationListenerService {

    public static final String ACTION_NAVIGATION_UPDATE = "com.codaholics.visionstick.NAVIGATION_UPDATE";
    public static final String EXTRA_COMMAND = "command";

    private static final String TAG = "MapsListener";

    private static final Set<String> NAV_APPS = new HashSet<>(Arrays.asList(
            "com.google.android.apps.maps",
            "com.waze"
    ));

    private String lastCommandKey;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (!NAV_APPS.contains(sbn.getPackageName())) return;

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;

        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
        String command = NavParser.parse(
                title == null ? null : title.toString(),
                text == null ? null : text.toString());
        if (command == null) return;

        // Maps re-posts the same notification as the distance counts down; signal once per instruction.
        String key = command + "|" + title;
        if (key.equals(lastCommandKey)) return;
        lastCommandKey = key;

        Log.d(TAG, "Navigation command: " + command);
        Intent intent = new Intent(ACTION_NAVIGATION_UPDATE);
        intent.putExtra(EXTRA_COMMAND, command);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }
}
