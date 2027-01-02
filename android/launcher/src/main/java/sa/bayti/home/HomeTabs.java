package sa.bayti.home;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The tabs in the middle of the top bar: «الرئيسية» (the home screen itself), «أفلام» and «مسلسلات» (src/tabs.html, rows from TMDB
 * with the owner's own key) and «يومي» (the screensaver's page as a board of every card, #board=1). Which of the last three show, and
 * the TMDB key, come from the screensaver's settings (its ConfigProvider .../home). With only «الرئيسية» left there is no tab row.
 * Without a key «أفلام» and «مسلسلات» are dimmed and the remote passes them by.
 *
 * Each of the three has a WebView of its own (Page), loaded once, a moment after the home screen is up, and kept: changing the tab is one
 * soft fade from a page that is drawn to another that is drawn. A page that is not ready yet is waited for under the one on screen, so
 * there is never an empty screen between two tabs. Hidden pages are paused, and let go when the TV runs low on memory (loaded again when
 * their tab opens). The page shown has the remote while the focus is in it, and gives it back to the tab row through window.Bayti (Up
 * from its first row).
 */
final class HomeTabs {
    static final Uri HOME = Uri.parse("content://sa.bayti.screensaver.config/home");
    private static final String FONTS = "https://raw.githubusercontent.com/HMubaireek/bayti-tv/master/assets/fonts/";
    private static final String PHOTOS = "https://raw.githubusercontent.com/HMubaireek/bayti-tv/master/photos/";
    static final String HOME_TAB = "home";
    private static final int FADE_MS = 300, DWELL_MS = 120;   // the fade; how long the focus stops on a tab before it opens
    private static final int WAIT_MS = 4000;                  // a page that is not ready by then is shown as it is
    private static final int FIRST_MS = 3500, NEXT_MS = 2500; // the pages load one by one after the home screen
    private static final String[][] ALL = {{HOME_TAB, "الرئيسية"}, {"movies", "أفلام"}, {"shows", "مسلسلات"}, {"today", "يومي"}};

    /** What the home screen does when the tab changes, and where the focus goes down from the tab row. */
    interface Host {
        void showHome(boolean home);
        void covered(boolean by);   // a page covers the home screen whole: it need not be drawn
        void downFromTabs();
        String fragment();   // the screensaver's settings, for «يومي»
        String digits();     // hindi or latin, for the TMDB pages
    }

    private final Activity a;
    private final Host host;
    private final Typeface bold, regular;
    private final TabRow row;
    private final List<TextView> views = new ArrayList<>();
    private final List<String> keys = new ArrayList<>();
    private final FrameLayout webBox;
    private final Map<String, Page> pages = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ComponentCallbacks2 memory;
    private int turn;          // counts the tab changes: an older one's fade or wait ends nothing
    private int loads;
    private boolean paused;
    private String current = HOME_TAB, tmdb = "", feed = "", shown = "", board = "";

    HomeTabs(Activity a, Host host, Typeface bold, Typeface regular, FrameLayout webBox) {
        this.a = a;
        this.host = host;
        this.bold = bold;
        this.regular = regular;
        this.webBox = webBox;
        row = new TabRow(a);
        row.setGravity(Gravity.CENTER);
        row.setClipChildren(false);
        memory = new ComponentCallbacks2() {
            @Override public void onTrimMemory(int level) {
                // not UI_HIDDEN: that is every app opened from the home screen
                if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) letGo();
            }
            @Override public void onLowMemory() { letGo(); }
            @Override public void onConfigurationChanged(Configuration c) { }
        };
        a.registerComponentCallbacks(memory);
    }

    /** The tab row, for the top bar. */
    View row() { return row; }

    List<TextView> views() { return views; }

    boolean any() { return views.size() > 1; }

    String current() { return current; }

    /** The tab view of the tab shown now, for the focus coming back up. */
    View currentView() {
        int i = keys.indexOf(current);
        return i < 0 ? null : views.get(i);
    }

    /** onResume: read the settings; true when the tabs changed (the focus wiring has to be done again). */
    boolean refresh() {
        String tabs = "movies,shows,today", key = "", lists = "", app = "auto";
        try (Cursor c = a.getContentResolver().query(HOME, null, null, null, null)) {
            if (c != null && c.getColumnIndex("tabs") == 0 && c.moveToFirst()) {
                tabs = c.getString(0) == null ? "" : c.getString(0);
                key = c.getString(1) == null ? "" : c.getString(1);
                int t = c.getColumnIndex("title_app");
                if (t >= 0 && c.getString(t) != null) app = c.getString(t);
                int f = c.getColumnIndex("title_feed");
                if (f >= 0 && c.getString(f) != null) lists = c.getString(f);
                int b = c.getColumnIndex("board");
                board = b >= 0 && c.getString(b) != null && c.getString(b).matches("[a-z,]*") ? c.getString(b) : "";
            }
        } catch (RuntimeException ignored) {
            // an older screensaver app: every tab, no key
        }
        titleApp = resolveApp(app);
        String sig = tabs + "|" + (key.isEmpty() ? "" : "k");
        boolean keyChanged = !key.equals(tmdb) || !lists.equals(feed);
        tmdb = key;
        feed = lists;
        if (keyChanged) for (Page p : pages.values()) if (!"today".equals(p.key)) p.loaded = null;   // a new key or other lists: the page again
        if (sig.equals(shown)) return false;
        shown = sig;
        build(tabs);
        return true;
    }

    private void build(String tabs) {
        row.removeAllViews();
        views.clear();
        keys.clear();
        List<String> on = new ArrayList<>();
        Collections.addAll(on, tabs.split(","));
        for (String[] t : ALL) {
            if (!HOME_TAB.equals(t[0]) && !on.contains(t[0])) continue;
            keys.add(t[0]);
            views.add(tab(t[0], t[1]));
        }
        if (views.size() <= 1) { row.setVisibility(View.GONE); if (!HOME_TAB.equals(current)) select(HOME_TAB); return; }
        row.setVisibility(View.VISIBLE);
        for (int i = 0; i < views.size(); i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(34));
            if (i > 0) p.setMarginStart(dp(6));
            row.addView(views.get(i), p);
        }
        if (!keys.contains(current)) select(HOME_TAB);
        paint();
    }

    // «فتح العناوين في»: the apps a title can open in at its own page, {setting, package, name}; auto = the first installed
    private static final String[][] TITLE_APPS = {{"nuvio", "com.nuvio.tv", "Nuvio"}, {"stremio", "com.stremio.one", "Stremio"}};
    private String[] titleApp;   // {setting, package, name} of the app chosen and installed, or null: no «شاهد في …» button

    private String[] resolveApp(String setting) {
        for (String[] t : TITLE_APPS) {
            if (!"auto".equals(setting) && !t[0].equals(setting)) continue;
            try { a.getPackageManager().getPackageInfo(t[1], 0); return t; }
            catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        }
        return null;
    }

    /** The title's own page in the chosen app: Nuvio's nuvio://meta (its IMDb id, else its TMDB id), Stremio's stremio:///detail. */
    private void watch(String kind, String tmdbId, String imdbId) {
        String[] app = titleApp;
        if (app == null) return;
        boolean tv = "tv".equals(kind);
        boolean imdb = imdbId != null && imdbId.matches("tt\\d{3,12}");
        String link = null;
        if ("nuvio".equals(app[0])) {
            link = "nuvio://meta?type=" + (tv ? "series" : "movie") + (imdb ? "&id=" + imdbId : tmdbId.matches("\\d{1,10}") ? "&tmdb=" + tmdbId : "");
            if (!imdb && !tmdbId.matches("\\d{1,10}")) link = null;
        } else if ("stremio".equals(app[0]) && imdb) {
            link = "stremio:///detail/" + (tv ? "series" : "movie") + "/" + imdbId;
        }
        if (link != null) {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app[1]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (RuntimeException ignored) {
                // an older version without the link: the app itself
            }
        }
        Intent open = a.getPackageManager().getLeanbackLaunchIntentForPackage(app[1]);
        if (open == null) open = a.getPackageManager().getLaunchIntentForPackage(app[1]);
        if (open != null) a.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private boolean enabled(String key) { return !("movies".equals(key) || "shows".equals(key)) || !tmdb.isEmpty(); }

    private TextView tab(String key, String label) {
        TextView t = new TextView(a);
        t.setId(View.generateViewId());
        t.setText(label);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        boolean on = enabled(key);
        // as wide as its bold name from the start: the row does not move when a tab is chosen
        TextPaint wide = new TextPaint(t.getPaint());
        wide.setTypeface(bold);
        t.setMinWidth((int) Math.ceil(wide.measureText(label)) + dp(33));
        t.setFocusable(on);
        t.setAlpha(on ? 1f : .35f);
        t.setOnClickListener(v -> { select(key); if (!HOME_TAB.equals(key)) focusPage(); else host.downFromTabs(); });
        // the tab under the focus is the one shown, a moment after the focus stops on it (passing over a tab does not load its page)
        final Runnable show = () -> { if (t.hasFocus() && !key.equals(current)) select(key); };
        t.setOnFocusChangeListener((v, has) -> {
            paint();
            v.removeCallbacks(show);
            if (has) v.postDelayed(show, DWELL_MS);
        });
        return t;
    }

    /** the tab shown: bold and white over a faint pill; the one with the focus: a light pill. There is one pill, and it moves (TabRow) */
    private void paint() {
        int at = keys.indexOf(current);
        boolean focused = false;
        for (int i = 0; i < views.size(); i++) if (views.get(i).hasFocus()) { at = i; focused = true; }
        for (int i = 0; i < views.size(); i++) {
            TextView t = views.get(i);
            boolean sel = keys.get(i).equals(current);
            t.setTextColor(focused && i == at ? 0xFF14110C : sel ? Color.WHITE : 0xB3FFFFFF);
            t.setTypeface(sel || focused && i == at ? bold : regular);
        }
        row.pill(at < 0 ? null : views.get(at), focused ? 0xF2F3EBD9 : 0x26FFFFFF);
    }

    /** The tabs, and the pill behind them that glides from one to the next. */
    private final class TabRow extends LinearLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private View target;
        private float left, right, fromL, fromR;
        private int color, fromC, toC;
        private ValueAnimator anim;

        TabRow(Context c) { super(c); }

        void pill(View to, int c) {
            if (to == target && c == toC) return;
            boolean jump = target == null || to == null || to.getWidth() == 0 || right <= left;
            target = to;
            toC = c;
            if (anim != null) anim.cancel();
            if (jump) { settle(); return; }
            fromL = left; fromR = right; fromC = color;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(FADE_MS);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(v -> {
                if (target == null) return;
                float k = (float) v.getAnimatedValue();   // the target is read again each time: the row may have been laid out since
                left = fromL + (target.getLeft() - fromL) * k;
                right = fromR + (target.getRight() - fromR) * k;
                color = (int) new ArgbEvaluator().evaluate(k, fromC, toC);
                invalidate();
            });
            anim.start();
        }

        private void settle() {
            left = target == null ? 0 : target.getLeft();
            right = target == null ? 0 : target.getRight();
            color = toC;
            invalidate();
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (anim == null || !anim.isRunning()) settle();
        }

        @Override protected void dispatchDraw(Canvas c) {
            if (right > left) {
                paint.setColor(color);
                c.drawRoundRect(left, 0, right, getHeight(), dp(17), dp(17), paint);
            }
            super.dispatchDraw(c);
        }
    }

    /** Shows that tab: «الرئيسية» uncovers the home screen, any other fades its page over what is on screen. */
    void select(String key) {
        if (!keys.contains(key) || !enabled(key)) key = HOME_TAB;
        boolean same = key.equals(current);
        Page before = pages.get(current);
        current = key;
        paint();
        boolean home = HOME_TAB.equals(key);
        host.showHome(home);
        if (same && (home ? webBox.getVisibility() != View.VISIBLE : before != null && before.ready && before.want().equals(before.loaded))) return;
        final int mine = ++turn;
        if (before != null && !same) before.js("window.baytiActive&&baytiActive(false)");
        if (home) {
            host.covered(false);
            fadeOutAll(mine);
            return;
        }
        Page p = page(key);
        p.load();
        webBox.setVisibility(View.VISIBLE);
        if (!paused) p.web.onResume();
        // on top, unless it is still on screen under a page that is fading (then that one fades away over it)
        if (p.web.getVisibility() != View.VISIBLE || p.web.getAlpha() == 0f) {
            p.web.setAlpha(0f);
            p.web.setVisibility(View.VISIBLE);
            p.web.bringToFront();
        }
        p.js("window.baytiShow&&baytiShow()");
        p.whenDrawn(mine, () -> {
            fadeOutAbove(p);
            p.web.animate().alpha(1f).setDuration(FADE_MS).withEndAction(() -> {
                if (mine != turn) return;
                for (Page o : pages.values()) if (o != p) o.hide();
                host.covered(true);
            }).start();
        });
    }

    private void fadeOutAbove(Page p) {
        int at = webBox.indexOfChild(p.web);
        for (Page o : pages.values())
            if (o != p && o.web.getVisibility() == View.VISIBLE && webBox.indexOfChild(o.web) > at) o.web.animate().alpha(0f).setDuration(FADE_MS).withEndAction(null).start();
    }

    /** Every page fades away, and the home screen under them is there. */
    private void fadeOutAll(int mine) {
        for (Page o : pages.values())
            if (o.web.getVisibility() == View.VISIBLE) o.web.animate().alpha(0f).setDuration(FADE_MS).withEndAction(null).start();
        handler.postDelayed(() -> {
            if (mine != turn) return;
            for (Page o : pages.values()) o.hide();
            webBox.setVisibility(View.GONE);
        }, FADE_MS + 30);
    }

    private Page page(String key) {
        Page p = pages.get(key);
        if (p == null) pages.put(key, p = new Page(key));
        return p;
    }

    /** The pages not loaded yet, one at a time while the home screen is up, so that the first visit to a tab is a fade too. */
    private final Runnable warmUp = new Runnable() {
        @Override public void run() {
            if (paused || !roomy()) return;
            for (String k : keys) {
                if (HOME_TAB.equals(k) || !enabled(k)) continue;
                Page p = pages.get(k);
                if (p != null && p.loaded != null) continue;
                if (p == null) p = page(k);
                if (webBox.getVisibility() != View.VISIBLE) webBox.setVisibility(View.INVISIBLE);   // laid out, so the page has its size
                p.load();
                handler.postDelayed(this, NEXT_MS);
                return;
            }
        }
    };

    private boolean roomy() {
        ActivityManager am = (ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null || am.isLowRamDevice()) return false;
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(m);
        return !m.lowMemory && m.availMem > m.threshold + (200L << 20);
    }

    /** The TV is short of memory: only the page on screen is kept. */
    private void letGo() {
        handler.removeCallbacks(warmUp);
        for (Page p : new ArrayList<>(pages.values())) if (!p.key.equals(current) && p.web.getVisibility() != View.VISIBLE) p.destroy();
    }

    /** The remote into the tab's page. */
    void focusPage() {
        Page p = pages.get(current);
        if (p == null || p.web.getVisibility() != View.VISIBLE) return;
        p.web.requestFocus();
        p.js("window.baytiActive&&baytiActive(true)");
    }

    /** Back: the page's own first (it closes its details), else from the page to the tab row, else from another tab to «الرئيسية». */
    boolean back() {
        if (HOME_TAB.equals(current)) return false;
        Page p = pages.get(current);
        if (p != null && p.web.hasFocus()) {
            p.web.evaluateJavascript("window.baytiBack?baytiBack():false", r -> {
                if (!"true".equals(r)) toTabs();
            });
            return true;
        }
        select(HOME_TAB);
        View v = currentView();
        if (v != null) v.requestFocus();
        return true;
    }

    void toTabs() {
        Page p = pages.get(current);
        if (p != null) p.js("window.baytiActive&&baytiActive(false)");
        View v = currentView();
        if (v != null) v.requestFocus();
    }

    void pause() {
        paused = true;
        handler.removeCallbacks(warmUp);
        for (Page p : pages.values()) p.web.onPause();
    }

    void resume() {
        paused = false;
        Page p = pages.get(current);
        if (p != null) p.web.onResume();
        handler.removeCallbacks(warmUp);
        handler.postDelayed(warmUp, FIRST_MS);
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
        a.unregisterComponentCallbacks(memory);
        for (Page p : new ArrayList<>(pages.values())) p.destroy();
    }

    /** One tab's page and its WebView. */
    private final class Page {
        final String key;
        final WebView web;
        String loaded;        // the settings it was loaded with; null: to be loaded (again)
        boolean ready;        // its document has finished loading
        private Runnable then;

        Page(String key) {
            this.key = key;
            web = makeWeb(this);
            web.setBackgroundColor(0xFF0B0B0C);
            web.setVisibility(View.INVISIBLE);
            webBox.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));
        }

        String want() { return key + "|" + tmdb.length() + "|" + host.digits() + "|" + ("today".equals(key) ? host.fragment() + board : ""); }

        void load() {
            String want = want();
            if (want.equals(loaded)) return;
            loaded = want;
            ready = false;
            // a query of its own each time: a link that differs only after # does not load the page again
            String q = "?" + key + (++loads) + "#";
            web.onResume();
            web.loadUrl("today".equals(key)
                ? "file:///android_asset/web/tv.html" + q + (host.fragment() == null ? "" : host.fragment()) + "&board=1"
                    + (board.isEmpty() ? "" : "&boardcards=" + board)
                : "file:///android_asset/web/tabs.html" + q + "kind=" + ("shows".equals(key) ? "tv" : "movie") + "&digits=" + host.digits());
        }

        void finished() {
            ready = true;
            Runnable r = then;
            then = null;
            if (r != null) r.run();
            else if (web.getVisibility() != View.VISIBLE) web.onPause();   // loaded ahead of its tab
        }

        /** Runs it once the page has loaded and what it shows now is ready to draw; after WAIT_MS at the latest. Once, and only for that turn. */
        void whenDrawn(int mine, Runnable show) {
            final boolean[] done = {false};
            Runnable once = () -> { if (!done[0] && mine == turn) { done[0] = true; show.run(); } };
            Runnable draw = () -> web.postVisualStateCallback(mine, new WebView.VisualStateCallback() {
                @Override public void onComplete(long id) { once.run(); }
            });
            if (ready) draw.run(); else then = draw;
            handler.postDelayed(once, ready ? 350 : WAIT_MS);
        }

        void js(String code) { web.evaluateJavascript(code, null); }

        void hide() {
            web.animate().cancel();
            web.setVisibility(View.INVISIBLE);
            web.setAlpha(1f);
            if (ready) web.onPause();
        }

        void destroy() {
            pages.remove(key);
            web.animate().cancel();
            webBox.removeView(web);
            web.destroy();
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private WebView makeWeb(Page page) {
        WebView web = new WebView(a) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                // Back is the activity's (HomeTabs.back asks the page first); every other key is the page's
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return false;
                return super.dispatchKeyEvent(e);
            }
        };
        web.setFocusable(true);
        web.setDefaultFocusHighlightEnabled(false);   // else Android lays a grey tint over the whole page while it has the remote
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        web.addJavascriptInterface(new Bridge(), "Bayti");
        web.setWebViewClient(new WebViewClient() {
            // «يومي» is the screensaver's page: it asks GitHub for its fonts, answered from the APK as for the home card
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith(PHOTOS)) {   // the photos behind «يومي»'s cards
                    String name = u.substring(PHOTOS.length());
                    if (name.matches("[A-Za-z0-9_-]+\\.jpg")) {
                        try { return new WebResourceResponse("image/jpeg", null, a.getAssets().open("board/" + name)); }
                        catch (java.io.IOException ignored) { }
                    }
                }
                if (u.startsWith(FONTS)) {
                    String name = u.substring(FONTS.length());
                    if (name.matches("[A-Za-z0-9_-]+\\.woff2")) {
                        try {
                            return new WebResourceResponse("font/woff2", null, 200, "OK",
                                Collections.singletonMap("Access-Control-Allow-Origin", "*"), a.getAssets().open("fonts/" + name));
                        } catch (java.io.IOException ignored) { }
                    }
                }
                return super.shouldInterceptRequest(v, r);
            }

            @Override public void onPageFinished(WebView v, String url) { if (pages.get(page.key) == page) page.finished(); }

            // the system ended the process that draws the pages (memory): they go, and the home screen stays
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                boolean shown = page.key.equals(current), inside = v.hasFocus();
                if (pages.get(page.key) == page) page.destroy();
                if (shown) {
                    select(HOME_TAB);
                    if (inside && currentView() != null) currentView().requestFocus();
                }
                return true;
            }
        });
        web.setOnFocusChangeListener((v, has) -> {
            if (has) web.evaluateJavascript("window.baytiActive&&baytiActive(true)", null);
        });
        return web;
    }

    /** window.Bayti in the tab pages */
    private final class Bridge {
        @JavascriptInterface public String key() { return tmdb; }
        /** the address of the owner's own lists, or "" */
        @JavascriptInterface public String feed() { return feed; }
        /** the name on the «شاهد في …» button, or "" for none */
        @JavascriptInterface public String appName() { String[] t = titleApp; return t == null ? "" : t[2]; }
        @JavascriptInterface public void watch(String kind, String tmdbId, String imdbId) {
            a.runOnUiThread(() -> HomeTabs.this.watch(kind, tmdbId == null ? "" : tmdbId, imdbId));
        }
        @JavascriptInterface public void toTabs() { a.runOnUiThread(HomeTabs.this::toTabs); }
        /**
         * a YouTube trailer, in the TV's YouTube app; without it, in what answers YouTube links (SmartTube). By its web address:
         * YouTube for TV opens on vnd.youtube:ID but goes on with what it played last, not that video (seen on a Sony, Android 12)
         */
        @JavascriptInterface public void trailer(String id) {
            if (id == null || !id.matches("[A-Za-z0-9_-]{6,20}")) return;
            a.runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    a.startActivity(new Intent(i).setPackage("com.google.android.youtube.tv"));
                } catch (RuntimeException e) {
                    try { a.startActivity(i); } catch (RuntimeException ignored) { }
                }
            });
        }
    }

    private int dp(float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
}
