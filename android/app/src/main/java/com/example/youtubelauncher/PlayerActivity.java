package com.example.youtubelauncher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import java.util.HashMap;
import java.util.Map;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;

/**
 * Fullscreen in-app player shown OVER the lock screen.
 *
 * A third-party app cannot dismiss a secure (PIN/pattern) keyguard, but it
 * can show its own window on top of it — the same mechanism alarm-clock
 * apps use. This activity plays the configured video there, so playback
 * starts without requiring an unlock; the phone itself stays locked.
 *
 * It is singleTop: a new command while it is on screen replaces the video
 * through onNewIntent instead of stacking another player activity.
 */
public class PlayerActivity extends Activity {

    private static final String TAG = "PlayerActivity";
    public static final String EXTRA_VIDEO_ID = "video_id";

    /** True while the player window is on screen. */
    static volatile boolean active;
    private static volatile PlayerActivity activeActivity;

    private FrameLayout rootView;
    private WebView webView;
    private String currentVideoId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // The whole point of this activity: visible over the keyguard,
        // turns the display on, and never sleeps mid-video.
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String videoId = getIntent().getStringExtra(EXTRA_VIDEO_ID);
        if (videoId == null) {
            finish();
            return;
        }

        rootView = new FrameLayout(this);

        Button close = new Button(this);
        close.setText("✕");
        close.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        int m = Math.round(16 * getResources().getDisplayMetrics().density);
        lp.setMargins(m, m, m, m);
        rootView.addView(close, lp);

        setContentView(rootView);
        loadVideo(videoId);
        activeActivity = this;
        active = true;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String videoId = intent.getStringExtra(EXTRA_VIDEO_ID);
        if (videoId != null && !videoId.equals(currentVideoId)) {
            Log.i(TAG, "Switching to " + videoId);
            loadVideo(videoId);
        }
    }

    /** Closes the player if it is currently on screen. */
    static void dismiss() {
        PlayerActivity activity = activeActivity;
        if (activity != null) {
            activity.runOnUiThread(activity::finish);
        }
    }

    /** Builds the WebView that hosts the YouTube embed for this video. */
    private void loadVideo(String videoId) {
        currentVideoId = videoId;
        if (webView != null) {
            rootView.removeView(webView);
            webView.destroy();
        }

        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        // The embedded player relies on cookies; WebView blocks
        // third-party cookies by default, which breaks playback with
        // "Error 152: This video is unavailable".
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);
        // YouTube's embed rejects the default WebView UA / missing referrer
        // with "Error 153: Video player configuration error".
        settings.setUserAgentString("Mozilla/5.0 (Linux; Android 14; Pixel 9) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 "
                + "Mobile Safari/537.36");
        // Autoplay without a user gesture.
        settings.setMediaPlaybackRequiresUserGesture(false);
        view.setWebChromeClient(new WebChromeClient());

        // Host our own tiny iframe page under a genuine HTTPS origin.
        // YouTube rejects both a synthetic document on youtube.com
        // (Error 152) and its own embed page loaded directly with no
        // referrer (Error 153). A real page on a third-party origin
        // satisfies both checks, just like the iframe hosts used by
        // WebView YouTube libraries.
        final String pageUrl = "https://appassets.androidplatform.net/player.html";
        final String origin = "https://appassets.androidplatform.net";
        final String html = "<!DOCTYPE html><html><head>"
                + "<link rel=\"icon\" href=\"data:,\">"
                + "<meta name=\"viewport\" content=\"width=device-width,"
                + "initial-scale=1\"><style>html,body{margin:0;height:100%;"
                + "background:#000;overflow:hidden}iframe{border:0;width:100%;"
                + "height:100%}</style></head><body>"
                + "<iframe src=\"https://www.youtube.com/embed/"
                + Uri.encode(videoId) + "?autoplay=1&playsinline=1"
                + "&origin=" + Uri.encode(origin)
                + "&widget_referrer=" + Uri.encode(origin + "/")
                + "\" allow=\"autoplay; encrypted-media; fullscreen\""
                + " allowfullscreen></iframe></body></html>";

        view.setWebViewClient(new WebViewClient() {
            private boolean triedWatchPage;

            @Override
            public void onReceivedError(WebView web, WebResourceRequest request,
                                        WebResourceError error) {
                Log.e(TAG, "Resource error: " + request.getUrl()
                        + " main=" + request.isForMainFrame() + " — "
                        + error.getDescription() + " (" + error.getErrorCode() + ")");
                if (!triedWatchPage && request.isForMainFrame()) {
                    triedWatchPage = true;
                    Map<String, String> h = new HashMap<>();
                    h.put("Referer", "https://www.youtube.com/");
                    web.loadUrl("https://www.youtube.com/watch?v=" + videoId
                            + "&autoplay=1", h);
                }
            }
        });
        view.loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", null);
        rootView.addView(view, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView = view;
    }

    @Override
    protected void onDestroy() {
        active = false;
        activeActivity = null;
        super.onDestroy();
    }
}
