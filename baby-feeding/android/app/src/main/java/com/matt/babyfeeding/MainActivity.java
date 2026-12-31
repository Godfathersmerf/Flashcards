package com.matt.babyfeeding;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.activity.EdgeToEdge;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(BabyPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        if (savedInstanceState == null) listen(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        listen(i);
    }

    /** "Hey Google, open Baby Feeding" goes straight to listening, a moment later so that Gemini can finish talking. */
    private void listen(Intent i) {
        if (!Voice.askedFor(i, getReferrer())) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && hasWindowFocus()) startActivity(new Intent(this, Voice.class));
        }, 1_000);
    }
}
