package com.doctorag.agmediaplayer;

// AG Media Player for Android — by Doctor AG (@doctorag07), DoctorAG Educational Resources.
// The player UI is the same page as the web and Windows versions (assets/www/index.html), running in a WebView.
// This activity adds what a phone needs: system file/folder pickers, "Open with", true fullscreen with rotation,
// keep-screen-on, back button, saving snapshots to the gallery, picture-in-picture, and a hand-off to the
// native compatibility player (PlayerActivity) for formats the WebView cannot decode.

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Rational;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    static final int REQ_FILES = 11, REQ_FOLDER = 12, REQ_CHOOSER = 13, REQ_NATIVE = 14;
    static final String[] MEDIA_EXT = {"mp4","m4v","mkv","webm","mov","avi","wmv","flv","3gp","ts","m2ts","mts","ogv","mpg","mpeg","vob",
            "mp3","m4a","aac","flac","wav","ogg","oga","opus","wma","ac3","dts","mka"};

    private FrameLayout root;
    private WebView web;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private ValueCallback<Uri[]> chooserCb;
    private boolean pageReady = false, playing = false;
    private final List<String> pending = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(18, 19, 21));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        web.addJavascriptInterface(new Bridge(), "agAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
            @Override
            public void onPageFinished(WebView v, String url) {
                pageReady = true;
                for (String js : pending) web.evaluateJavascript(js, null);
                pending.clear();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                if (customView != null) { cb.onCustomViewHidden(); return; }
                customView = view; customCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                immersive(true);
            }
            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                root.removeView(customView);
                customView = null;
                web.setVisibility(View.VISIBLE);
                immersive(false);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                if (customCb != null) customCb.onCustomViewHidden();
                customCb = null;
            }
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooserCb != null) chooserCb.onReceiveValue(null);
                chooserCb = cb;
                try {
                    Intent i = p.createIntent();
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                    startActivityForResult(i, REQ_CHOOSER);
                } catch (Exception e) { chooserCb = null; cb.onReceiveValue(null); }
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        web.loadUrl("file:///android_asset/www/index.html");
        handleIntent(getIntent());
    }

    // ---------- intents: "Open with", "Share to" ----------
    @Override
    protected void onNewIntent(Intent intent) { super.onNewIntent(intent); handleIntent(intent); }

    private void handleIntent(Intent in) {
        if (in == null) return;
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) uris.add(in.getData());
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Object o = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (o instanceof Uri) uris.add((Uri) o);
        }
        if (uris.isEmpty()) return;
        JSONArray arr = new JSONArray();
        for (Uri u : uris) { JSONObject e = entry(u, null); if (e != null) arr.put(e); }
        deliver(arr);
    }

    private void deliver(JSONArray arr) {
        if (arr.length() == 0) return;
        String js = "window.agAndroidOpen&&agAndroidOpen(" + arr + ")";
        if (pageReady) web.evaluateJavascript(js, null); else pending.add(js);
    }

    private static String extOf(String name) {
        int i = name == null ? -1 : name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }
    private static boolean isMedia(String ext) { for (String e : MEDIA_EXT) if (e.equals(ext)) return true; return false; }

    private JSONObject entry(Uri u, String subUri) {
        try {
            String name = null; long size = 0;
            try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } catch (Exception ignored) {}
            if (name == null) name = u.getLastPathSegment() != null ? u.getLastPathSegment() : "media";
            String ext = extOf(name);
            JSONObject o = new JSONObject();
            if (ext.equals("srt") || ext.equals("vtt")) {
                o.put("sub", true); o.put("name", name); o.put("text", readText(u));
                return o;
            }
            if (ext.isEmpty()) {
                String mt = getContentResolver().getType(u);
                ext = mt != null && mt.startsWith("audio") ? "mp3" : "mp4";
            }
            o.put("name", name); o.put("size", size); o.put("url", u.toString()); o.put("ext", ext); o.put("android", true);
            if (subUri != null) o.put("subUrl", subUri);
            return o;
        } catch (Exception e) { return null; }
    }

    private String readText(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 8_000_000) bo.write(buf, 0, n);
            byte[] b = bo.toByteArray();
            if (b.length >= 2 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xfe) return new String(b, StandardCharsets.UTF_16LE);
            if (b.length >= 2 && (b[0] & 0xff) == 0xfe && (b[1] & 0xff) == 0xff) return new String(b, StandardCharsets.UTF_16BE);
            try {
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
            } catch (CharacterCodingException e) { return new String(b, Charset.forName("windows-1252")); }
        } catch (Exception e) { return ""; }
    }

    private void keepPermission(Uri u) {
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
    }

    // ---------- results ----------
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CHOOSER) {
            if (chooserCb == null) return;
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                ClipData cd = data.getClipData();
                if (cd != null) { out = new Uri[cd.getItemCount()]; for (int i = 0; i < out.length; i++) out[i] = cd.getItemAt(i).getUri(); }
                else if (data.getData() != null) out = new Uri[]{data.getData()};
            }
            chooserCb.onReceiveValue(out);
            chooserCb = null;
        } else if (req == REQ_FILES && res == RESULT_OK && data != null) {
            List<Uri> list = new ArrayList<>();
            ClipData cd = data.getClipData();
            if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) list.add(cd.getItemAt(i).getUri());
            else if (data.getData() != null) list.add(data.getData());
            JSONArray arr = new JSONArray();
            for (Uri u : list) { keepPermission(u); JSONObject e = entry(u, null); if (e != null) arr.put(e); }
            deliver(arr);
        } else if (req == REQ_FOLDER && res == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            keepPermission(tree);
            deliver(scanFolder(tree));
        } else if (req == REQ_NATIVE) {
            double pos = data != null ? data.getDoubleExtra("pos", 0) : 0;
            boolean ended = data != null && data.getBooleanExtra("ended", false);
            web.evaluateJavascript("window.agNativeDone&&agNativeDone(" + pos + "," + ended + ")", null);
        }
    }

    // a folder: every video/audio file, each paired with a same-named .srt/.vtt (or the only subtitle file in a one-movie folder)
    private JSONArray scanFolder(Uri tree) {
        JSONArray arr = new JSONArray();
        try {
            ContentResolver cr = getContentResolver();
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            List<String[]> media = new ArrayList<>();
            Map<String, String> subsByBase = new HashMap<>();
            List<String> allSubs = new ArrayList<>();
            try (Cursor c = cr.query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                while (c != null && c.moveToNext()) {
                    String id = c.getString(0), name = c.getString(1), ext = extOf(name);
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    if (isMedia(ext)) media.add(new String[]{name, doc.toString()});
                    else if (ext.equals("srt") || ext.equals("vtt")) {
                        String base = name.substring(0, name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
                        subsByBase.put(base, doc.toString());
                        allSubs.add(doc.toString());
                    }
                }
            }
            Collections.sort(media, (a, b) -> a[0].compareToIgnoreCase(b[0]));
            for (String[] m : media) {
                String base = m[0].contains(".") ? m[0].substring(0, m[0].lastIndexOf('.')).toLowerCase(Locale.ROOT) : m[0].toLowerCase(Locale.ROOT);
                String sub = subsByBase.get(base);
                if (sub == null && media.size() == 1 && !allSubs.isEmpty()) sub = allSubs.get(0);
                JSONObject e = entry(Uri.parse(m[1]), sub);
                if (e != null) arr.put(e);
            }
        } catch (Exception ignored) {}
        if (arr.length() == 0) runOnUiThread(() -> Toast.makeText(this, "No videos or music found in that folder", Toast.LENGTH_SHORT).show());
        return arr;
    }

    // ---------- fullscreen / PiP / back ----------
    @SuppressWarnings("deprecation")
    private void immersive(boolean on) {
        View d = getWindow().getDecorView();
        if (on) d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        else d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void enterPip(int w, int h) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) { Toast.makeText(this, "Picture-in-picture needs Android 8 or newer", Toast.LENGTH_SHORT).show(); return; }
        try {
            if (w <= 0 || h <= 0) { w = 16; h = 9; }
            double r = (double) w / h;
            if (r > 2.39) { w = 239; h = 100; } else if (r < 0.42) { w = 42; h = 100; }
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(w, h)).build());
        } catch (Exception e) { Toast.makeText(this, "Picture-in-picture is turned off for this app", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (playing && customView != null) enterPip(16, 9);   // pressing Home during fullscreen video → floating window
    }

    @Override
    public void onPictureInPictureModeChanged(boolean pip) {
        super.onPictureInPictureModeChanged(pip);
        web.evaluateJavascript("document.body.classList.toggle('pip'," + pip + ")", null);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (customView != null) { web.evaluateJavascript("document.exitFullscreen&&document.exitFullscreen()", null); return; }
        web.evaluateJavascript("window.agBack?agBack():false", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }

    @Override protected void onDestroy() { if (web != null) web.destroy(); super.onDestroy(); }

    // ---------- JavaScript bridge ----------
    class Bridge {
        @JavascriptInterface public void keepAwake(boolean on) {
            playing = on;
            runOnUiThread(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
        }
        @JavascriptInterface public void setOrientation(String mode) {
            runOnUiThread(() -> setRequestedOrientation("landscape".equals(mode) ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : "portrait".equals(mode) ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        }
        @JavascriptInterface public void pickFiles() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*", "application/x-subrip", "application/x-matroska", "text/*", "application/octet-stream"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try { startActivityForResult(i, REQ_FILES); } catch (Exception e) { Toast.makeText(MainActivity.this, "No file picker available", Toast.LENGTH_SHORT).show(); }
            });
        }
        @JavascriptInterface public void pickFolder() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try { startActivityForResult(i, REQ_FOLDER); } catch (Exception e) { Toast.makeText(MainActivity.this, "No folder picker available", Toast.LENGTH_SHORT).show(); }
            });
        }
        @JavascriptInterface public String readText(String uri) { return MainActivity.this.readText(Uri.parse(uri)); }

        // What's inside the file, and can this phone's WebView decode it?
        @JavascriptInterface public String probe(String uri) {
            MediaExtractor ex = new MediaExtractor();
            try {
                ex.setDataSource(MainActivity.this, Uri.parse(uri), null);
                JSONObject o = new JSONObject(); JSONArray auds = new JSONArray();
                MediaCodecList mcl = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
                for (int i = 0; i < ex.getTrackCount(); i++) {
                    MediaFormat f = ex.getTrackFormat(i);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    if (mime.startsWith("video/") && !o.has("video")) {
                        JSONObject vj = new JSONObject();
                        vj.put("mime", mime);
                        vj.put("w", f.containsKey(MediaFormat.KEY_WIDTH) ? f.getInteger(MediaFormat.KEY_WIDTH) : 0);
                        vj.put("h", f.containsKey(MediaFormat.KEY_HEIGHT) ? f.getInteger(MediaFormat.KEY_HEIGHT) : 0);
                        boolean web = mime.equals("video/avc") || mime.equals("video/hevc") || mime.equals("video/x-vnd.on2.vp9")
                                || mime.equals("video/x-vnd.on2.vp8") || mime.equals("video/av01");
                        boolean dec = false;
                        try { if (Build.VERSION.SDK_INT == 21) f.setString(MediaFormat.KEY_FRAME_RATE, null); dec = mcl.findDecoderForFormat(f) != null; }
                        catch (Exception e) { dec = true; }
                        vj.put("ok", web && dec);
                        o.put("video", vj);
                    } else if (mime.startsWith("audio/")) {
                        JSONObject aj = new JSONObject();
                        aj.put("mime", mime);
                        aj.put("ch", f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 0);
                        aj.put("ok", mime.equals("audio/mp4a-latm") || mime.equals("audio/mpeg") || mime.equals("audio/opus")
                                || mime.equals("audio/vorbis") || mime.equals("audio/flac") || mime.equals("audio/raw"));
                        auds.put(aj);
                    }
                }
                o.put("audios", auds);
                return o.toString();
            } catch (Exception e) {
                return "{\"error\":true,\"audios\":[]}";
            } finally { ex.release(); }
        }

        @JavascriptInterface public void openNative(String uri, String title, double pos, String subUri) {
            runOnUiThread(() -> {
                Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                i.setData(Uri.parse(uri));
                i.putExtra("title", title);
                i.putExtra("pos", pos);
                if (subUri != null && !subUri.isEmpty()) i.putExtra("sub", subUri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_NATIVE);
            });
        }

        @JavascriptInterface public void pip(int w, int h) { runOnUiThread(() -> enterPip(w, h)); }

        @JavascriptInterface public void copyText(String t) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AG Media Player notes", t));
            });
        }

        @JavascriptInterface public String saveImage(String b64, String name) {
            try {
                byte[] png = Base64.decode(b64, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AG Media Player");
                    Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (u == null) return "error";
                    try (OutputStream os = getContentResolver().openOutputStream(u)) { os.write(png); }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AG Media Player");
                    if (!dir.exists() && !dir.mkdirs()) dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
                    File f = new File(dir, name);
                    try (FileOutputStream fo = new FileOutputStream(f)) { fo.write(png); }
                    sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
                }
                return "ok";
            } catch (Exception e) { return "error"; }
        }
    }
}
