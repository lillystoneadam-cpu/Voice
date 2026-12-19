package uk.lillystone.vidiprinter;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static SharedPreferences of(Context c) {
        return c.getSharedPreferences("vidi", Context.MODE_PRIVATE);
    }
    static String get(Context c, String k, String d) { return of(c).getString(k, d); }
    static void put(Context c, String k, String v) { of(c).edit().putString(k, v).apply(); }
}
