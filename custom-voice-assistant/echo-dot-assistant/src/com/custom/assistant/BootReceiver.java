package com.custom.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "CustomAssistant";

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i(TAG, "BootReceiver.onReceive(context=" + context + ", intent=" + intent
                + ", action=" + (intent == null ? null : intent.getAction()) + ") called");
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            Log.i(TAG, "BOOT_COMPLETED received! Starting AudioService...");
            Intent serviceIntent = new Intent(context, AudioService.class);
            context.startService(serviceIntent);
        }
    }
}
