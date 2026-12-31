package com.arise.beat;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {

    public static final String EXTRA_OPEN_VIEW     = "arise_open_view";
    public static final String EXTRA_PLAY_TRACK_ID = "arise_play_track_id";
    public static final String EXTRA_WIDGET_ACTION = "arise_widget_action";

    private static final int FILE_CHOOSER_REQ = 4091;
    private static final int NOTIF_PERM_REQ = 4092;
    private static final String BASE_URL = "https://arisebeat.local/";
    private static final int BG_OBSIDIAN = Color.parseColor("#03060D");

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean pageLoaded = false;
    private Intent pendingWidgetIntent = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        configureWindowColors();
        requestNotificationPermissionIfNeeded();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG_OBSIDIAN);
        root.setFitsSystemWindows(true);

        webView = new KeepAliveWebView(this);
        webView.setBackgroundColor(BG_OBSIDIAN);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                if (pendingWidgetIntent != null) {
                    Intent i = pendingWidgetIntent;
                    pendingWidgetIntent = null;
                    dispatchWidgetIntent(i);
                }
            }
        });
        webView.addJavascriptInterface(new AriseMediaBridge(), "AriseMedia");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                }
                filePathCallback = callback;

                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "audio/*",
                        "audio/mpeg",
                        "audio/mp3",
                        "audio/wav",
                        "audio/x-wav",
                        "audio/ogg",
                        "application/ogg",
                        "audio/mp4",
                        "audio/x-m4a",
                        "audio/aac",
                        "audio/flac",
                        "audio/x-flac",
                        "audio/opus",
                        "audio/webm",
                        "audio/3gpp",
                        "audio/amr"
                });

                try {
                    startActivityForResult(
                            Intent.createChooser(intent, "Select Audio Tracks"),
                            FILE_CHOOSER_REQ
                    );
                    return true;
                } catch (Exception e) {
                    // Fallback to ACTION_GET_CONTENT if ACTION_OPEN_DOCUMENT is unavailable
                    try {
                        Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                        fallback.addCategory(Intent.CATEGORY_OPENABLE);
                        fallback.setType("audio/*");
                        fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                        startActivityForResult(
                                Intent.createChooser(fallback, "Select Audio Tracks"),
                                FILE_CHOOSER_REQ
                        );
                        return true;
                    } catch (Exception e2) {
                        filePathCallback = null;
                        return false;
                    }
                }
            }
        });

        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        setContentView(root);

        MediaPlaybackService.setControlListener((action, value) -> runOnUiThread(() -> {
            if (webView != null) {
                try {
                    webView.onResume();
                    webView.resumeTimers();
                } catch (Throwable ignored) {
                }
                String js = "window.__ariseNativeControl && window.__ariseNativeControl('"
                        + action + "', " + value + ");";
                webView.evaluateJavascript(js, null);
            }
        }));

        pendingWidgetIntent = getIntent();

        String html = readAssetUtf8("arise-beat.html");
        if (html != null && !html.isEmpty()) {
            webView.loadDataWithBaseURL(BASE_URL, html, "text/html", "UTF-8", null);
        } else {
            webView.loadUrl("file:///android_asset/arise-beat.html");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (pageLoaded) {
            dispatchWidgetIntent(intent);
        } else {
            pendingWidgetIntent = intent;
        }
    }

    private void dispatchWidgetIntent(Intent intent) {
        if (intent == null || webView == null) return;
        String view = intent.getStringExtra(EXTRA_OPEN_VIEW);
        String trackId = intent.getStringExtra(EXTRA_PLAY_TRACK_ID);
        String action = intent.getStringExtra(EXTRA_WIDGET_ACTION);

        if (trackId != null && !trackId.isEmpty()) {
            String safeId = trackId.replace("'", "\\'");
            webView.postDelayed(() -> {
                if (webView != null) {
                    webView.evaluateJavascript("window.__ariseNativeControl && window.__ariseNativeControl('playTrack', '" + safeId + "');", null);
                }
            }, 350);
        } else if (view != null && !view.isEmpty()) {
            String safeView = view.replace("'", "\\'");
            webView.postDelayed(() -> {
                if (webView != null) {
                    webView.evaluateJavascript("window.__ariseNativeControl && window.__ariseNativeControl('openView', '" + safeView + "');", null);
                }
            }, 300);
        } else if (action != null && !action.isEmpty()) {
            String safeAct = action.replace("'", "\\'");
            webView.postDelayed(() -> {
                if (webView != null) {
                    webView.evaluateJavascript("window.__ariseNativeControl && window.__ariseNativeControl('" + safeAct + "', 0);", null);
                }
            }, 350);
        }
    }

    private class AriseMediaBridge {
        @JavascriptInterface
        public void syncState(
                String title,
                String artist,
                boolean playing,
                long posMs,
                long durMs,
                float speed,
                String artDataUrl
        ) {
            try {
                if (artDataUrl != null) {
                    MediaPlaybackService.setPendingArtDataUrl(artDataUrl);
                }
                Intent svc = new Intent(MainActivity.this, MediaPlaybackService.class);
                svc.setAction(MediaPlaybackService.ACTION_UPDATE);
                svc.putExtra(MediaPlaybackService.EXTRA_TITLE, title != null ? title : "Arise Beats");
                svc.putExtra(MediaPlaybackService.EXTRA_ARTIST, artist != null ? artist : "Shadow Monarch");
                svc.putExtra(MediaPlaybackService.EXTRA_PLAYING, playing);
                svc.putExtra(MediaPlaybackService.EXTRA_POS_MS, Math.max(0L, posMs));
                svc.putExtra(MediaPlaybackService.EXTRA_DUR_MS, Math.max(0L, durMs));
                svc.putExtra(MediaPlaybackService.EXTRA_SPEED, speed > 0f ? speed : 1.0f);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playing) {
                    try {
                        startForegroundService(svc);
                    } catch (Throwable fgsErr) {
                        startService(svc);
                    }
                } else {
                    startService(svc);
                }
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void syncProgress(boolean playing, long posMs, long durMs) {
            try {
                Intent svc = new Intent(MainActivity.this, MediaPlaybackService.class);
                svc.setAction(MediaPlaybackService.ACTION_PROGRESS);
                svc.putExtra(MediaPlaybackService.EXTRA_PLAYING, playing);
                svc.putExtra(MediaPlaybackService.EXTRA_POS_MS, Math.max(0L, posMs));
                svc.putExtra(MediaPlaybackService.EXTRA_DUR_MS, Math.max(0L, durMs));
                startService(svc);
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void syncWidgetTracks(String quickJson) {
            AriseBeatWidgetProvider.saveQuickTracksAndUpdate(MainActivity.this, quickJson);
        }

        @JavascriptInterface
        public void stopMedia() {
            try {
                Intent svc = new Intent(MainActivity.this, MediaPlaybackService.class);
                svc.setAction(MediaPlaybackService.ACTION_STOP);
                startService(svc);
            } catch (Throwable ignored) {
            }
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(
                            new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            NOTIF_PERM_REQ
                    );
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void configureWindowColors() {
        try {
            Window window = getWindow();
            if (window != null) {
                window.setStatusBarColor(BG_OBSIDIAN);
                window.setNavigationBarColor(BG_OBSIDIAN);
            }
        } catch (Throwable ignored) {
        }
    }

    private String readAssetUtf8(String assetName) {
        try (InputStream is = getAssets().open(assetName);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != FILE_CHOOSER_REQ || filePathCallback == null) {
            return;
        }
        Uri[] results = null;
        if (resultCode == Activity.RESULT_OK && data != null) {
            java.util.ArrayList<Uri> picked = new java.util.ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) picked.add(u);
                }
            } else if (data.getData() != null) {
                picked.add(data.getData());
            }
            if (!picked.isEmpty()) {
                for (Uri u : picked) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Throwable ignored) {
                    }
                }
                results = picked.toArray(new Uri[0]);
            }
        }
        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (webView != null && pageLoaded) {
            webView.evaluateJavascript("window.__ariseBg = false;", null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            try {
                webView.onResume();
                webView.resumeTimers();
                if (pageLoaded) {
                    webView.evaluateJavascript("window.__ariseBg = false;", null);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onStop() {
        if (webView != null && pageLoaded) {
            try {
                webView.evaluateJavascript("window.__ariseBg = true;", null);
            } catch (Throwable ignored) {
            }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        MediaPlaybackService.setControlListener(null);
        try {
            Intent svc = new Intent(this, MediaPlaybackService.class);
            svc.setAction(MediaPlaybackService.ACTION_DETACH_PAUSED);
            startService(svc);
        } catch (Throwable ignored) {
        }
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /**
     * Prevents Android Chromium WebView from freezing AudioContext and evaluateJavascript
     * when the Activity is minimized or the screen turns off, enabling instant playback
     * from Notification Bar / Control Center even after a playlist ends.
     */
    private static class KeepAliveWebView extends WebView {
        public KeepAliveWebView(android.content.Context context) {
            super(context);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            if (visibility != View.GONE && visibility != View.INVISIBLE) {
                super.onWindowVisibilityChanged(visibility);
            } else {
                super.onWindowVisibilityChanged(View.VISIBLE);
            }
        }
    }
}
