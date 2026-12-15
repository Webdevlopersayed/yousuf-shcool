package com.madrasa.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Collections;

public class MainActivity extends Activity {

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_REQ = 1;

    // প্রতিটি ফ্রেমে (iframe সহ) চলবে: blob/data ডাউনলোড ধরে অ্যাপে পাঠায়
    private static final String HOOK_JS = """
(function () {
  if (window.__dlHooked) return;
  window.__dlHooked = true;

  function send(href, name) {
    if (!window.AndroidDL) return;
    fetch(href)
      .then(function (r) { return r.blob(); })
      .then(function (b) {
        var fr = new FileReader();
        fr.onloadend = function () {
          var s = String(fr.result);
          var i = s.indexOf(',');
          window.AndroidDL.saveFile(s.substring(i + 1), name || '', b.type || '');
        };
        fr.readAsDataURL(b);
      })
      .catch(function (e) { window.AndroidDL.fail(String(e)); });
  }

  function isTarget(a) {
    return a && a.href && (a.href.indexOf('blob:') === 0 || a.href.indexOf('data:') === 0);
  }

  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a') : null;
    if (isTarget(a)) {
      e.preventDefault();
      e.stopPropagation();
      send(a.href, a.getAttribute('download'));
    }
  }, true);

  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (isTarget(this)) {
      send(this.href, this.getAttribute('download'));
      return;
    }
    return origClick.apply(this, arguments);
  };

  var origOpen = window.open;
  window.open = function (u) {
    if (u && (String(u).indexOf('blob:') === 0 || String(u).indexOf('data:') === 0)) {
      send(String(u), '');
      return null;
    }
    return origOpen.apply(window, arguments);
  };
})();
""";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#0a1060"));

        // Android 9 ও তার নিচে সংরক্ষণের অনুমতি লাগে
        if (Build.VERSION.SDK_INT <= 28) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
        }

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0a1060"));
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMediaPlaybackRequiresUserGesture(false);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        // blob ডাউনলোডের সেতু
        webView.addJavascriptInterface(new DownloadBridge(), "AndroidDL");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                    webView, HOOK_JS, Collections.singleton("*"));
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame()) return false;
                String url = request.getUrl().toString();
                if (url.startsWith("file:///android_asset/")) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl()));
                } catch (Exception ignored) { }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), FILE_REQ);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        // সাধারণ লিংকের ডাউনলোড
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) -> {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                Toast.makeText(this, "ডাউনলোড ব্যর্থ, আবার চেষ্টা করুন", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setMimeType(mimeType);
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) r.addRequestHeader("cookie", cookie);
                r.addRequestHeader("User-Agent", userAgent);
                r.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                Toast.makeText(this, "ডাউনলোড শুরু হয়েছে", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "ডাউনলোড ব্যর্থ হয়েছে", Toast.LENGTH_LONG).show();
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    // ওয়েবপেজ থেকে আসা ফাইল ফোনের Downloads ফোল্ডারে সেভ করে
    private class DownloadBridge {

        @JavascriptInterface
        public void fail(String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "ফাইল সেভ করা যায়নি", Toast.LENGTH_LONG).show());
        }

        @JavascriptInterface
        public void saveFile(String base64, String name, String mime) {
            try {
                byte[] data = Base64.decode(base64, Base64.DEFAULT);

                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                if (name == null || name.trim().isEmpty()) {
                    String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                    name = "file_" + System.currentTimeMillis()
                            + (ext != null ? "." + ext : "");
                }
                name = name.replaceAll("[\\\\/:*?\"<>|]", "_");

                final Uri savedUri;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    savedUri = getContentResolver()
                            .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (savedUri == null) throw new Exception("insert failed");
                    try (OutputStream os = getContentResolver().openOutputStream(savedUri)) {
                        os.write(data);
                    }
                } else {
                    File dir = Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS);
                    dir.mkdirs();
                    File f = new File(dir, name);
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        fos.write(data);
                    }
                    savedUri = null;
                }

                final String fName = name;
                final String fMime = mime;
                runOnUiThread(() -> showSaved(fName, fMime, savedUri));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "ফাইল সেভ করা যায়নি", Toast.LENGTH_LONG).show());
            }
        }
    }

    private void showSaved(String name, String mime, Uri uri) {
        if (uri == null) {
            Toast.makeText(this, "Downloads ফোল্ডারে সেভ হয়েছে: " + name,
                    Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("ফাইল সেভ হয়েছে")
                .setMessage(name + "\n\nDownloads ফোল্ডারে রাখা হয়েছে।")
                .setPositiveButton("খুলুন", (d, w) -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri, mime);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } catch (Exception e) {
                        Toast.makeText(this, "খোলার জন্য কোনো অ্যাপ নেই। Files অ্যাপের Downloads-এ দেখুন।",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("ঠিক আছে", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_REQ && filePathCallback != null) {
            filePathCallback.onReceiveValue(
                    WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            filePathCallback = null;
        } else {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
