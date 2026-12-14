package es.ligera.yt;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String TAG = "YTLigera";
    private static final String API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final int BG = Color.parseColor("#0F0F0F");
    private static final int SURFACE = Color.parseColor("#212121");
    private static final int ACCENT = Color.parseColor("#FF2A2A");
    private static final int MUTED = Color.parseColor("#AAAAAA");

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbCache;

    private FrameLayout root;
    private LinearLayout homeScreen, resultsScreen, detailScreen;
    private LinearLayout homeRows, resultsRows, relatedRow;
    private TextView statusView, resultsTitle, detailTitle, detailMeta, detailChannel;
    private ImageView detailImage;
    private EditText searchBox;
    private final Deque<View> backStack = new ArrayDeque<>();
    private final Deque<View> focusStack = new ArrayDeque<>();
    private VideoItem currentDetail;
    private HistoryStore history;
    private android.content.SharedPreferences prefs;
    private Button qualityButton;
    private static final String[] Q_LABELS = {"Automática", "2160p (4K)", "1080p", "720p", "480p", "360p"};
    private static final String[] Q_VALUES = {"auto", "highres", "hd1080", "hd720", "large", "medium"};

    private String qualityValue() { return prefs == null ? "auto" : prefs.getString("quality", "auto"); }

    private String qualityLabel() {
        String v = qualityValue();
        for (int i = 0; i < Q_VALUES.length; i++) if (Q_VALUES[i].equals(v)) return Q_LABELS[i];
        return "Automática";
    }

    private void pickQuality() {
        int checked = 0;
        for (int i = 0; i < Q_VALUES.length; i++) if (Q_VALUES[i].equals(qualityValue())) checked = i;
        new android.app.AlertDialog.Builder(this)
                .setTitle("Calidad de vídeo (se recuerda)")
                .setSingleChoiceItems(Q_LABELS, checked, null)
                .setPositiveButton("OK", (d, w) -> {
                    int sel = ((android.app.AlertDialog) d).getListView().getCheckedItemPosition();
                    if (sel >= 0) {
                        prefs.edit().putString("quality", Q_VALUES[sel]).apply();
                        qualityButton.setText("Calidad: " + Q_LABELS[sel]);
                        Log.i(TAG, "calidad guardada: " + Q_VALUES[sel]);
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private volatile java.util.Set<String> watchedIds = new HashSet<>();
    private boolean historyDirty;
    private boolean loadingHome;

    public MainActivity() {
        thumbCache = new LruCache<String, Bitmap>(12 * 1024) {
            @Override protected int sizeOf(String k, Bitmap b) { return Math.max(1, b.getByteCount() / 1024); }
        };
    }

    // ---------- datos ----------
    static class VideoItem {
        String id, title = "", channel = "", meta = "";
    }

    static class YT {
        static JSONObject post(String path, JSONObject payload) throws Exception {
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://www.youtube.com/youtubei/v1/" + path + "?key=" + API_KEY + "&prettyPrint=false").openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000); c.setReadTimeout(15000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120 Safari/537.36");
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(body); }
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close(); c.disconnect();
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        }

        static JSONObject ctx() throws Exception {
            JSONObject client = new JSONObject()
                    .put("clientName", "WEB").put("clientVersion", "2.20240610.09.00")
                    .put("hl", "es").put("gl", "ES").put("platform", "DESKTOP");
            return new JSONObject().put("client", client);
        }

        static List<VideoItem> search(String q) throws Exception {
            JSONObject p = new JSONObject().put("context", ctx()).put("query", q).put("params", "EgIQAQ%3D%3D");
            List<VideoItem> out = collect(post("search", p));
            if (out.isEmpty()) {
                p.remove("params");
                out = collect(post("search", p));
            }
            return out;
        }

        static List<VideoItem> next(String videoId) throws Exception {
            JSONObject p = new JSONObject().put("context", ctx()).put("videoId", videoId);
            List<VideoItem> out = collect(post("next", p));
            out.removeIf(v -> v.id.equals(videoId));
            return out;
        }

        static List<VideoItem> collect(JSONObject root) {
            List<VideoItem> out = new ArrayList<>();
            walk(root, out, new HashSet<>());
            return out;
        }

        private static void walk(Object node, List<VideoItem> out, Set<String> seen) {
            if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                if (o.has("videoRenderer")) {
                    VideoItem v = fromVideoRenderer(o.optJSONObject("videoRenderer"));
                    if (v != null && seen.add(v.id)) out.add(v);
                } else if (o.has("lockupViewModel")) {
                    VideoItem v = fromLockup(o.optJSONObject("lockupViewModel"));
                    if (v != null && seen.add(v.id)) out.add(v);
                }
                Iterator<String> it = o.keys();
                while (it.hasNext()) walk(o.opt(it.next()), out, seen);
            } else if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) walk(a.opt(i), out, seen);
            }
        }

        private static String textOf(JSONObject o) {
            if (o == null) return "";
            if (o.has("simpleText")) return o.optString("simpleText");
            JSONArray runs = o.optJSONArray("runs");
            if (runs == null) return o.optString("content");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) sb.append(runs.optJSONObject(i).optString("text"));
            return sb.toString();
        }

        private static VideoItem fromVideoRenderer(JSONObject v) {
            if (v == null) return null;
            String id = v.optString("videoId");
            if (TextUtils.isEmpty(id)) return null;
            VideoItem it = new VideoItem();
            it.id = id;
            it.title = textOf(v.optJSONObject("title"));
            it.channel = textOf(v.optJSONObject("ownerText"));
            if (TextUtils.isEmpty(it.channel)) it.channel = textOf(v.optJSONObject("longBylineText"));
            List<String> parts = new ArrayList<>();
            String views = textOf(v.optJSONObject("viewCountText"));
            String when = textOf(v.optJSONObject("publishedTimeText"));
            String len = textOf(v.optJSONObject("lengthText"));
            if (!views.isEmpty()) parts.add(views);
            if (!when.isEmpty()) parts.add(when);
            if (!len.isEmpty()) parts.add(len);
            it.meta = TextUtils.join(" • ", parts);
            return it;
        }

        private static VideoItem fromLockup(JSONObject v) {
            if (v == null) return null;
            String id = v.optString("contentId");
            JSONObject meta = v.optJSONObject("metadata");
            JSONObject lm = meta == null ? null : meta.optJSONObject("lockupMetadataViewModel");
            String title = lm == null ? "" : lm.optJSONObject("title") == null ? ""
                    : lm.optJSONObject("title").optString("content");
            if (TextUtils.isEmpty(id)) {
                try {
                    JSONArray src = v.optJSONObject("contentImage").optJSONObject("thumbnailViewModel")
                            .optJSONObject("image").optJSONArray("sources");
                    String u = src.optJSONObject(0).optString("url");
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("/vi/([A-Za-z0-9_-]{11})/").matcher(u);
                    if (m.find()) id = m.group(1);
                } catch (Exception ignored) { }
            }
            if (TextUtils.isEmpty(id) || TextUtils.isEmpty(title)) return null;
            VideoItem it = new VideoItem();
            it.id = id; it.title = title;
            return it;
        }
    }

    // ---------- miniaturas ----------
    private void loadThumb(String videoId, ImageView iv, boolean hq) {
        String url = "https://i.ytimg.com/vi/" + videoId + "/" + (hq ? "hqdefault" : "mqdefault") + ".jpg";
        Bitmap cached = thumbCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setTag(url);
        io.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(15000);
                InputStream in = c.getInputStream();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(in, null, o);
                in.close();
                int target = hq ? 640 : 480;
                int sample = 1;
                while (o.outWidth / (sample * 2) > target && sample < 8) sample *= 2;
                HttpURLConnection c2 = (HttpURLConnection) new URL(url).openConnection();
                c2.setConnectTimeout(15000); c2.setReadTimeout(15000);
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap b = BitmapFactory.decodeStream(c2.getInputStream(), null, o2);
                if (b != null) {
                    thumbCache.put(url, b);
                    main.post(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(b); });
                }
            } catch (Exception e) {
                Log.w(TAG, "thumb " + videoId + ": " + e.getMessage());
            }
        });
    }

    // ---------- UI helpers ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable rounded(int fill, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private void focusStyle(View v) {
        v.setBackground(rounded(SURFACE, Color.TRANSPARENT, 0, 10));
        v.setOnFocusChangeListener((view, hasFocus) -> view.setBackground(
                rounded(SURFACE, hasFocus ? ACCENT : Color.TRANSPARENT, hasFocus ? 3 : 0, 10)));
    }

    private TextView text(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sizeSp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private View card(VideoItem v, int wDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true); card.setClickable(true);
        int pad = dp(8);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(wDp), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(14);
        card.setLayoutParams(lp);
        focusStyle(card);

        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp - 16), dp((wDp - 16) * 9 / 16)));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(Color.parseColor("#181818"));
        loadThumb(v.id, iv, false);
        card.addView(iv);

        TextView title = text(v.title, 14, Color.WHITE, false);
        title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(wDp - 16), ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(8);
        title.setLayoutParams(tp);
        card.addView(title);

        if (!v.channel.isEmpty() || !v.meta.isEmpty() || watchedIds.contains(v.id)) {
            String sub = v.channel.isEmpty() ? v.meta : (v.meta.isEmpty() ? v.channel : v.channel + " • " + v.meta);
            if (watchedIds.contains(v.id)) sub = "✓ Visto" + (sub.isEmpty() ? "" : " • " + sub);
            TextView meta = text(sub, 11, MUTED, false);
            meta.setMaxLines(1); meta.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(wDp - 16), ViewGroup.LayoutParams.WRAP_CONTENT);
            mp.topMargin = dp(3);
            meta.setLayoutParams(mp);
            card.addView(meta);
        }
        card.setOnClickListener(x -> playDirect(v));
        card.setOnLongClickListener(x -> { openDetail(v); return true; });
        return card;
    }

    private Button bigButton(String label, View.OnClickListener cb) {
        Button b = new Button(this);
        b.setText(label); b.setTextSize(16); b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackground(rounded(SURFACE, Color.TRANSPARENT, 0, 10));
        b.setOnFocusChangeListener((view, hasFocus) -> view.setBackground(
                rounded(hasFocus ? ACCENT : SURFACE, Color.TRANSPARENT, 0, 10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(260), dp(52));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        b.setOnClickListener(cb);
        return b;
    }

    private void hideIme() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        } catch (Exception ignored) { }
    }

    private void show(View screen, View focusTarget) {
        if (!(focusTarget instanceof EditText)) hideIme();
        if (currentVisible() != null && currentVisible() != screen) {
            backStack.push(currentVisible());
            focusStack.push(getCurrentFocus());
        }
        for (View s : new View[]{homeScreen, resultsScreen, detailScreen}) s.setVisibility(s == screen ? View.VISIBLE : View.GONE);
        if (focusTarget != null) focusTarget.post(() -> focusTarget.requestFocus());
    }

    private View currentVisible() {
        if (homeScreen.getVisibility() == View.VISIBLE) return homeScreen;
        if (resultsScreen.getVisibility() == View.VISIBLE) return resultsScreen;
        if (detailScreen.getVisibility() == View.VISIBLE) return detailScreen;
        return null;
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && !backStack.isEmpty()) {
            View prev = backStack.pop();
            View f = focusStack.isEmpty() ? null : focusStack.pop();
            for (View s : new View[]{homeScreen, resultsScreen, detailScreen}) s.setVisibility(s == prev ? View.VISIBLE : View.GONE);
            if (f != null) f.post(f::requestFocus);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------- pantallas ----------
    private LinearLayout screenBase() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(BG);
        l.setPadding(dp(40), dp(24), dp(40), dp(24));
        return l;
    }

    private void buildHome() {
        homeScreen = screenBase();
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView logoPlay = text("▶ ", 26, ACCENT, true);
        header.addView(logoPlay);
        header.addView(text("YT Ligera", 26, Color.WHITE, true));

        searchBox = new EditText(this);
        searchBox.setHint("Buscar en YouTube");
        searchBox.setHintTextColor(MUTED);
        searchBox.setTextColor(Color.WHITE);
        searchBox.setTextSize(17);
        searchBox.setSingleLine(true);
        searchBox.setBackground(rounded(SURFACE, Color.TRANSPARENT, 0, 10));
        searchBox.setPadding(dp(16), dp(10), dp(16), dp(10));
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout.LayoutParams sb = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sb.leftMargin = dp(28);
        searchBox.setLayoutParams(sb);
        searchBox.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch(searchBox.getText().toString().trim());
                return true;
            }
            return false;
        });
        header.addView(searchBox);

        Button go = bigButton("Buscar", x -> doSearch(searchBox.getText().toString().trim()));
        LinearLayout.LayoutParams gp = (LinearLayout.LayoutParams) go.getLayoutParams();
        gp.width = dp(130); gp.leftMargin = dp(12); gp.topMargin = 0;
        go.setLayoutParams(gp);
        header.addView(go);

        qualityButton = bigButton("Calidad: " + qualityLabel(), x -> pickQuality());
        LinearLayout.LayoutParams qp = (LinearLayout.LayoutParams) qualityButton.getLayoutParams();
        qp.width = dp(240); qp.leftMargin = dp(12); qp.topMargin = 0;
        qualityButton.setLayoutParams(qp);
        header.addView(qualityButton);
        homeScreen.addView(header);

        statusView = text("Cargando inicio…", 13, MUTED, false);
        LinearLayout.LayoutParams st = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        st.topMargin = dp(10);
        statusView.setLayoutParams(st);
        homeScreen.addView(statusView);

        ScrollView sv = new ScrollView(this);
        homeRows = new LinearLayout(this);
        homeRows.setOrientation(LinearLayout.VERTICAL);
        sv.addView(homeRows);
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svp.topMargin = dp(6);
        sv.setLayoutParams(svp);
        homeScreen.addView(sv);
        root.addView(homeScreen);
    }

    private static String fmtPos(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    @Override protected void onResume() {
        super.onResume();
        if (historyDirty && !loadingHome && homeRows != null) {
            historyDirty = false;
            homeRows.removeAllViews();
            loadHome();
        }
    }

    @SuppressWarnings("unchecked")
    private void loadHome() {
        loadingHome = true;
        String[][] presets = {
                {"Tendencias hoy", "tendencias hoy España"},
                {"Noticias", "noticias hoy España"},
                {"Música", "música popular 2026"},
                {"Deportes", "deportes hoy"},
                {"Tecnología", "tecnología novedades"},
        };
        int[] pending = {presets.length};
        boolean[] focusedOnce = {false};
        int[] insertAt = {0};
        long t0 = System.currentTimeMillis();
        Runnable focusFirst = () -> {
            if (!focusedOnce[0]) {
                focusedOnce[0] = true;
                hideIme();
                View f = findFirstFocusable(homeRows);
                if (f != null) f.post(f::requestFocus);
            }
        };
        // Sugerencias desde el historial local (sin red salvo relacionados).
        io.execute(() -> {
            List<HistoryStore.Entry> recent = history.recent(14);
            List<String> topChannels = history.topChannels(1);
            String lastId = recent.isEmpty() ? null : recent.get(0).id;
            String lastTitle = recent.isEmpty() ? "" : recent.get(0).title;
            main.post(() -> {
                if (!recent.isEmpty()) {
                    List<VideoItem> items = new ArrayList<>();
                    for (HistoryStore.Entry e : recent) {
                        VideoItem v = new VideoItem();
                        v.id = e.id; v.title = e.title; v.channel = e.channel;
                        v.meta = e.lastPosMs > 5000 ? "visto hasta " + fmtPos(e.lastPosMs) : e.meta;
                        items.add(v);
                    }
                    homeRows.addView(makeRow("Seguir viendo", items, 14), insertAt[0]++);
                    statusView.setText("OK = reproducir · mantener OK = ficha y relacionados");
                    focusFirst.run();
                }
            });
            if (lastId != null) {
                try {
                    List<VideoItem> rel = YT.next(lastId);
                    List<VideoItem> finRel = rel;
                    main.post(() -> {
                        if (!finRel.isEmpty()) {
                            String t = lastTitle.length() > 42 ? lastTitle.substring(0, 42) + "…" : lastTitle;
                            homeRows.addView(makeRow("Porque has visto «" + t + "»", finRel, 12), insertAt[0]++);
                            focusFirst.run();
                        }
                    });
                } catch (Exception e) { Log.w(TAG, "sugerencia: " + e.getMessage()); }
            }
            if (!topChannels.isEmpty()) {
                try {
                    List<VideoItem> ch = YT.search(topChannels.get(0) + " vídeos");
                    List<VideoItem> finCh = ch;
                    main.post(() -> {
                        if (!finCh.isEmpty()) {
                            homeRows.addView(makeRow("Más de " + topChannels.get(0), finCh, 12), insertAt[0]++);
                            focusFirst.run();
                        }
                    });
                } catch (Exception e) { Log.w(TAG, "canal: " + e.getMessage()); }
            }
        });
        for (int i = 0; i < presets.length; i++) {
            final String label = presets[i][0];
            final String q = presets[i][1];
            io.execute(() -> {
                List<VideoItem> items;
                try { items = YT.search(q); }
                catch (Exception e) { items = new ArrayList<>(); Log.w(TAG, q + ": " + e.getMessage()); }
                List<VideoItem> fin = items;
                main.post(() -> {
                    if (!fin.isEmpty()) {
                        View row = makeRow(label, fin, 12);
                        homeRows.addView(row);
                        statusView.setText("OK = reproducir · mantener OK = ficha y relacionados");
                        focusFirst.run();
                    }
                    if (--pending[0] == 0) {
                        loadingHome = false;
                        long secs = (System.currentTimeMillis() - t0) / 1000;
                        statusView.setText("OK = reproducir · mantener OK = ficha · inicio cargado en " + secs + " s");
                        if (!focusedOnce[0]) searchBox.requestFocus();
                        Log.i(TAG, "inicio cargado en " + (System.currentTimeMillis() - t0) + " ms");
                    }
                });
            });
        }
    }

    private View findFirstFocusable(View v) {
        if (v.isFocusable()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findFirstFocusable(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private View makeRow(String title, List<VideoItem> items, int maxItems) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(18);
        col.setLayoutParams(cp);
        TextView h = text(title, 19, Color.WHITE, true);
        col.addView(h);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int n = Math.min(items.size(), maxItems);
        for (int i = 0; i < n; i++) row.addView(card(items.get(i), 300));
        hsv.addView(row);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(10);
        hsv.setLayoutParams(hp);
        col.addView(hsv);
        return col;
    }

    private void doSearch(String q) {
        if (q == null || q.trim().isEmpty()) return;
        resultsTitle.setText("Resultados para «" + q + "»");
        resultsRows.removeAllViews();
        statusView.setText("Buscando…");
        show(resultsScreen, null);
        long t0 = System.currentTimeMillis();
        io.execute(() -> {
            List<VideoItem> items;
            try { items = YT.search(q); }
            catch (Exception e) { items = new ArrayList<>(); Log.w(TAG, "search: " + e.getMessage()); }
            List<VideoItem> fin = items;
            main.post(() -> {
                resultsRows.removeAllViews();
                if (fin.isEmpty()) {
                    resultsRows.addView(text("Sin resultados. Revisa tu conexión.", 15, MUTED, false));
                    return;
                }
                int cols = 3, w = 300;
                for (int i = 0; i < fin.size(); i += cols) {
                    LinearLayout r = new LinearLayout(this);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    for (int j = i; j < Math.min(i + cols, fin.size()); j++) r.addView(card(fin.get(j), w));
                    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rp.topMargin = dp(14);
                    r.setLayoutParams(rp);
                    resultsRows.addView(r);
                }
                Log.i(TAG, "search '" + q + "' " + fin.size() + " en " + (System.currentTimeMillis() - t0) + " ms");
                View f = findFirstFocusable(resultsRows);
                if (f != null) f.post(f::requestFocus);
            });
        });
    }

    private void buildResults() {
        resultsScreen = screenBase();
        resultsTitle = text("", 22, Color.WHITE, true);
        resultsScreen.addView(resultsTitle);
        ScrollView sv = new ScrollView(this);
        resultsRows = new LinearLayout(this);
        resultsRows.setOrientation(LinearLayout.VERTICAL);
        sv.addView(resultsRows);
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svp.topMargin = dp(12);
        sv.setLayoutParams(svp);
        resultsScreen.addView(sv);
        resultsScreen.setVisibility(View.GONE);
        root.addView(resultsScreen);
    }

    private Button playButtonRef;

    private void buildDetail() {
        detailScreen = screenBase();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        detailImage = new ImageView(this);
        detailImage.setBackgroundColor(Color.parseColor("#181818"));
        detailImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        detailImage.setLayoutParams(new LinearLayout.LayoutParams(dp(560), dp(315)));
        top.addView(detailImage);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.leftMargin = dp(24);
        info.setLayoutParams(ip);
        detailTitle = text("", 22, Color.WHITE, true);
        detailTitle.setMaxLines(3);
        detailTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(detailTitle);
        detailChannel = text("", 15, Color.WHITE, false);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chp.topMargin = dp(8);
        detailChannel.setLayoutParams(chp);
        info.addView(detailChannel);
        detailMeta = text("", 13, MUTED, false);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(4);
        detailMeta.setLayoutParams(mp);
        info.addView(detailMeta);

        playButtonRef = bigButton("▶  Reproducir", x -> { if (currentDetail != null) playDirect(currentDetail); });
        info.addView(playButtonRef);
        Button officialBtn = bigButton("Abrir en la app oficial", x -> { if (currentDetail != null) playOfficial(currentDetail.id); });
        info.addView(officialBtn);
        Button moreChannel = bigButton("Más del canal", x -> {
            if (currentDetail != null && !currentDetail.channel.isEmpty()) doSearch(currentDetail.channel + " vídeos");
        });
        info.addView(moreChannel);
        top.addView(info);
        col.addView(top);

        TextView rel = text("A continuación y relacionados", 19, Color.WHITE, true);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(22);
        rel.setLayoutParams(rp);
        col.addView(rel);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        relatedRow = new LinearLayout(this);
        relatedRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(relatedRow);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(10);
        hsv.setLayoutParams(hp);
        col.addView(hsv);

        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        sv.setLayoutParams(svp);
        detailScreen.addView(sv);
        detailScreen.setVisibility(View.GONE);
        root.addView(detailScreen);
    }

    private void openDetail(VideoItem v) {
        currentDetail = v;
        detailImage.setImageBitmap(null);
        detailImage.setTag(null);
        loadThumb(v.id, detailImage, true);
        detailTitle.setText(v.title);
        detailChannel.setText(v.channel);
        detailMeta.setText(v.meta);
        relatedRow.removeAllViews();
        show(detailScreen, playButtonRef);
        io.execute(() -> {
            List<VideoItem> items;
            try { items = YT.next(v.id); }
            catch (Exception e) { items = new ArrayList<>(); Log.w(TAG, "next: " + e.getMessage()); }
            List<VideoItem> fin = items;
            main.post(() -> {
                if (currentDetail != v) return;
                relatedRow.removeAllViews();
                for (int i = 0; i < Math.min(fin.size(), 16); i++) relatedRow.addView(card(fin.get(i), 280));
                if (fin.isEmpty()) relatedRow.addView(text("Sin relacionados.", 14, MUTED, false));
            });
        });
    }

    /** Reproduce aquí mismo (player embebido) y recuerda el vídeo en el historial. */
    private void playDirect(VideoItem v) {
        if (v == null) return;
        long resumeSec = 0;
        try {
            resumeSec = history.resumePositionMs(v.id) / 1000;
            history.record(v.id, v.title, v.channel, v.meta);
            java.util.Set<String> s = new HashSet<>(watchedIds);
            s.add(v.id);
            watchedIds = s;
        } catch (Exception e) {
            Log.w(TAG, "history: " + e.getMessage());
        }
        historyDirty = true;
        Intent emb = new Intent(this, EmbedActivity.class);
        emb.putExtra("videoId", v.id);
        emb.putExtra("resumeSec", resumeSec);
        emb.putExtra("prefQ", qualityValue());
        startActivity(emb);
    }

    /** Respaldo: abre el vídeo en la app oficial de YouTube TV. */
    private void playOfficial(String videoId) {
        long t0 = System.currentTimeMillis();
        try {
            if (currentDetail != null && videoId.equals(currentDetail.id)) {
                history.record(videoId, currentDetail.title, currentDetail.channel, currentDetail.meta);
                historyDirty = true;
            }
        } catch (Exception ignored) { }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + videoId));
            i.setPackage("com.google.android.youtube.tv");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) != null) {
                startActivity(i);
                Log.i(TAG, "play delega oficial " + videoId + " en " + (System.currentTimeMillis() - t0) + " ms");
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "delegar falló: " + e.getMessage());
        }
        VideoItem v = new VideoItem(); v.id = videoId;
        playDirect(v);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        history = HistoryStore.get(this);
        prefs = getSharedPreferences("prefs", MODE_PRIVATE);
        io.execute(() -> watchedIds = history.watchedIds());
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);
        buildHome();
        buildResults();
        buildDetail();
        homeScreen.setVisibility(View.VISIBLE);
        loadHome();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
