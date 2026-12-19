package uk.lillystone.vidiprinter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if ("1".equals(Prefs.get(c, "alertsOn", "0"))) {
            try { GoalService.start(c); } catch (Exception ignored) { }
        }
    }
}
