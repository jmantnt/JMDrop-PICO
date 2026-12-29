package top.jman.jmdrop;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class CoreService extends Service {
    static volatile int port = 0;
    static volatile String error = null;
    static volatile File saveDir;
    interface Listener { void onCoreState(); }
    static Listener listener;

    private java.lang.Process proc;
    private volatile boolean stopped;
    private WifiManager.MulticastLock mlock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastIfaces = "";
    private int notifCount = 0;

    static File publicDir() { return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JMDrop"); }
    static File privateDir(Context c) {
        File d = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        return d != null ? new File(d, "JMDrop") : new File(c.getFilesDir(), "Received");
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("core", "后台接收", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("recv", "收到的内容", NotificationManager.IMPORTANCE_DEFAULT));
        Notification n = ongoing("正在启动…");
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(1, n);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) { mlock = wm.createMulticastLock("jmdrop"); mlock.setReferenceCounted(false); mlock.acquire(); }
        FilesProvider.clearCache(this);
        error = null;
        writeIfaces();
        main.postDelayed(watch, 5000);
        new Thread(this::loop, "jmdrop-core").start();
    }

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i != null && "stop".equals(i.getAction())) {
            stopSelf();
            MainActivity.closeRunning();
        }
        return START_NOT_STICKY;
    }

    private final Runnable watch = new Runnable() { public void run() { writeIfaces(); main.postDelayed(this, 5000); } };

    private Notification ongoing(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, CoreService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "core").setSmallIcon(R.drawable.ic_stat).setContentTitle("JMDrop 正在运行")
            .setContentText(text).setOngoing(true).setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "停止", stop).build()).build();
    }

    private void notifyRecv(String title, String text) {
        Intent i = new Intent(this, MainActivity.class).putExtra("tab", "recv");
        PendingIntent pi = PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, "recv").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build());
    }

    private File ifaceFile() { return new File(getFilesDir(), "ifaces.json"); }

    private void writeIfaces() {
        JSONArray arr = new JSONArray();
        try {
            Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces();
            while (e != null && e.hasMoreElements()) {
                NetworkInterface ni = e.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (ia.getAddress() instanceof Inet4Address)
                        arr.put(new JSONObject().put("name", ni.getName()).put("cidr", ia.getAddress().getHostAddress() + "/" + ia.getNetworkPrefixLength()));
                }
            }
        } catch (Exception ex) { Log.w("JMDrop", ex); }
        String s = arr.toString();
        if (s.equals(lastIfaces)) return;
        try {
            File tmp = new File(getFilesDir(), "ifaces.tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(s.getBytes()); }
            tmp.renameTo(ifaceFile());
            lastIfaces = s;
        } catch (IOException ex) { Log.w("JMDrop", ex); }
    }

    static void remember(Context c, String path) {
        if (path == null || path.isEmpty()) return;
        saveDir = new File(path);
        SharedPreferences sp = c.getSharedPreferences("dirs", 0);
        Set<String> s = new HashSet<>(sp.getStringSet("known", new HashSet<>()));
        if (s.add(path)) sp.edit().putStringSet("known", s).apply();
    }
    static Set<String> knownDirs(Context c) { return c.getSharedPreferences("dirs", 0).getStringSet("known", new HashSet<>()); }

    static boolean writable(File d) {
        try {
            if (!d.isDirectory() && !d.mkdirs()) return false;
            File t = File.createTempFile("jmtest", ".bin", d);
            return t.delete();
        } catch (Exception e) { return false; }
    }

    private String deviceName() {
        String n = null;
        try { n = Settings.Global.getString(getContentResolver(), "device_name"); } catch (Exception ignored) {}
        return n == null || n.trim().isEmpty() ? Build.MANUFACTURER + " " + Build.MODEL : n;
    }

    private void setState() { main.post(() -> { if (listener != null) listener.onCoreState(); }); }

    private void loop() {
        int fails = 0;
        while (!stopped) {
            long t0 = System.currentTimeMillis();
            String lastLine = "";
            try {
                File pub = publicDir(), priv = privateDir(this);
                priv.mkdirs();
                File def = writable(pub) ? pub : priv;
                saveDir = def;
                String bin = getApplicationInfo().nativeLibraryDir + "/libjmdropcore.so";
                ProcessBuilder pb = new ProcessBuilder(bin, "--shell", "android", "--device-type", "Android", "--no-browser",
                    "--report-events", "--exit-on-stdin-close", "--alias", deviceName(),
                    "--data-dir", new File(getFilesDir(), "data").getPath(), "--save-dir", def.getPath(),
                    "--storage-root", Environment.getExternalStorageDirectory().getPath(),
                    "--fallback-dir", priv.getPath(), "--iface-file", ifaceFile().getPath());
                pb.redirectErrorStream(true);
                pb.environment().put("TMPDIR", getCacheDir().getPath());
                pb.environment().put("HOME", getFilesDir().getPath());
                synchronized (this) { if (stopped) return; proc = pb.start(); }
                BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) {
                    if (!line.trim().isEmpty()) lastLine = line;
                    handle(line);
                }
                proc.waitFor();
            } catch (Exception e) { lastLine = e.toString(); Log.e("JMDrop", "core", e); }
            port = 0;
            if (stopped) return;
            if (System.currentTimeMillis() - t0 > 30000) fails = 0;
            if (++fails > 3) { error = lastLine; setState(); return; }
            try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
        }
    }

    private void handle(String line) {
        Log.i("JMDrop", line.length() > 300 ? line.substring(0, 300) : line);
        if (line.startsWith("JMDROP_READY ")) {
            port = Integer.parseInt(line.substring(13).trim());
            getSystemService(NotificationManager.class).notify(1, ongoing("可接收附近设备发来的文件 · 端口 " + port));
            setState();
        } else if (line.startsWith("JMDROP_EVENT ")) {
            try {
                String[] p = line.split(" ", 3);
                JSONObject o = new JSONObject(p[2]);
                if (p[1].equals("savedir")) remember(this, o.optString("path"));
                else if (p[1].equals("received")) {
                    String path = o.optString("path");
                    if (!path.isEmpty()) MediaScannerConnection.scanFile(getApplicationContext(), new String[]{path}, null, null);
                    if (!MainActivity.visible) {
                        String what = o.optString("kind").equals("text") ? o.optString("text") : (++notifCount > 1 ? notifCount + " 个文件 · " : "") + o.optString("name");
                        notifyRecv("来自 " + o.optString("peer"), what);
                    } else notifCount = 0;
                } else if (p[1].equals("pending") && !MainActivity.visible) {
                    notifyRecv(o.optString("from") + " 想给你发送内容", "点按以接收或拒绝");
                }
            } catch (JSONException e) { Log.w("JMDrop", e); }
        }
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        synchronized (this) {
            stopped = true;
            if (proc != null) { try { proc.getOutputStream().close(); } catch (IOException ignored) {} proc.destroy(); }
        }
        port = 0;
        if (mlock != null && mlock.isHeld()) mlock.release();
        super.onDestroy();
    }
}