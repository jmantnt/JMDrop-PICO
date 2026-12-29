package top.jman.jmdrop;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity implements CoreService.Listener {
    static volatile boolean visible;
    private static MainActivity current;
    static void closeRunning() { if (current != null) current.finishAndRemoveTask(); }

    private WebView web;
    private FrameLayout root;
    private TextView status;
    private int loadedPort;
    private boolean ready;
    private ValueCallback<Uri[]> chooser;
    private long pickAt;
    private String grantFor;
    private static final String EXT = "com.android.externalstorage.documents";
    private final List<String> pendingJs = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0F1A);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0A0F1A);
        root.addView(web);
        status = new TextView(this);
        status.setTextColor(0xFFA6B1C5);
        status.setGravity(Gravity.CENTER);
        status.setPadding(48, 48, 48, 48);
        root.addView(status, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, in) -> {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "JMDropAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("127.0.0.1".equals(u.getHost()) && u.getPort() == loadedPort) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (url.startsWith("http://127.0.0.1")) { ready = true; status.setVisibility(View.GONE); flush(); }
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { recreate(); return true; }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                List<String> types = new ArrayList<>();
                for (String t : p.getAcceptTypes()) for (String x : t.split(",")) if (x.trim().contains("/")) types.add(x.trim());
                Intent i = new Intent(types.size() > 1 ? Intent.ACTION_GET_CONTENT : Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(types.size() == 1 ? types.get(0) : "*/*");
                if (types.size() > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, 7); }
                catch (Exception e) { chooser = null; toast("没有可用的文件选择器"); return false; }
                return true;
            }
        });
        if (Build.VERSION.SDK_INT <= 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        else {
            startCore();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        onCoreState();
        if (b == null) handleIntent(getIntent());
    }

    private void startCore() { startForegroundService(new Intent(this, CoreService.class)); }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { if (c == 1) startCore(); }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }

    private void js(String fn, Object arg) {
        String a = arg == null ? "" : arg instanceof String ? JSONObject.quote((String) arg) : arg.toString();
        pendingJs.add("JM." + fn + "(" + a + ")");
        flush();
    }
    private void flush() {
        if (!ready) return;
        for (String j : pendingJs) web.evaluateJavascript("window.JM&&" + j, null);
        pendingJs.clear();
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null) return;
        String tab = i.getStringExtra("tab");
        if (tab != null) js("tab", tab);
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
            else { CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT); if (t != null) js("text", t.toString()); }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (uris.isEmpty()) return;
        toast("正在准备文件…");
        new Thread(() -> {
            JSONArray out = new JSONArray();
            for (Uri u : uris) {
                if (!"content".equals(u.getScheme())) continue;
                try {
                    String name = "file";
                    try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
                        if (c != null && c.moveToFirst()) { int k = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (k >= 0 && c.getString(k) != null) name = c.getString(k); }
                    }
                    name = name.replace('/', '_');
                    if (name.matches("\\.*")) name = "file";
                    File d = new File(FilesProvider.cache(this), UUID.randomUUID().toString());
                    d.mkdirs();
                    File f = new File(d, name);
                    try (InputStream in = getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(f)) {
                        byte[] buf = new byte[256 * 1024]; int n;
                        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    }
                    out.put(f.getPath());
                } catch (Exception e) { runOnUiThread(() -> toast("无法读取分享的文件")); }
            }
            runOnUiThread(() -> js("dropPaths", out));
        }).start();
    }

    @Override public void onCoreState() {
        int p = CoreService.port;
        if (p > 0) {
            if (p != loadedPort || !ready) {
                ready = false; loadedPort = p;
                web.loadUrl("http://127.0.0.1:" + p + "/");
            }
            return;
        }
        loadedPort = 0; ready = false;
        status.setVisibility(View.VISIBLE);
        status.setBackgroundColor(0xFF0A0F1A);
        if (CoreService.error != null) {
            status.setText("JMDrop 服务启动失败\n" + CoreService.error + "\n\n点按重试");
            status.setOnClickListener(v -> {
                CoreService.error = null; stopService(new Intent(this, CoreService.class));
                v.postDelayed(() -> { startCore(); onCoreState(); }, 500);
            });
        } else { status.setText("正在启动 JMDrop…"); status.setOnClickListener(null); }
    }

    @Override protected void onStart() { super.onStart(); CoreService.listener = this; onCoreState(); }
    @Override protected void onResume() { super.onResume(); visible = true; getSystemService(NotificationManager.class).cancel(2); checkGrant(); }
    @Override protected void onPause() { visible = false; super.onPause(); }
    @Override protected void onDestroy() {
        if (CoreService.listener == this) CoreService.listener = null;
        if (current == this) current = null;
        root.removeView(web); web.destroy();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private static String storageRoot() { return Environment.getExternalStorageDirectory().getPath(); }

    private void pickDir(String cur) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        String pkg = ri == null || ri.activityInfo == null ? "" : ri.activityInfo.packageName;
        if (pkg.isEmpty() || pkg.contains("frameworkpackagestubs") || pkg.contains("stubs")) { js("browse", ""); return; }
        String r = storageRoot(), rel = "Download";
        if (cur != null && cur.startsWith(r + "/") && !cur.startsWith(r + "/Android/")) rel = cur.substring(r.length() + 1);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(EXT, "primary:" + rel));
        pickAt = SystemClock.elapsedRealtime();
        try { startActivityForResult(i, 8); } catch (Exception e) { js("browse", ""); }
    }

    static String resolveTree(Uri u, String root) {
        if (u == null) return null;
        String id;
        try { id = DocumentsContract.getTreeDocumentId(u); } catch (Exception e) { return null; }
        if (id == null) return null;
        String path = null;
        if (EXT.equals(u.getAuthority())) {
            if (id.startsWith("primary:")) path = root + "/" + id.substring(8);
            else if (id.startsWith("home:")) path = root + "/Documents/" + id.substring(5);
        } else if ("com.android.providers.downloads.documents".equals(u.getAuthority())) {
            if (id.startsWith("raw:")) path = id.substring(4);
            else if (id.equals("downloads")) path = root + "/Download";
        }
        if (path == null || Arrays.asList(path.split("/")).contains("..")) return null;
        path = new File(path).getAbsolutePath();
        if (path.startsWith("/sdcard/")) path = root + path.substring(7);
        if (!path.equals(root) && !path.startsWith(root + "/")) return null;
        if (path.equals(root + "/Android") || path.startsWith(root + "/Android/")) return null;
        return path;
    }

    private void dirPicked(int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) {
            // A stub picker returns immediately.
            if (res == RESULT_OK || SystemClock.elapsedRealtime() - pickAt < 600) js("browse", "");
            return;
        }
        final String path = resolveTree(data.getData(), storageRoot());
        if (path == null) { js("browse", "暂不支持该位置，请在内部存储中选择文件夹"); return; }
        new Thread(() -> {
            boolean w = CoreService.writable(new File(path));
            runOnUiThread(() -> js(w ? "dir" : "dirDenied", path));
        }).start();
    }

    private Intent grantIntent() {
        if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) return null;
        Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()));
        if (getPackageManager().resolveActivity(i, 0) != null) return i;
        i = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        return getPackageManager().resolveActivity(i, 0) != null ? i : null;
    }

    private void checkGrant() {
        if (grantFor == null || Build.VERSION.SDK_INT < 30) return;
        String d = grantFor; grantFor = null;
        if (Environment.isExternalStorageManager()) js("granted", d);
        else if (!d.isEmpty()) js("browse", "未获得权限，可以选择 Download 或 Documents 里的文件夹");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 8) { dirPicked(res, data); return; }
        if (req == 9) { checkGrant(); return; }
        if (req != 7 || chooser == null) return;
        Uri[] r = null;
        if (res == RESULT_OK && data != null) {
            ClipData c = data.getClipData();
            if (c != null && c.getItemCount() > 0) {
                r = new Uri[c.getItemCount()];
                for (int k = 0; k < r.length; k++) r[k] = c.getItemAt(k).getUri();
            } else if (data.getData() != null) r = new Uri[]{data.getData()};
        }
        chooser.onReceiveValue(r);
        chooser = null;
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.JM?JM.back():false", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private ClipboardManager clip() { return (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); }

    private class Bridge {
        @JavascriptInterface public void copy(String t) { runOnUiThread(() -> clip().setPrimaryClip(ClipData.newPlainText("JMDrop", t))); }
        @JavascriptInterface public String paste() {
            ClipData c = clip().getPrimaryClip();
            if (c == null || c.getItemCount() == 0) return "";
            CharSequence t = c.getItemAt(0).coerceToText(MainActivity.this);
            return t == null ? "" : t.toString();
        }
        @JavascriptInterface public void pickDir(String cur) { runOnUiThread(() -> MainActivity.this.pickDir(cur)); }
        @JavascriptInterface public boolean canGrant() { return grantIntent() != null; }
        @JavascriptInterface public void grant(String d) {
            runOnUiThread(() -> {
                Intent i = grantIntent();
                if (i == null) { js("granted", d); return; }
                grantFor = d == null ? "" : d;
                try { startActivityForResult(i, 9); }
                catch (Exception e) { grantFor = null; js("browse", "无法打开权限设置，请在下面选择文件夹"); }
            });
        }
        @JavascriptInterface public void open(String path) {
            runOnUiThread(() -> {
                String r = storageRoot();
                if (path.startsWith(r + "/") && !path.startsWith(r + "/Download") && !path.startsWith(r + "/Android/")) {
                    Uri u = DocumentsContract.buildDocumentUri(EXT, "primary:" + path.substring(r.length() + 1));
                    try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, DocumentsContract.Document.MIME_TYPE_DIR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                    catch (Exception e) { toast("文件保存在 " + path); }
                    return;
                }
                try { startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Exception e) { toast("文件保存在 " + path); }
            });
        }
        @JavascriptInterface public void openFile(String path) {
            runOnUiThread(() -> {
                File f = new File(path);
                if (!f.exists()) { toast("文件已被移动或删除"); return; }
                Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(FilesProvider.uriFor(f), FilesProvider.mime(path)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try { startActivity(i); } catch (Exception e) { toast("没有能打开此文件的应用"); }
            });
        }
        @SuppressWarnings("deprecation")
        @JavascriptInterface public void theme(String t) {
            runOnUiThread(() -> {
                boolean light = "light".equals(t);
                int c = light ? 0xFFEEF2F8 : 0xFF0A0F1A;
                root.setBackgroundColor(c); web.setBackgroundColor(c);
                getWindow().setStatusBarColor(c); getWindow().setNavigationBarColor(c);
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController w = getWindow().getInsetsController();
                    int m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    if (w != null) w.setSystemBarsAppearance(light ? m : 0, m);
                }
            });
        }
        @JavascriptInterface public void quit(String x) { runOnUiThread(() -> { stopService(new Intent(MainActivity.this, CoreService.class)); finishAndRemoveTask(); }); }
    }
}