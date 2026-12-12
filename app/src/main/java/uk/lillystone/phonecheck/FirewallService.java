package uk.lillystone.phonecheck;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.FileInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A local "VPN" that only the blocked apps are routed into. Their traffic is dropped,
 * so they cannot send or receive anything. All other apps use the internet as normal.
 * Nothing is sent to any server.
 */
public class FirewallService extends VpnService {
    static volatile boolean running = false;
    static final Map<Integer, Integer> attempts = new ConcurrentHashMap<>();
    static volatile long lastAttempt = 0;
    private ParcelFileDescriptor tun;
    private Thread reader;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("fw", MODE_PRIVATE); }

    static Set<String> blocked(Context c) {
        return new HashSet<>(prefs(c).getStringSet("apps", new HashSet<>()));
    }

    static void setBlocked(Context c, Set<String> apps) {
        prefs(c).edit().putStringSet("apps", new HashSet<>(apps)).apply();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "start" : intent.getAction();
        if ("stop".equals(action)) {
            teardown();
            prefs(this).edit().putBoolean("on", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs(this).edit().putBoolean("on", true).apply();
        establish();
        return START_STICKY;
    }

    private synchronized void establish() {
        teardown();
        Set<String> apps = blocked(this);
        if (apps.isEmpty()) { running = true; return; }
        try {
            Builder b = new Builder();
            b.setSession("Phone Check firewall");
            b.addAddress("10.215.173.1", 32);
            b.addRoute("0.0.0.0", 0);
            b.addAddress("fd00:215:173::1", 128);
            b.addRoute("::", 0);
            b.setBlocking(true);
            int added = 0;
            for (String p : apps) {
                try { b.addAllowedApplication(p); added++; } catch (PackageManager.NameNotFoundException ignored) { }
            }
            if (added == 0) { running = true; return; }
            tun = b.establish();
            if (tun == null) { running = false; return; }
            running = true;
            final ParcelFileDescriptor fd = tun;
            reader = new Thread(() -> drain(fd), "fw-drain");
            reader.start();
        } catch (Exception e) {
            running = false;
        }
    }

    private void drain(ParcelFileDescriptor fd) {
        byte[] buf = new byte[32767];
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        try (FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            while (!Thread.currentThread().isInterrupted()) {
                int n = in.read(buf);
                if (n <= 0) continue;
                count(buf, n, cm);
            }
        } catch (Exception ignored) { }
    }

    private void count(byte[] b, int n, ConnectivityManager cm) {
        try {
            int ver = (b[0] >> 4) & 0xF;
            int proto, off;
            byte[] src, dst;
            if (ver == 4 && n >= 20) {
                off = (b[0] & 0xF) * 4;
                proto = b[9] & 0xFF;
                src = new byte[]{b[12], b[13], b[14], b[15]};
                dst = new byte[]{b[16], b[17], b[18], b[19]};
            } else if (ver == 6 && n >= 40) {
                off = 40;
                proto = b[6] & 0xFF;
                src = new byte[16]; dst = new byte[16];
                System.arraycopy(b, 8, src, 0, 16);
                System.arraycopy(b, 24, dst, 0, 16);
            } else return;
            if ((proto != 6 && proto != 17) || n < off + 14) return;
            if (proto == 6) {
                int fl = b[off + 13] & 0xFF;
                if ((fl & 0x02) == 0 || (fl & 0x10) != 0) return; // count new connections only
            }
            int sport = ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
            int dport = ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
            int uid = -1;
            if (Build.VERSION.SDK_INT >= 29 && cm != null) {
                uid = cm.getConnectionOwnerUid(proto,
                        new InetSocketAddress(InetAddress.getByAddress(src), sport),
                        new InetSocketAddress(InetAddress.getByAddress(dst), dport));
            }
            Integer v = attempts.get(uid);
            attempts.put(uid, v == null ? 1 : v + 1);
            lastAttempt = System.currentTimeMillis();
        } catch (Exception ignored) { }
    }

    private synchronized void teardown() {
        running = false;
        if (reader != null) { reader.interrupt(); reader = null; }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
    }

    @Override
    public void onRevoke() {
        teardown();
        prefs(this).edit().putBoolean("on", false).apply();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        teardown();
        super.onDestroy();
    }
}
