package uk.lillystone.phonecheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        if (FirewallService.prefs(c).getBoolean("on", false) && android.net.VpnService.prepare(c) == null) {
            try { c.startService(new Intent(c, FirewallService.class).setAction("start")); } catch (Exception ignored) { }
        }
        if (!WatchService.prefs(c).getBoolean("on", false)) return;
        try { c.startForegroundService(new Intent(c, WatchService.class)); } catch (Exception ignored) { }
    }
}
