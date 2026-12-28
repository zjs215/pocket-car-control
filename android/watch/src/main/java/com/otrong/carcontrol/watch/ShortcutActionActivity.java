package com.otrong.carcontrol.watch;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * Lightweight translucent no-UI relay Activity for static Wear OS / ColorOS Watch App Shortcuts.
 *
 * <p>Validates the shortcut action and forwards it with a single-use in-process relay token to
 * {@link WatchActivity} so all Bluetooth SPP transport, vehicle guards, and secondary confirmation
 * rules strictly reuse the existing watch pipeline without introducing any bypass path.
 */
public final class ShortcutActionActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        relayAndFinish(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        relayAndFinish(intent);
    }

    private void relayAndFinish(Intent incoming) {
        String action = incoming == null ? null : incoming.getAction();
        String extraAction = incoming == null ? null : incoming.getStringExtra(WatchShortcuts.EXTRA_SHORTCUT_ACTION);
        WatchShortcuts.ParsedRequest parsed = WatchShortcuts.parseExternalIntent(action, extraAction);
        if (parsed != null) {
            String token = WatchShortcuts.issueRelayToken(SystemClock.elapsedRealtime());
            Intent relay = new Intent(this, WatchActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(WatchShortcuts.EXTRA_RELAY_KIND,
                            parsed.kind() == WatchShortcuts.Kind.OPEN_CONTROLS
                                    ? WatchShortcuts.RELAY_KIND_OPEN_CONTROLS
                                    : WatchShortcuts.RELAY_KIND_CONTROL)
                    .putExtra(WatchShortcuts.EXTRA_RELAY_TARGET, parsed.targetAction())
                    .putExtra(WatchShortcuts.EXTRA_RELAY_LOCK_ONLY, parsed.lockOnly())
                    .putExtra(WatchShortcuts.EXTRA_RELAY_TOKEN, token);
            startActivity(relay);
            overridePendingTransition(0, 0);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
