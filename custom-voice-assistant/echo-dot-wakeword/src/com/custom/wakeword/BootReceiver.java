package com.custom.wakeword;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Log.i("CustomWakeWord", "BootReceiver.onReceive(intent=" + intent + ")");
        context.startService(new Intent(context, WakeWordDetectorService.class));
    }
}
