package com.kassalawi.app;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.content.ClipData;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.File;
import android.content.ClipboardManager;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebChromeClient;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView web;
    private WebView printWeb;
    private FrameLayout root;

    interface PrintReady { void run(WebView view); }

    public class Store {
        private final SharedPreferences prefs;
        Store(Context c) { prefs = c.getSharedPreferences("kassalawi", Context.MODE_PRIVATE); }
        @JavascriptInterface public String get(String key) { return prefs.getString(key, ""); }
        @JavascriptInterface public void set(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        @JavascriptInterface public void copyText(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("kassalawi", text));
            });
        }
        @JavascriptInterface public void openUrl(String url) {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    toast("ما لقيت واتساب في الجهاز ده.");
                }
            });
        }
        @JavascriptInterface public void printHtml(String html) {
            runOnUiThread(() -> preparePrintWeb(html, view -> {
                try {
                    PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    if (pm == null) { toast("خدمة الطباعة ما متوفرة في الجهاز ده."); return; }
                    pm.print("Kassalawi cards",
                            view.createPrintDocumentAdapter("Kassalawi cards"), printAttrs());
                } catch (Exception e) {
                    toast("ما قدرت أفتح الطباعة: " + e.getMessage());
                }
            }));
        }

        @JavascriptInterface public void savePdf(String html, String filename) {
            runOnUiThread(() -> preparePrintWeb(html, view -> {
                PdfDocument doc = new PdfDocument();
                try {
                    int pageW = 595, pageH = 842;
                    int viewW = Math.max(1, view.getWidth());
                    int contentH = Math.max(view.getHeight(),
                            (int) (view.getContentHeight() * view.getScale()));
                    float scale = (float) pageW / viewW;
                    int pages = Math.max(1,
                            (int) Math.ceil(contentH * scale / pageH));
                    for (int i = 0; i < pages; i++) {
                        PdfDocument.PageInfo info =
                                new PdfDocument.PageInfo.Builder(pageW, pageH, i).create();
                        PdfDocument.Page page = doc.startPage(info);
                        Canvas canvas = page.getCanvas();
                        canvas.translate(0, -i * pageH);
                        canvas.scale(scale, scale);
                        view.draw(canvas);
                        doc.finishPage(page);
                    }
                    Object[] target = openPdfTarget(filename);
                    ParcelFileDescriptor fd = (ParcelFileDescriptor) target[0];
                    Uri uri = (Uri) target[1];
                    OutputStream out =
                            new ParcelFileDescriptor.AutoCloseOutputStream(fd);
                    doc.writeTo(out);
                    out.close();
                    finishPdfTarget(uri);
                    toast("اتحفظ PDF في التنزيلات: " + filename);
                } catch (Exception e) {
                    toast("فشل حفظ PDF: " + e.getMessage());
                } finally {
                    doc.close();
                }
            }));
        }

        @JavascriptInterface public void routerCall(String json, String callbackId) {
            new Thread(() -> {
                JSONObject out = new JSONObject();
                try {
                    JSONObject req = new JSONObject(json);
                    out.put("ok", true);
                    out.put("results", runRouter(req));
                } catch (Exception e) {
                    try {
                        out.put("ok", false);
                        String ep = "";
                    try { JSONObject r2 = new JSONObject(json);
                        ep = " [" + r2.optString("host","") + ":" + r2.optInt("port",8728) + "]";
                    } catch (Exception ignored2) {}
                    out.put("error", friendlyError(e) + ep);
                    } catch (Exception ignored) {}
                }
                final String payload = out.toString();
                runOnUiThread(() -> {
                    if (web != null) web.evaluateJavascript(
                            "window.__kcRouterCb&&window.__kcRouterCb("
                                    + JSONObject.quote(callbackId) + "," + payload + ")", null);
                });
            }).start();
        }
    }


    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    private static PrintAttributes printAttrs() {
        return new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
    }

    private void preparePrintWeb(String html, PrintReady onReady) {
        if (printWeb != null && root != null) root.removeView(printWeb);
        printWeb = new WebView(this);
        printWeb.setAlpha(0f);
        printWeb.setClickable(false);
        printWeb.setFocusable(false);
        printWeb.getSettings().setJavaScriptEnabled(true);
        if (root != null) {
            root.addView(printWeb, 0, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        final boolean[] done = {false};
        printWeb.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (done[0]) return;
                done[0] = true;
                int contentH = (int) (view.getContentHeight() * view.getScale());
                if (contentH > view.getHeight() && root != null) {
                    printWeb.setLayoutParams(new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, contentH));
                    printWeb.requestLayout();
                }
                new Handler(Looper.getMainLooper()).postDelayed(() -> onReady.run(view), 700);
            }
        });
        printWeb.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null);
    }

    private Object[] openPdfTarget(String filename) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Kassalawi");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(
                    MediaStore.Files.getContentUri("external"), values);
            if (uri == null) throw new IOException("ما قدرت أنشئ ملف PDF.");
            ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "w");
            if (fd == null) throw new IOException("ما قدرت أفتح ملف PDF.");
            return new Object[]{fd, uri};
        }
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null && !dir.exists()) dir.mkdirs();
        File file = new File(dir, filename);
        ParcelFileDescriptor fd = ParcelFileDescriptor.open(file,
                ParcelFileDescriptor.MODE_WRITE_ONLY
                        | ParcelFileDescriptor.MODE_CREATE
                        | ParcelFileDescriptor.MODE_TRUNCATE);
        return new Object[]{fd, null};
    }

    private void finishPdfTarget(Uri uri) {
        if (uri == null || Build.VERSION.SDK_INT < 29) return;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
        } catch (Exception ignored) {}
    }

    private static void closeQuietly(ParcelFileDescriptor fd) {
        try { if (fd != null) fd.close(); } catch (Exception ignored) {}
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        int bg = Color.parseColor("#03161D");
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        getWindow().getDecorView().setBackgroundColor(bg);

        web = new WebView(this);
        web.setBackgroundColor(bg);

        root = new FrameLayout(this);
        root.setBackgroundColor(bg);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // Keep the app header below the phone status bar (clock / battery / signal)
        // and the bottom menu above the system navigation buttons.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(0, insets.getSystemWindowInsetTop(),
                    0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
        root.requestApplyInsets();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Store(this), "KassalawiStore");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        web.loadUrl("file:///android_asset/kassalawi.html");
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    // ---- MikroTik RouterOS API client (port 8728 / 8729 SSL) ----
    private static String friendlyError(Exception e) {
        if (e instanceof UnknownHostException)
            return "الهوست ما معروف، اتأكد من الـ IP أو اسم الهوست.";
        if (e instanceof SocketTimeoutException)
            return "الراوتر ما رد، اتأكد من الـ IP وإن خدمة API مفعلة (بورت 8728) وإنك داخل الشبكة أو الـ VPN شغال.";
        if (e instanceof ConnectException)
            return "ما قدرت أوصل للراوتر، اتأكد من الـ IP والبورت وإنك داخل شبكة الراوتر أو الـ VPN شغال.";
        String m = e.getMessage();
        return (m == null || m.isEmpty()) ? "فشل الاتصال بالراوتر." : m;
    }

    private static JSONArray runRouter(JSONObject req) throws Exception {
        String host = req.optString("host", "");
        int port = req.optInt("port", 8728);
        String username = req.optString("username", "");
        String password = req.optString("password", "");
        JSONArray commands = req.optJSONArray("commands");
        Socket socket = connectRouter(host, port);
        try {
            socket.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            // Login (RouterOS 6.43+ plain, older challenge-response)
            writeSentence(out, new String[]{"/login", "=name=" + username, "=password=" + password});
            JSONArray login = readReply(in);
            String trap = trapMessage(login);
            if (trap != null)
                throw new Exception("اسم المستخدم أو كلمة المرور غلط — الراوتر قال: " + trap);
            String ret = null;
            for (int i = 0; i < login.length(); i++) {
                JSONObject s = login.optJSONObject(i);
                if (s != null && s.has("ret")) ret = s.optString("ret", null);
            }
            if (ret != null && !ret.isEmpty()) {
                MessageDigest md = MessageDigest.getInstance("MD5");
                md.update((byte) 0);
                md.update(password.getBytes(StandardCharsets.UTF_8));
                md.update(hexToBytes(ret));
                String response = "00" + bytesToHex(md.digest());
                writeSentence(out, new String[]{"/login", "=name=" + username, "=response=" + response});
                JSONArray login2 = readReply(in);
                String trap2 = trapMessage(login2);
                if (trap2 != null)
                    throw new Exception("اسم المستخدم أو كلمة المرور غلط — الراوتر قال: " + trap2);
            }
            JSONArray results = new JSONArray();
            if (commands != null) {
                for (int i = 0; i < commands.length(); i++) {
                    JSONArray cmd = commands.optJSONArray(i);
                    if (cmd == null) { results.put(new JSONArray()); continue; }
                    String[] words = new String[cmd.length()];
                    for (int j = 0; j < cmd.length(); j++) words[j] = cmd.optString(j, "");
                    writeSentence(out, words);
                    results.put(readReply(in));
                }
            }
            try { writeSentence(out, new String[]{"/quit"}); } catch (Exception ignored) {}
            return results;
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static Socket connectRouter(String host, int port) throws Exception {
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(host, port), 8000);
        plain.setTcpNoDelay(true);
        if (port != 8729) return plain;
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, new SecureRandom());
        SSLSocket ssl = (SSLSocket) ctx.getSocketFactory().createSocket(plain, host, port, true);
        ssl.setSoTimeout(30000);
        ssl.startHandshake();
        return ssl;
    }

    private static String trapMessage(JSONArray reply) {
        for (int i = 0; i < reply.length(); i++) {
            JSONObject s = reply.optJSONObject(i);
            if (s == null) continue;
            String type = s.optString("_type", "");
            if (type.equals("!trap") || type.equals("!fatal"))
                return s.optString("message", "خطأ من الراوتر");
        }
        return null;
    }

    private static void writeSentence(OutputStream out, String[] words) throws IOException {
        for (String w : words) writeWord(out, w.getBytes(StandardCharsets.UTF_8));
        out.write(0);
        out.flush();
    }

    private static void writeWord(OutputStream out, byte[] data) throws IOException {
        int len = data.length;
        if (len < 0x80) {
            out.write(len);
        } else if (len < 0x4000) {
            int v = len | 0x8000;
            out.write((v >> 8) & 0xFF); out.write(v & 0xFF);
        } else if (len < 0x200000) {
            int v = len | 0xC00000;
            out.write((v >> 16) & 0xFF); out.write((v >> 8) & 0xFF); out.write(v & 0xFF);
        } else if (len < 0x10000000) {
            int v = len | 0xE0000000;
            out.write((v >> 24) & 0xFF); out.write((v >> 16) & 0xFF);
            out.write((v >> 8) & 0xFF); out.write(v & 0xFF);
        } else {
            out.write(0xF0);
            out.write((len >> 24) & 0xFF); out.write((len >> 16) & 0xFF);
            out.write((len >> 8) & 0xFF); out.write(len & 0xFF);
        }
        out.write(data);
    }

    private static JSONArray readReply(InputStream in) throws Exception {
        JSONArray arr = new JSONArray();
        while (true) {
            JSONObject sentence = readSentence(in);
            arr.put(sentence);
            String type = sentence.optString("_type", "");
            if (type.equals("!done") || type.equals("!fatal")) break;
        }
        return arr;
    }

    private static JSONObject readSentence(InputStream in) throws Exception {
        JSONObject obj = new JSONObject();
        boolean first = true;
        while (true) {
            String word = readWord(in);
            if (word.isEmpty()) break;
            if (first) {
                obj.put("_type", word);
                first = false;
            } else if (word.startsWith("=")) {
                int eq = word.indexOf('=', 1);
                if (eq > 0) obj.put(word.substring(1, eq), word.substring(eq + 1));
                else obj.put(word.substring(1), "");
            } else {
                int eq = word.indexOf('=');
                if (eq > 0) obj.put(word.substring(0, eq), word.substring(eq + 1));
                else obj.put(word, "");
            }
        }
        if (first) obj.put("_type", "");
        return obj;
    }

    private static String readWord(InputStream in) throws IOException {
        int b = in.read();
        if (b == -1) throw new EOFException("الراوتر قفل الاتصال.");
        int len;
        if ((b & 0x80) == 0) {
            len = b;
        } else if ((b & 0xC0) == 0x80) {
            len = ((b & 0x3F) << 8) | readByte(in);
        } else if ((b & 0xE0) == 0xC0) {
            len = ((b & 0x1F) << 16) | (readByte(in) << 8) | readByte(in);
        } else if ((b & 0xF0) == 0xE0) {
            len = ((b & 0x0F) << 24) | (readByte(in) << 16) | (readByte(in) << 8) | readByte(in);
        } else {
            len = (readByte(in) << 24) | (readByte(in) << 16) | (readByte(in) << 8) | readByte(in);
        }
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n == -1) throw new EOFException("الراوتر قفل الاتصال.");
            off += n;
        }
        return new String(buf, StandardCharsets.UTF_8);
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b == -1) throw new EOFException("الراوتر قفل الاتصال.");
        return b;
    }

    private static byte[] hexToBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static String bytesToHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

}
