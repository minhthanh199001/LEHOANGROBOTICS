package com.ainirobot.robotos.cloud;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.ainirobot.robotos.R;

/** Keeps the bound robot's MQTT session available while its activity is closed. */
public final class ElevatorMqttService extends Service {
    private static final String CHANNEL = "elevator_mqtt_connection";
    private static final int NOTIFICATION_ID = 1260;
    private static final String TAG = "ElevatorMqtt";

    static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, ElevatorMqttService.class));
        } catch (IllegalStateException | SecurityException e) {
            Log.w(TAG, "Could not start the elevator MQTT foreground service", e);
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, ElevatorMqttService.class));
    }

    public static final class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
                ElevatorMqttManager mqtt = ElevatorMqttManager.getInstance();
                mqtt.init(context);
                if (mqtt.isConfigured()) {
                    Log.i(TAG, "Boot completed; starting background MQTT for saved binding");
                    ElevatorMqttService.start(context);
                }
            }
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager notifications = getSystemService(NotificationManager.class);
            if (notifications != null) {
                notifications.createNotificationChannel(new NotificationChannel(
                        CHANNEL, "MQTT thang máy", NotificationManager.IMPORTANCE_LOW));
            }
        }
        startForeground(NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("MQTT thang máy")
                .setContentText("Đang duy trì kết nối theo cấu hình Fleet")
                .setOngoing(true)
                .build());

        ElevatorMqttManager mqtt = ElevatorMqttManager.getInstance();
        mqtt.init(this);
        if (!mqtt.isConfigured()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
