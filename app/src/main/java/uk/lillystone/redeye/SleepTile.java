package uk.lillystone.redeye;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** "Lights out" in the quick settings panel. */
public class SleepTile extends TileService {
    @Override public void onStartListening() { Tile t = getQsTile(); if (t == null) return; boolean on = SleepService.live != null; t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE); t.setLabel(on ? "Listening" : "Lights out"); t.updateTile(); }
    @Override public void onClick() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("lightsOut", SleepService.live == null);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)); else startActivityAndCollapse(i);
    }
}
