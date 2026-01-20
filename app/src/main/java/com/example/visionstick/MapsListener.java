package com.example.visionstick;

import android.app.Notification;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

public class MapsListener extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String packageName = sbn.getPackageName();

        // DEBUG: See who is messaging
        Log.d("MapsListener", "Notification from: " + packageName);

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;

        // Get the Content
        // WhatsApp: Title = "Sender Name", Text = "Message Body"
        // Maps: Title = "Turn Left", Text = "100 meters"
        String title = extras.getString(Notification.EXTRA_TITLE);
        String text = extras.getString(Notification.EXTRA_TEXT);

        Log.d("MapsListener", "CONTENT: " + title + " | " + text);

        if (title != null && text != null) {
            // Combine them so we don't care if it's WhatsApp or Maps
            String fullMessage = (title + " " + text).toLowerCase();

            // LOGIC: Check for keywords in ANY notification
            if (fullMessage.contains("turn left") || fullMessage.contains("head left")) {
                Log.d("MapsListener", "Command: LEFT detected!");
                sendNavCommand("L");
            }
            else if (fullMessage.contains("turn right") || fullMessage.contains("head right")) {
                Log.d("MapsListener", "Command: RIGHT detected!");
                sendNavCommand("R");
            }
        }
    }

    private void sendNavCommand(String direction) {
        Intent intent = new Intent("NAVIGATION_UPDATE");
        intent.putExtra("command", direction);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }
}