package es.ligera.yt;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Reproductor directo (en la propia app) con el player embebido de YouTube.
 * Guarda cada ~5 s la posición del <video> en el historial para «seguir viendo».
 */
public class EmbedActivity extends Activity {

    private static final String TAG = "YTLigera";

    private WebView web;
    private String videoId;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean destroyed;
    private long startMs;

    private final Runnable pollPosition = new Runnable() {
        @Override public void run() {
            if (destroyed || web == null) return;
            try {
                // La página envolvente guarda en window.__t el currentTime que
                // el player anuncia por postMessage (enablejsapi=1).
                web.evaluateJavascript("String(window.__t||0)+'|'+(window.__q||'')", value -> {
                    if (destroyed || value == null) return;
                    try {
                        String s = value.replace("\"", "").trim();
                        String[] parts = s.split("\\|", -1);
                        double cur = Double.parseDouble(parts[0]);
                        if (cur > 0) {
                            HistoryStore.get(EmbedActivity.this)
                                    .savePosition(videoId, Math.round(cur * 1000));
                            if (!pollLogged) {
                                pollLogged = true;
                                Log.i(TAG, "player suena/visto a los "
                                        + (System.currentTimeMillis() - startMs) + " ms, pos "
                                        + Math.round(cur) + "s calidad="
                                        + (parts.length > 1 ? parts[1] : "?"));
                            }
                        }
                    } catch (Exception ignored) { }
                });
            } catch (Exception ignored) { }
            handler.postDelayed(this, 5000);
        }
    };
    private boolean pollLogged;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startMs = System.currentTimeMillis();
        videoId = getIntent().getStringExtra("videoId");
        long resumeSec = getIntent().getLongExtra("resumeSec", 0);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(true); web.setFocusableInTouchMode(true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        // Con el UA por defecto de WebView, el player embebido da «Error 153».
        s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        web.setScrollbarFadingEnabled(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                Log.i(TAG, "embed pageFinished en " + (System.currentTimeMillis() - startMs) + " ms");
            }
        });
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        web.requestFocus();

        if (videoId != null && !videoId.isEmpty()) {
            // Cargar el embed como navegación directa da «Error 153»;
            // se incrusta en una página envolvente con origen/referer propios.
            String src = "https://www.youtube-nocookie.com/embed/" + videoId
                    + "?autoplay=1&rel=0&playsinline=1&enablejsapi=1&vq=hd720"
                    + "&origin=https://www.youtube-nocookie.com"
                    + (resumeSec > 5 ? "&start=" + resumeSec : "");
            String html = "<!doctype html><html><head>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<style>html,body{margin:0;padding:0;background:#000;height:100%}"
                    + "iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style></head><body>"
                    + "<iframe id='p' src='" + src + "' "
                    + "allow='autoplay; encrypted-media; picture-in-picture; fullscreen' "
                    + "allowfullscreen referrerpolicy='strict-origin-when-cross-origin'></iframe>"
                    + "<script>window.__t=0;window.__q='';window.addEventListener('message',function(e){"
                    + "try{var d=typeof e.data==='string'?JSON.parse(e.data):e.data;"
                    + "if(d&&d.info){if(typeof d.info.currentTime==='number'){window.__t=d.info.currentTime;}"
                    + "window.__q=d.info.playbackQuality||d.info.suggestedPlaybackQuality||window.__q;}}"
                    + "catch(x){}});"
                    // Tope de calidad 720p: se repite el comando por si el player ajusta después.
                    + "setInterval(function(){try{document.getElementById('p').contentWindow.postMessage("
                    + "JSON.stringify({event:'command',func:'setPlaybackQuality',args:['hd720']}),'*');}catch(e){}},3000);"
                    + "</script></body></html>";
            web.loadDataWithBaseURL("https://www.youtube-nocookie.com/", html, "text/html", "UTF-8", null);
            handler.postDelayed(pollPosition, 4000);
        }
    }

    @Override protected void onDestroy() {
        destroyed = true;
        handler.removeCallbacks(pollPosition);
        if (web != null) { web.stopLoading(); web.destroy(); }
        super.onDestroy();
    }
}
