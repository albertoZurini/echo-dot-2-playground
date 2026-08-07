package com.custom.assistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

public class MainActivity extends Activity {
    private static final String TAG = "CustomAssistant";
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Log.i(TAG, "MainActivity.onCreate(savedInstanceState=" + savedInstanceState + ") called");
        super.onCreate(savedInstanceState);
        
        // Start the background service
        Intent serviceIntent = new Intent(this, AudioService.class);
        startService(serviceIntent);
        
        // Finish immediately so no UI is shown
        finish();
    }
}
