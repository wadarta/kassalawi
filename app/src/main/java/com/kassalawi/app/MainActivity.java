package com.kassalawi.app;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView web;

    public class Store {
        private final SharedPreferences prefs;
        Store(Context c) { prefs = c.getSharedPreferences("kassalawi", Context.MODE_PRIVATE); }
        @JavascriptInterface public String get(String key) { return prefs.getString(key, ""); }
        @JavascriptInterface public void set(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        web.addJavascriptInterface(new Store(this), "KassalawiStore");
        web.setWebViewClient(new WebViewClient());
        web.loadUrl("file:///android_asset/kassalawi.html");
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
