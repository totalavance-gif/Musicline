package com.daniel.musicpipe;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.view.ViewOutlineProvider;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.net.Uri;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Collections;
import java.util.Comparator;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * musicLINE: interfaz oscura tipo app de música (sin marca ni recursos de
 * YouTube Music) con búsqueda y audio reales vía NewPipeExtractor.
 */
public class MainActivity extends Activity implements PlaybackService.Listener {
    // Identidad musicLINE v2.6.0: negro con verde (variantes verdes en Ajustes).
    private static int BG = Color.parseColor("#000000");
    private static int SURFACE = Color.parseColor("#0C1410");
    private static int SURFACE2 = Color.parseColor("#14211A");
    private static int TEXT = Color.parseColor("#FFFFFF");
    private static int MUTED = Color.parseColor("#A7C4B2");
    private static int ACCENT = Color.parseColor("#00E676");
    private static int ACCENT2 = Color.parseColor("#00C853");

    private static final String[] CATEGORIES = {
            "Todas", "Música", "Podcasts", "Audiolibros"
    };
    private static final String[] CATEGORY_QUERIES = {
            "éxitos música mexicana 2026", "éxitos música mexicana 2026",
            "podcast en español episodios populares", "audiolibro completo en español"
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private Downloads downloads;

    private TextView sectionTitle;
    private TextView statusText;
    private ProgressBar progress;
    private ListView listView;
    private SongAdapter adapter;
    private LinearLayout chipsRow;
    private HorizontalScrollView chipsScroll;
    private LinearLayout searchRow;
    private EditText searchInput;
    private TextView navHome, navSearch, navLibrary, navCreate;
    private final java.util.List<TextView> chipViews = new ArrayList<>();
    private int homeChip = 0;
    private int homeToken = 0;
    private List<Row> homeRows = new ArrayList<>();
    private List<Song> homeListen = new ArrayList<>();
    private List<Song> homeTrend = new ArrayList<>();
    private List<Song> homeRhythm = new ArrayList<>();
    private TextView onlyDownloadedBtn;
    private WaveView headerWave;
    private TextView greetingView;
    private EqView miniEq;
    private ScrollView lyricsScroll;
    private int lastLyricsIdx = -1;
    private final java.util.HashSet<Integer> animatedRows = new java.util.HashSet<>();
    private WaveView fullWave;
    private String downloadFilterText = "";
    private int downloadStateFilter = -1; // -1 todas, 3 listas, 0-2/4 pendientes, 5 dañadas
    private int mode = 0; // 0 inicio, 1 buscar, 2 biblioteca

    private List<Song> currentResults = new ArrayList<>();
    private List<Row> libraryRows = new ArrayList<>();
    private static class Row {
        String kind; // header, action, song, playlist
        String label; String section; Song song; int playlistIndex = -1;
        String subtitle; List<Song> songs;
        Row(String kind, String label, String section) {
            this.kind = kind; this.label = label; this.section = section;
        }
        static Row song(Song song, String section) {
            Row r = new Row("song", song.title, section); r.song = song; return r;
        }
    }
    private String currentQueryLabel = "";

    // Mini reproductor
    private LinearLayout miniPlayer;
    private ImageView miniCover;
    private TextView miniTitle, miniArtist, miniPlayBtn;

    // Reproductor grande
    private LinearLayout fullPlayer;
    private ImageView fullCover;
    private TextView fullTitle, fullArtist, fullPlayBtn, favBtn;
    private TextView shuffleBtn, repeatBtn, sleepBtn, downloadBtn, addPlaylistBtn, lyricsBtn;
    private TextView queueBtn, speedBtn, fullSource;
    private LinearLayout queuePage;
    private LinearLayout queueList;
    private LinearLayout lyricsPage;
    private TextView lyricsTitle, lyricsBody;
    private Lyrics.Result currentLyrics;
    private String lyricsForUrl = "";
    private SeekBar seekBar;
    private TextView timeNow, timeTotal;
    private boolean seeking = false;

    private int searchToken = 0;
    private final Runnable debouncedSearch = () -> {
        if (mode == 1 && !store.onlyDownloaded()) doSearchFromInput();
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateProgressUi();
            main.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        applyThemeVariant(store.themeVariant());
        downloads = Downloads.get(this);
        downloads.setListener(() -> {
            adapter.notifyDataSetChanged();
            refreshDownloadBtn();
        });
        PlaybackService.ensureExtractor();
        setContentView(buildUi());
        PlaybackService.setListener(this);
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        if (store.hasSession()) ensureService();
        showHome();
        if (store.onlyDownloaded()) {
            showOnlyDownloaded("Solo descargadas");
        } else {
            loadHomeFeed();
        }
        handleIncomingIntent(getIntent());
        Updater.checkAutomatically(this, store);
        SyncManager.syncAutomatically(this, store);
        SyncManager.autoBackupIfDue(this, store);
    }

    @Override
    protected void onResume() {
        super.onResume();
        PlaybackService.setListener(this);
        main.removeCallbacks(ticker);
        main.post(ticker);
        refreshGreeting();
        refreshPlayerUi();
        if (mode == 2) showLibrary();
        SyncManager.syncAutomatically(this, store);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(ticker);
        SyncManager.syncAutomatically(this, store);
    }

    // ================= UI =================
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void applyThemeVariant(int variant) {
        BG = Color.parseColor("#000000");
        TEXT = Color.parseColor("#FFFFFF");
        switch (variant) {
            case 1: // Verde neón
                SURFACE = Color.parseColor("#061208"); SURFACE2 = Color.parseColor("#0C2412");
                MUTED = Color.parseColor("#9BE8B4"); ACCENT = Color.parseColor("#39FF7A");
                ACCENT2 = Color.parseColor("#00E676"); break;
            case 2: // Verde bosque
                SURFACE = Color.parseColor("#0A1710"); SURFACE2 = Color.parseColor("#13261B");
                MUTED = Color.parseColor("#93B8A2"); ACCENT = Color.parseColor("#2ECC71");
                ACCENT2 = Color.parseColor("#1E9E57"); break;
            case 3: // Menta
                SURFACE = Color.parseColor("#0B1512"); SURFACE2 = Color.parseColor("#17302A");
                MUTED = Color.parseColor("#B7E4D2"); ACCENT = Color.parseColor("#7CF2C0");
                ACCENT2 = Color.parseColor("#34D399"); break;
            default: // Negro y verde (principal)
                SURFACE = Color.parseColor("#0C1410"); SURFACE2 = Color.parseColor("#14211A");
                MUTED = Color.parseColor("#A7C4B2"); ACCENT = Color.parseColor("#00E676");
                ACCENT2 = Color.parseColor("#00C853"); break;
        }
    }

    /** Saludo principal: solo Buenos días / Buenas tardes / Buenas noches. */
    static String greetingForHour(int hour) {
        if (hour >= 6 && hour < 12) return "Buenos días";
        if (hour >= 12 && hour < 20) return "Buenas tardes";
        return "Buenas noches";
    }

    private void refreshGreeting() {
        if (greetingView == null) return;
        greetingView.setText(greetingForHour(
                Calendar.getInstance().get(Calendar.HOUR_OF_DAY)));
        greetingView.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable gradient(int c1, int c2, int radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable cardBg() {
        GradientDrawable g = gradient(SURFACE, Color.parseColor("#050807"), 22);
        g.setStroke(dp(1), Color.parseColor("#1E3A2A"));
        return g;
    }

    private void roundClip(View v, final int radiusDp) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        dp(radiusDp));
            }
        });
    }

    /** Onda «Líne»: barras morado/cian que se mueven al reproducir. */
    private class WaveView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing = false;
        private long startedAt = 0;
        WaveView() {
            super(MainActivity.this);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
        void setPlaying(boolean value) {
            if (playing != value) {
                playing = value;
                startedAt = System.currentTimeMillis();
                invalidate();
            }
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int bars = 28;
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float step = w / bars;
            paint.setStrokeWidth(Math.max(2f, step * 0.42f));
            long now = System.currentTimeMillis();
            for (int i = 0; i < bars; i++) {
                double phase = playing
                        ? (now - startedAt) / 240.0 + i * 0.55 : i * 0.55;
                double amp = playing
                        ? 0.25 + 0.7 * Math.abs(Math.sin(phase)
                                * Math.cos(phase * 0.37))
                        : 0.18 + 0.12 * Math.abs(Math.sin(i * 0.8));
                float barH = (float) (h * amp);
                float x = step * i + step / 2f;
                paint.setColor(i % 3 == 0 ? ACCENT2 : ACCENT);
                canvas.drawLine(x, (h - barH) / 2f, x, (h + barH) / 2f, paint);
            }
            if (playing && store != null && !store.reduceAnimations()) postInvalidateDelayed(90);
        }
    }

    /** Ecualizador chico de 5 barras: baila al reproducir, se congela en pausa. */
    private class EqView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing = false;
        private long startedAt = 0;
        EqView() { super(MainActivity.this); paint.setStrokeCap(Paint.Cap.ROUND); }
        void setPlaying(boolean value) {
            if (playing != value) { playing = value; startedAt = System.currentTimeMillis(); invalidate(); }
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int bars = 5; float step = w / bars;
            paint.setStrokeWidth(Math.max(2f, step * 0.45f));
            paint.setColor(ACCENT);
            long now = System.currentTimeMillis();
            boolean animate = playing && store != null && !store.reduceAnimations();
            for (int i = 0; i < bars; i++) {
                double phase = animate ? (now - startedAt) / 200.0 + i * 0.9 : i * 0.9;
                double amp = animate ? 0.3 + 0.65 * Math.abs(Math.sin(phase))
                        : 0.35 + 0.3 * Math.abs(Math.sin(i * 1.1));
                float barH = (float) (h * amp);
                float x = step * i + step / 2f;
                canvas.drawLine(x, h - barH, x, h, paint);
            }
            if (animate) postInvalidateDelayed(90);
        }
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(gradient(Color.parseColor("#02120A"), BG, 0));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Encabezado tipo inicio: nombre musicLINE en morado + chips (sin Premium)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(12), dp(8), dp(8));
        TextView brand = text("♪ musicLINE", 28, TEXT, true);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(2), dp(8), dp(6), dp(8));
        brand.setContentDescription("musicLINE. Tocar para ajustes y actualizaciones");
        brand.setOnClickListener(v -> avatarMenu());
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brandLp.rightMargin = dp(8);
        header.addView(brand, brandLp);

        chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(0, dp(2), dp(12), dp(2));
        for (int i = 0; i < CATEGORIES.length; i++) {
            final int idx = i;
            TextView chip = text(CATEGORIES[i], 15, TEXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(18), dp(10), dp(18), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(10);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> selectHomeChip(idx));
            chipViews.add(chip);
            chipsRow.addView(chip);
        }
        chipsScroll.addView(chipsRow);
        header.addView(chipsScroll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        onlyDownloadedBtn = text("⬇", 16, MUTED, true);
        onlyDownloadedBtn.setGravity(Gravity.CENTER);
        onlyDownloadedBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        onlyDownloadedBtn.setContentDescription("Solo descargadas");
        onlyDownloadedBtn.setOnClickListener(v -> toggleOnlyDownloaded());
        header.addView(onlyDownloadedBtn);
        col.addView(header);
        headerWave = new WaveView();
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(26));
        waveLp.setMargins(dp(16), 0, dp(16), dp(2));
        col.addView(headerWave, waveLp);
        greetingView = text(greetingForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)),
                30, TEXT, true);
        greetingView.setPadding(dp(16), dp(8), dp(16), dp(0));
        col.addView(greetingView);
        refreshChips();

        // Buscador (visible en modo Buscar)
        searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(dp(16), dp(4), dp(16), dp(8));
        searchInput = new EditText(this);
        searchInput.setHint("Buscar canciones o artistas");
        searchInput.setHintTextColor(MUTED);
        searchInput.setTextColor(TEXT);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setBackground(rounded(SURFACE2, 24));
        searchInput.setPadding(dp(16), dp(10), dp(16), dp(10));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable editable) {
                main.removeCallbacks(debouncedSearch);
                String q = editable.toString().trim();
                if (mode == 1 && !store.onlyDownloaded() && q.length() >= 3) {
                    main.postDelayed(debouncedSearch, 450);
                }
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearchFromInput();
                return true;
            }
            return false;
        });
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button go = new Button(this);
        go.setText("Buscar");
        go.setTextColor(Color.BLACK);
        go.setBackground(rounded(ACCENT, 24));
        go.setOnClickListener(v -> doSearchFromInput());
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = dp(8);
        searchRow.addView(go, goLp);
        col.addView(searchRow);

        sectionTitle = text("", 26, TEXT, true);
        sectionTitle.setPadding(dp(16), dp(4), dp(16), dp(2));
        col.addView(sectionTitle);

        statusText = text("", 14, MUTED, false);
        statusText.setPadding(dp(16), dp(2), dp(16), dp(6));
        col.addView(statusText);

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        LinearLayout progressWrap = new LinearLayout(this);
        progressWrap.setGravity(Gravity.CENTER);
        progressWrap.addView(progress);
        col.addView(progressWrap);

        listView = new ListView(this);
        listView.setBackgroundColor(Color.TRANSPARENT);
        listView.setPadding(dp(4), 0, dp(4), dp(6));
        listView.setClipToPadding(false);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        adapter = new SongAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> onRowClicked(position));
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (mode == 2 && position < libraryRows.size()) {
                Row r = libraryRows.get(position);
                if ("playlist".equals(r.kind)) { playlistMenu(r.playlistIndex); return true; }
                if ("song".equals(r.kind)) { songMenu(r.song); return true; }
            } else if (mode == 0 && position < homeRows.size()) {
                Row r = homeRows.get(position);
                if ("song".equals(r.kind)) { songMenu(r.song); return true; }
            } else if (mode == 1 && position < currentResults.size()) {
                songMenu(currentResults.get(position));
                return true;
            }
            return false;
        });
        col.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Mini reproductor
        miniPlayer = buildMiniPlayer();
        col.addView(miniPlayer);

        // Navegación inferior
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(cardBg());
        nav.setPadding(dp(6), dp(8), dp(6), dp(10));
        LinearLayout.LayoutParams navWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navWrapLp.setMargins(dp(14), dp(2), dp(14), dp(12));
        nav.setLayoutParams(navWrapLp);
        navHome = navItem("⌂\nInicio", v -> showHome());
        navSearch = navItem("⌕\nBuscar", v -> showSearch());
        navLibrary = navItem("▦\nTu biblioteca", v -> showLibrary());
        navCreate = navItem("＋\nCrear", v -> createPlaylistDialog(null));
        nav.addView(navHome, navLp());
        nav.addView(navSearch, navLp());
        nav.addView(navLibrary, navLp());
        nav.addView(navCreate, navLp());
        col.addView(nav);

        root.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fullPlayer = buildFullPlayer();
        fullPlayer.setVisibility(View.GONE);
        root.addView(fullPlayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        lyricsPage = buildLyricsPage();
        lyricsPage.setVisibility(View.GONE);
        root.addView(lyricsPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        queuePage = buildQueuePage();
        queuePage.setVisibility(View.GONE);
        root.addView(queuePage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshOnlyDownloadedBtn();
        return root;
    }

    private LinearLayout.LayoutParams navLp() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private TextView navItem(String label, View.OnClickListener click) {
        TextView t = text(label, 12, MUTED, false);
        t.setLineSpacing(0, 1.15f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(7), dp(4), dp(7));
        t.setOnClickListener(click);
        return t;
    }

    private LinearLayout buildMiniPlayer() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable miniBg = gradient(Color.parseColor("#0A1F14"), Color.parseColor("#000000"), 30);
        miniBg.setStroke(dp(1), ACCENT);
        bar.setBackground(miniBg);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.setMargins(dp(14), dp(4), dp(14), dp(6));
        bar.setLayoutParams(barLp);
        bar.setVisibility(View.GONE);

        miniCover = new ImageView(this);
        miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCover.setBackground(rounded(SURFACE, 24));
        roundClip(miniCover, 24);
        bar.addView(miniCover, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        miniTitle = text("", 15, TEXT, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniArtist = text("", 13, MUTED, false);
        miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(miniTitle);
        texts.addView(miniArtist);
        bar.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        miniEq = new EqView();
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(dp(34), dp(24));
        eqLp.setMargins(dp(2), 0, dp(2), 0);
        bar.addView(miniEq, eqLp);
        TextView prev = controlBtn("⏮", 22);
        prev.setOnClickListener(v -> { ensureService(); PlaybackService s = PlaybackService.get(); if (s != null) s.previous(); });
        bar.addView(prev);
        miniPlayBtn = controlBtn("▶", 26);
        miniPlayBtn.setOnClickListener(v -> { ensureService(); PlaybackService s = PlaybackService.get(); if (s != null) s.togglePlayPause(); });
        bar.addView(miniPlayBtn);
        TextView next = controlBtn("⏭", 22);
        next.setOnClickListener(v -> { ensureService(); PlaybackService s = PlaybackService.get(); if (s != null) s.next(); });
        bar.addView(next);

        bar.setOnClickListener(v -> {
            fullPlayer.setVisibility(View.VISIBLE);
            refreshPlayerUi();
        });
        // Gesto: deslizar el mini reproductor cambia de canción sin tapar los botones.
        final float[] downX = new float[1];
        bar.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                downX[0] = event.getX();
                return false;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float dx = event.getX() - downX[0];
                if (Math.abs(dx) > dp(64)) {
                    ensureService();
                    PlaybackService svc = PlaybackService.get();
                    if (svc != null) { if (dx < 0) svc.next(); else svc.previous(); }
                    return true;
                }
            }
            return false;
        });
        return bar;
    }

    private TextView controlBtn(String symbol, int sp) {
        TextView t = text(symbol, sp, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        return t;
    }

    private LinearLayout buildFullPlayer() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(gradient(Color.parseColor("#000000"),
                Color.parseColor("#06351E"), 0));
        page.setPadding(dp(24), dp(16), dp(24), dp(24));

        TextView close = text("⌄  REPRODUCIENDO", 15, MUTED, true);
        close.setPadding(0, dp(4), 0, dp(12));
        close.setOnClickListener(v -> fullPlayer.setVisibility(View.GONE));
        page.addView(close);

        fullCover = new ImageView(this);
        fullCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fullCover.setBackground(rounded(SURFACE2, 28));
        roundClip(fullCover, 28);
        int size = Math.min(getResources().getDisplayMetrics().widthPixels - dp(48), dp(340));
        LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(size, size);
        coverLp.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(fullCover, coverLp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(0, dp(20), 0, 0);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        fullTitle = text("", 20, TEXT, true);
        fullTitle.setMaxLines(2);
        fullTitle.setEllipsize(TextUtils.TruncateAt.END);
        fullArtist = text("", 15, MUTED, false);
        fullArtist.setSingleLine(true);
        fullArtist.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(fullTitle);
        texts.addView(fullArtist);
        fullSource = text("", 13, ACCENT2, true);
        texts.addView(fullSource);
        titleRow.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        favBtn = controlBtn("♡", 28);
        favBtn.setOnClickListener(v -> toggleFavoriteCurrent());
        titleRow.addView(favBtn);
        page.addView(titleRow);
        fullWave = new WaveView();
        LinearLayout.LayoutParams fullWaveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        fullWaveLp.setMargins(0, dp(14), 0, 0);
        page.addView(fullWave, fullWaveLp);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        seekBar.setPadding(0, dp(18), 0, dp(2));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) {
                    PlaybackService s = PlaybackService.get();
                    if (s != null && s.durationMs() > 0) {
                        timeNow.setText(fmtTime(s.durationMs() * p / 1000));
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                PlaybackService s = PlaybackService.get();
                if (s != null && s.durationMs() > 0) {
                    s.seekTo(s.durationMs() * sb.getProgress() / 1000);
                }
            }
        });
        page.addView(seekBar);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        timeNow = text("0:00", 13, MUTED, false);
        timeTotal = text("0:00", 13, MUTED, false);
        timeTotal.setGravity(Gravity.END);
        times.addView(timeNow, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        times.addView(timeTotal, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        page.addView(times);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(16), 0, 0);
        TextView prev = controlBtn("⏮", 34);
        prev.setOnClickListener(v -> { PlaybackService s = PlaybackService.get(); if (s != null) s.previous(); });
        fullPlayBtn = controlBtn("▶", 44);
        fullPlayBtn.setBackground(rounded(Color.WHITE, 40));
        fullPlayBtn.setTextColor(Color.BLACK);
        fullPlayBtn.setPadding(dp(22), dp(10), dp(22), dp(10));
        fullPlayBtn.setOnClickListener(v -> { PlaybackService s = PlaybackService.get(); if (s != null) s.togglePlayPause(); });
        TextView next = controlBtn("⏭", 34);
        next.setOnClickListener(v -> { PlaybackService s = PlaybackService.get(); if (s != null) s.next(); });
        controls.addView(prev);
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        playLp.setMargins(dp(20), 0, dp(20), 0);
        controls.addView(fullPlayBtn, playLp);
        controls.addView(next);
        page.addView(controls);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        row1.setPadding(0, dp(14), 0, 0);
        shuffleBtn = smallAction("⇄ Aleatorio");
        shuffleBtn.setOnClickListener(v -> {
            PlaybackService svc = PlaybackService.get();
            if (svc != null) {
                svc.setShuffle(!svc.isShuffle());
                Toast.makeText(this, svc.isShuffle() ? "Aleatorio activado" : "Aleatorio apagado",
                        Toast.LENGTH_SHORT).show();
            }
            refreshPlayerUi();
        });
        repeatBtn = smallAction("↻ Repetir");
        repeatBtn.setOnClickListener(v -> {
            PlaybackService svc = PlaybackService.get();
            if (svc != null) svc.setRepeatMode((svc.repeatMode() + 1) % 3);
            refreshPlayerUi();
        });
        sleepBtn = smallAction("☾ Dormir");
        sleepBtn.setOnClickListener(v -> showSleepDialog());
        row1.addView(shuffleBtn); row1.addView(repeatBtn); row1.addView(sleepBtn);
        page.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);
        row2.setPadding(0, dp(8), 0, 0);
        downloadBtn = smallAction("⬇ Descargar");
        downloadBtn.setOnClickListener(v -> {
            PlaybackService svc = PlaybackService.get();
            if (svc != null && svc.currentSong() != null) toggleDownload(svc.currentSong());
        });
        addPlaylistBtn = smallAction("＋ Playlist");
        addPlaylistBtn.setOnClickListener(v -> {
            PlaybackService svc = PlaybackService.get();
            if (svc != null && svc.currentSong() != null) addToPlaylistDialog(svc.currentSong());
        });
        lyricsBtn = smallAction("♫ Letra");
        lyricsBtn.setOnClickListener(v -> openLyrics());
        row2.addView(downloadBtn); row2.addView(addPlaylistBtn); row2.addView(lyricsBtn);
        page.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER);
        row3.setPadding(0, dp(8), 0, 0);
        queueBtn = smallAction("☰ Cola");
        queueBtn.setOnClickListener(v -> showQueue());
        speedBtn = smallAction("1x Velocidad");
        speedBtn.setOnClickListener(v -> showSpeedDialog());
        row3.addView(queueBtn);
        row3.addView(speedBtn);
        page.addView(row3);
        return page;
    }

    // ================= Modos =================
    private void setNavColors() {
        TextView[] items = {navHome, navSearch, navLibrary};
        for (int i = 0; i < items.length; i++) {
            boolean active = mode == i;
            items[i].setTextColor(active ? Color.BLACK : MUTED);
            items[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            items[i].setBackground(active ? rounded(ACCENT, 24) : null);
        }
        if (navCreate != null) { navCreate.setTextColor(MUTED); navCreate.setBackground(null); }
        refreshGreeting();
    }

    private void refreshChips() {
        for (int i = 0; i < chipViews.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean active = i == homeChip;
            chip.setBackground(active ? rounded(ACCENT, 24) : cardBg());
            chip.setTextColor(active ? Color.BLACK : TEXT);
        }
    }

    private void selectHomeChip(int idx) {
        homeChip = idx;
        refreshChips();
        if (mode != 0) mode = 0;
        searchRow.setVisibility(View.GONE);
        sectionTitle.setVisibility(View.GONE);
        statusText.setVisibility(View.GONE);
        setNavColors();
        loadHomeFeed();
    }

    private void avatarMenu() {
        String[] items = {"Ajustes de descarga y audio", "Buscar actualizaciones",
                store.onlyDownloaded() ? "Apagar Solo descargadas" : "Solo descargadas",
                "Acerca de musicLINE"};
        new AlertDialog.Builder(this)
                .setTitle("musicLINE")
                .setItems(items, (d, which) -> {
                    if (which == 0) showSettings();
                    else if (which == 1) Updater.check(this, store, true);
                    else if (which == 2) toggleOnlyDownloaded();
                    else showAbout();
                })
                .show();
    }

    private List<Song> dedupeSongs(List<Song> in) {
        List<Song> out = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        if (in != null) for (Song song : in) {
            if (song != null && song.url != null && seen.add(song.url)) out.add(song);
        }
        return out;
    }

    private List<Song> localHomeSongs() {
        List<Song> all = new ArrayList<>();
        all.addAll(store.history());
        all.addAll(store.favorites());
        all.addAll(downloadedSongs());
        return dedupeSongs(all);
    }

    private List<Song> pickSongs(List<Song> in, int offset, int count,
                                 java.util.HashSet<String> exclude) {
        List<Song> out = new ArrayList<>();
        if (in == null) return out;
        for (int i = Math.max(0, offset); i < in.size() && out.size() < count; i++) {
            Song song = in.get(i);
            if (song != null && !exclude.contains(song.url)) {
                out.add(song);
                exclude.add(song.url);
            }
        }
        return out;
    }

    private Row sectionRow(String subtitle, String title, String section) {
        Row r = new Row("section", title, section);
        r.subtitle = subtitle;
        return r;
    }

    private void rebuildHomeRows() {
        homeRows = new ArrayList<>();
        animatedRows.clear();
        java.util.HashSet<String> used = new java.util.HashSet<>();
        List<Song> listen = pickSongs(homeListen, 0, 8, used);
        List<Song> trend = pickSongs(homeTrend, 0, 4, used);
        if (trend.size() < 4) trend.addAll(pickSongs(homeTrend, 4, 4 - trend.size(), used));
        List<Song> rhythm = pickSongs(homeRhythm, 0, 6, used);
        if (rhythm.size() < 4) rhythm.addAll(pickSongs(homeTrend, 8, 6 - rhythm.size(), used));

        // Como la imagen aprobada: Seguir escuchando (tarjetas) -> Para ti -> lista.
        homeRows.add(sectionRow("", homeChip == 2 ? "Seguir escuchando"
                : homeChip == 3 ? "Seguir escuchando" : "Seguir escuchando", "listen"));
        Row cards = new Row("cards", "", "listen");
        cards.songs = listen;
        homeRows.add(cards);

        homeRows.add(sectionRow("", homeChip == 2 ? "Podcasts para ti"
                : homeChip == 3 ? "Audiolibros para ti" : "Para ti", "trend"));
        if (trend.isEmpty()) homeRows.add(new Row("header", "Cargando…", "trend"));
        else for (Song song : trend) homeRows.add(Row.song(song, "trend"));

        homeRows.add(sectionRow("", homeChip == 2 ? "Para seguir escuchando"
                : homeChip == 3 ? "Historias para ti" : "Sonando ahora", "rhythm"));
        if (rhythm.isEmpty()) homeRows.add(new Row("header", "Cargando…", "rhythm"));
        else for (Song song : rhythm) homeRows.add(Row.song(song, "rhythm"));
        if (mode == 0) adapter.notifyDataSetChanged();
    }

    private String[] homeQueries() {
        String rec = recommendationQuery();
        if (homeChip == 2) return new String[]{
                "podcast en español episodios populares",
                "podcast tendencia español 2026",
                "podcast historias español populares"};
        if (homeChip == 3) return new String[]{
                "audiolibro completo en español",
                "audiolibros populares español",
                "audiolibro novela completa español"};
        if (homeChip == 1) return new String[]{
                rec != null ? rec : "éxitos música mexicana 2026",
                "canciones tendencia México 2026",
                "música para entrenar éxitos en español"};
        return new String[]{
                rec != null ? rec : "éxitos música mexicana 2026",
                "canciones tendencia México podcast audiolibro español",
                "música para entrar en ritmo éxitos español"};
    }

    private void loadHomeFeed() {
        if (store.onlyDownloaded()) {
            List<Song> local = downloadedSongs();
            homeListen = local;
            homeTrend = dedupeSongs(store.history());
            if (homeTrend.isEmpty()) homeTrend = local;
            homeRhythm = local;
            rebuildHomeRows();
            progress.setVisibility(View.GONE);
            return;
        }
        final int token = ++homeToken;
        final String[] queries = homeQueries();
        List<Song> local = (homeChip <= 1) ? localHomeSongs() : new ArrayList<>();
        List<Song> cachedListen = FastExtractor.cachedSearch(this, queries[0]);
        homeListen = new ArrayList<>(local);
        if (cachedListen != null) homeListen.addAll(cachedListen);
        homeListen = dedupeSongs(homeListen);
        List<Song> cachedTrend = FastExtractor.cachedSearch(this, queries[1]);
        List<Song> cachedRhythm = FastExtractor.cachedSearch(this, queries[2]);
        homeTrend = cachedTrend != null ? cachedTrend : new ArrayList<>();
        homeRhythm = cachedRhythm != null ? cachedRhythm : new ArrayList<>();
        rebuildHomeRows();
        boolean anyLoading = false;
        for (int i = 0; i < queries.length; i++) {
            final int slot = i;
            if (FastExtractor.searchIsFresh(this, queries[i])) continue;
            anyLoading = true;
            FastExtractor.search(this, queries[i], new FastExtractor.SearchCallback() {
                @Override public void onResults(List<Song> songs, boolean fromCache, long ms) {
                    if (token != homeToken) return;
                    if (slot == 0) {
                        List<Song> merged = new ArrayList<>(local);
                        merged.addAll(songs);
                        homeListen = dedupeSongs(merged);
                        FastExtractor.prefetch(MainActivity.this, homeListen, 3);
                    } else if (slot == 1) homeTrend = songs;
                    else homeRhythm = songs;
                    progress.setVisibility(View.GONE);
                    rebuildHomeRows();
                }
                @Override public void onError(Exception e) {
                    if (token != homeToken) return;
                    progress.setVisibility(View.GONE);
                    Diagnostics.logError(MainActivity.this, "inicio", e);
                    rebuildHomeRows();
                }
            });
        }
        progress.setVisibility(anyLoading && homeListen.isEmpty() && homeTrend.isEmpty()
                ? View.VISIBLE : View.GONE);
    }

    private void refreshOnlyDownloadedBtn() {
        if (onlyDownloadedBtn == null || store == null) return;
        boolean on = store.onlyDownloaded();
        onlyDownloadedBtn.setText(on ? "⬇✓" : "⬇");
        onlyDownloadedBtn.setTextColor(on ? ACCENT : MUTED);
    }

    private List<Song> downloadedSongs() {
        List<Song> out = new ArrayList<>();
        for (Downloads.Entry e : downloads.entries()) {
            if (e.state == Downloads.ST_DONE && downloads.localFile(e.song) != null) {
                out.add(e.song);
            }
        }
        return out;
    }

    private void showOnlyDownloaded(String label) {
        if (mode == 0) {
            sectionTitle.setVisibility(View.GONE);
            statusText.setVisibility(View.GONE);
            loadHomeFeed();
            return;
        }
        sectionTitle.setVisibility(View.VISIBLE);
        statusText.setVisibility(View.VISIBLE);
        currentResults = downloadedSongs();
        currentQueryLabel = label;
        if (mode == 1) {
            sectionTitle.setVisibility(View.VISIBLE);
            statusText.setVisibility(View.VISIBLE);
            sectionTitle.setText(label);
        }
        statusText.setText(currentResults.isEmpty()
                ? "No hay canciones descargadas listas. Descarga alguna con ⬇."
                : currentResults.size() + " descargadas · suenan sin internet");
        progress.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void toggleOnlyDownloaded() {
        boolean on = !store.onlyDownloaded();
        store.setOnlyDownloaded(on);
        refreshOnlyDownloadedBtn();
        Toast.makeText(this, on
                ? "Modo Solo descargadas activado: solo verás música offline."
                : "Modo Solo descargadas apagado.", Toast.LENGTH_LONG).show();
        if (mode == 2) {
            showLibrary();
        } else if (on) {
            showOnlyDownloaded("Solo descargadas");
        } else {
            mode = 0; loadHomeFeed();
        }
    }

    private void showHome() {
        mode = 0;
        searchRow.setVisibility(View.GONE);
        chipsScroll.setVisibility(View.VISIBLE);
        sectionTitle.setVisibility(View.GONE);
        statusText.setVisibility(View.GONE);
        refreshChips();
        if (homeRows.isEmpty()) loadHomeFeed();
        else adapter.notifyDataSetChanged();
        setNavColors();
    }

    private void showSearch() {
        mode = 1;
        searchRow.setVisibility(View.VISIBLE);
        chipsScroll.setVisibility(View.VISIBLE);
        sectionTitle.setVisibility(View.VISIBLE);
        statusText.setVisibility(View.VISIBLE);
        if (store.onlyDownloaded()) {
            searchInput.setHint("Buscar en tus descargas");
            showOnlyDownloaded("Buscar en descargas");
        } else {
            searchInput.setHint("Buscar canciones o artistas");
            sectionTitle.setText("Buscar");
            if (currentResults.isEmpty()) {
                statusText.setText("Escribe una canción o artista y toca Buscar.");
            }
            adapter.notifyDataSetChanged();
        }
        setNavColors();
    }

    private void showLibrary() {
        mode = 2;
        searchRow.setVisibility(View.GONE);
        chipsScroll.setVisibility(View.VISIBLE);
        sectionTitle.setVisibility(View.VISIBLE);
        statusText.setVisibility(View.VISIBLE);
        sectionTitle.setText("Tu biblioteca");
        libraryRows = new ArrayList<>();
        downloads.scanBroken();
        List<Downloads.Entry> allDownloads = downloads.entries();
        List<Downloads.Entry> dls = filteredDownloads(allDownloads);
        int broken = downloads.brokenCount();
        libraryRows.add(new Row("header",
                "⬇  Descargas (" + dls.size() + " de " + allDownloads.size() + ") · " +
                Downloads.fmtBytes(downloads.totalBytesUsed()) +
                (store.onlyDownloaded() ? " · Solo descargadas ✓" : ""), "downloads"));
        libraryRows.add(new Row("action",
                "⌕  Buscar, ordenar y filtrar descargas", "downloadTools"));
        if (broken > 0) {
            libraryRows.add(new Row("action",
                    "🛠  Reparar descargas dañadas (" + broken + ")", "repairDownloads"));
        }
        if (dls.isEmpty()) {
            libraryRows.add(new Row("header", allDownloads.isEmpty()
                    ? "Descarga canciones con ⬇ y escúchalas sin internet."
                    : "Ninguna descarga coincide con el filtro.", "downloads"));
        } else {
            for (Downloads.Entry e : dls) libraryRows.add(Row.song(e.song, "downloads"));
            libraryRows.add(new Row("action", "🗑  Borrar todas las descargas", "deleteAllDownloads"));
        }
        List<Store.Playlist> pls = store.playlists();
        libraryRows.add(new Row("header", "♫  Playlists (" + pls.size() + ")", "playlists"));
        for (int i = 0; i < pls.size(); i++) {
            Row r = new Row("playlist",
                    pls.get(i).name + "  ·  " + pls.get(i).songs.size() + " canciones", "playlists");
            r.playlistIndex = i;
            libraryRows.add(r);
        }
        libraryRows.add(new Row("action", "＋  Crear playlist", "createPlaylist"));
        libraryRows.add(new Row("action",
                "⇩  Importar playlist (YouTube / musicLINE)", "importPlaylist"));
        List<Song> favs = store.favorites();
        List<Song> hist = store.history();
        libraryRows.add(new Row("header", "♥  Favoritos (" + favs.size() + ")", "favorites"));
        if (favs.isEmpty()) libraryRows.add(new Row("header",
                "Aún no tienes favoritos. Toca el corazón en el reproductor.", "favorites"));
        else for (Song song : favs) libraryRows.add(Row.song(song, "favorites"));
        libraryRows.add(new Row("header", "↺  Historial (" + hist.size() + ")", "history"));
        if (hist.isEmpty()) libraryRows.add(new Row("header",
                "Lo que escuches aparecerá aquí.", "history"));
        else for (Song song : hist) libraryRows.add(Row.song(song, "history"));
        libraryRows.add(new Row("header", "⚙  Respaldo, sincronización y ajustes", "settings"));
        libraryRows.add(new Row("action", SyncManager.hasFolder(store)
                ? "↻  Sincronizar ahora (carpeta elegida)"
                : "↻  Elegir carpeta de sincronización", "syncNow"));
        libraryRows.add(new Row("action", SyncManager.hasFolder(store)
                ? "↺  Restaurar respaldo automático"
                : "↺  Respaldo automático: elige carpeta primero", "restoreAutoBackup"));
        libraryRows.add(new Row("action", "⇪  Exportar respaldo (JSON)", "exportBackup"));
        libraryRows.add(new Row("action", "⇩  Importar respaldo (JSON)", "importBackup"));
        libraryRows.add(new Row("action", "⬆  Buscar actualizaciones", "checkUpdates"));
        libraryRows.add(new Row("action", "⚙  Ajustes de descarga y audio", "settings"));
        statusText.setText("");
        setNavColors();
        adapter.notifyDataSetChanged();
    }

    private List<Downloads.Entry> filteredDownloads(List<Downloads.Entry> all) {
        List<Downloads.Entry> out = new ArrayList<>();
        String q = downloadFilterText == null ? ""
                : downloadFilterText.trim().toLowerCase(Locale.ROOT);
        for (Downloads.Entry e : all) {
            if (downloadStateFilter == Downloads.ST_DONE && e.state != Downloads.ST_DONE) continue;
            if (downloadStateFilter == Downloads.ST_BROKEN && e.state != Downloads.ST_BROKEN) continue;
            if (downloadStateFilter == 99 && e.state == Downloads.ST_DONE) continue;
            if (!q.isEmpty()) {
                String hay = (e.song.title + " " + e.song.artist).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            out.add(e);
        }
        int sort = store.downloadSort();
        Collections.sort(out, new Comparator<Downloads.Entry>() {
            @Override public int compare(Downloads.Entry a, Downloads.Entry b) {
                if (sort == 1) return a.song.title.compareToIgnoreCase(b.song.title);
                if (sort == 2) return a.song.artist.compareToIgnoreCase(b.song.artist);
                if (sort == 3) return Long.compare(b.bytes, a.bytes);
                return Long.compare(b.addedAt, a.addedAt);
            }
        });
        return out;
    }

    private void showDownloadTools() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText input = new EditText(this);
        input.setHint("Buscar por título o artista");
        input.setText(downloadFilterText);
        input.setSingleLine(true);
        box.addView(input);
        box.addView(text("Ordenar por", 15, TEXT, true));
        RadioGroup sort = new RadioGroup(this);
        String[] sortLabels = {"Recientes", "Título", "Artista", "Tamaño"};
        for (int i = 0; i < sortLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(sortLabels[i]);
            rb.setId(i + 1);
            sort.addView(rb);
        }
        sort.check(store.downloadSort() + 1);
        box.addView(sort);
        box.addView(text("Mostrar", 15, TEXT, true));
        RadioGroup filter = new RadioGroup(this);
        String[] filterLabels = {"Todas", "Listas offline", "Pendientes", "Dañadas"};
        int[] filterValues = {-1, Downloads.ST_DONE, 99, Downloads.ST_BROKEN};
        for (int i = 0; i < filterLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(filterLabels[i]);
            rb.setId(i + 1);
            filter.addView(rb);
        }
        int checked = 1;
        for (int i = 0; i < filterValues.length; i++) {
            if (filterValues[i] == downloadStateFilter) checked = i + 1;
        }
        filter.check(checked);
        box.addView(filter);
        TextView total = text("Total: " + downloads.entries().size() +
                " descargas · " + Downloads.fmtBytes(downloads.totalBytesUsed()),
                14, MUTED, false);
        total.setPadding(0, dp(10), 0, 0);
        box.addView(total);
        new AlertDialog.Builder(this)
                .setTitle("Descargas")
                .setView(box)
                .setPositiveButton("Aplicar", (d, w) -> {
                    downloadFilterText = input.getText().toString().trim();
                    store.setDownloadSort(Math.max(0, sort.getCheckedRadioButtonId() - 1));
                    int idx = Math.max(0, filter.getCheckedRadioButtonId() - 1);
                    downloadStateFilter = filterValues[Math.min(idx, filterValues.length - 1)];
                    showLibrary();
                })
                .setNeutralButton("Limpiar filtro", (d, w) -> {
                    downloadFilterText = "";
                    downloadStateFilter = -1;
                    showLibrary();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ================= Búsqueda =================
    private void doSearchFromInput() {
        String q = searchInput.getText().toString().trim();
        if (store.onlyDownloaded()) {
            List<Song> out = new ArrayList<>();
            String needle = q.toLowerCase(Locale.ROOT);
            for (Song song : downloadedSongs()) {
                if (needle.isEmpty() || (song.title + " " + song.artist)
                        .toLowerCase(Locale.ROOT).contains(needle)) out.add(song);
            }
            currentResults = out;
            currentQueryLabel = "Descargas";
            sectionTitle.setText(q.isEmpty() ? "Solo descargadas" : "Descargas: “" + q + "”");
            statusText.setText(out.isEmpty()
                    ? "Ninguna descarga coincide."
                    : out.size() + " descargadas · suenan sin internet");
            adapter.notifyDataSetChanged();
            return;
        }
        if (q.isEmpty()) {
            Toast.makeText(this, "Escribe qué quieres buscar.", Toast.LENGTH_SHORT).show();
            return;
        }
        loadSearch(q, "Resultados para “" + q + "”");
    }

    private void loadSearch(final String query, final String label) {
        if (store.onlyDownloaded()) {
            showOnlyDownloaded("Solo descargadas");
            return;
        }
        final int token = ++searchToken;
        currentQueryLabel = label;
        if (mode != 2) sectionTitle.setText(label);
        // Stale-while-revalidate: mostrar lo guardado al instante y
        // refrescar en segundo plano si ya no está fresco.
        List<Song> cached = FastExtractor.cachedSearch(this, query);
        boolean fresh = FastExtractor.searchIsFresh(this, query);
        if (cached != null && !cached.isEmpty()) {
            currentResults = cached;
            if (mode == 1) {
                statusText.setText(cached.size() + " canciones · toca una para escucharla"
                        + (fresh ? "" : " · actualizando…"));
                adapter.notifyDataSetChanged();
            }
            FastExtractor.prefetch(this, cached, 3);
            if (fresh) {
                progress.setVisibility(View.GONE);
                return;
            }
        } else {
            statusText.setText("Buscando…");
            progress.setVisibility(View.VISIBLE);
        }
        FastExtractor.search(this, query, new FastExtractor.SearchCallback() {
            @Override public void onResults(List<Song> songs, boolean fromCache, long ms) {
                if (token != searchToken) return;
                progress.setVisibility(View.GONE);
                currentResults = songs;
                if (mode == 1) {
                    statusText.setText(songs.isEmpty()
                            ? "No se encontraron canciones. Prueba con otro término."
                            : songs.size() + " canciones · toca una para escucharla");
                    adapter.notifyDataSetChanged();
                }
                // Pre-resolver solo las primeras, limitado y cancelable
                // por prioridad frente a la canción que el usuario toque.
                FastExtractor.prefetch(MainActivity.this, songs, 3);
            }
            @Override public void onError(Exception e) {
                if (token != searchToken) return;
                progress.setVisibility(View.GONE);
                Diagnostics.logError(MainActivity.this, "búsqueda", e);
                if (cached == null || cached.isEmpty()) {
                    statusText.setText(PlaybackService.friendlyError(e));
                }
            }
        });
    }

    // ================= Recomendaciones =================
    private void loadRecommendations() {
        String query = recommendationQuery();
        if (query == null) {
            loadSearch(CATEGORY_QUERIES[0], "Para ti");
        } else {
            loadSearch(query, "Para ti");
        }
    }

    private String recommendationQuery() {
        Map<String, Integer> artists = new HashMap<>();
        Map<String, Integer> terms = new HashMap<>();
        List<Song> favorites = store.favorites();
        List<Song> history = store.history();
        for (Song song : favorites) addRecommendationSignals(song, 3, artists, terms);
        for (Song song : history) addRecommendationSignals(song, 2, artists, terms);
        String topArtist = topKey(artists);
        String topTerm = topKey(terms);
        if (topArtist != null && topTerm != null
                && !topArtist.toLowerCase(Locale.ROOT).contains(topTerm)) {
            return topArtist + " " + topTerm + " música";
        }
        if (topArtist != null) return topArtist + " música éxitos";
        if (topTerm != null) return topTerm + " música éxitos";
        return null;
    }

    private void addRecommendationSignals(Song song, int weight,
                                          Map<String, Integer> artists,
                                          Map<String, Integer> terms) {
        if (song == null) return;
        String artist = song.artist == null ? "" : song.artist.trim();
        if (!artist.isEmpty()) {
            artists.put(artist, artists.containsKey(artist) ? artists.get(artist) + weight : weight);
        }
        String title = song.title == null ? "" : song.title.toLowerCase(Locale.ROOT);
        String[] words = title.replaceAll("[^\\p{L}\\p{N} ]", " ").split("\\s+");
        for (String word : words) {
            if (word.length() < 4 || isRecommendationStopWord(word)) continue;
            terms.put(word, terms.containsKey(word) ? terms.get(word) + weight : weight);
        }
    }

    private boolean isRecommendationStopWord(String word) {
        return word.equals("video") || word.equals("oficial") || word.equals("official")
                || word.equals("audio") || word.equals("lyrics") || word.equals("letra")
                || word.equals("feat") || word.equals("remix") || word.equals("music")
                || word.equals("música") || word.equals("musica") || word.equals("para")
                || word.equals("with") || word.equals("live");
    }

    private String topKey(Map<String, Integer> values) {
        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, Integer> entry : values.entrySet()) {
            if (entry.getValue() > bestScore) {
                best = entry.getKey();
                bestScore = entry.getValue();
            }
        }
        return best;
    }

    // ================= Sincronización y diagnóstico =================
    private void chooseSyncFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, 103);
        } catch (Exception e) {
            Diagnostics.logError(this, "sincronización", e);
            Toast.makeText(this, "No se pudo abrir el selector de carpetas.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void syncNowUi() {
        if (!SyncManager.hasFolder(store)) {
            chooseSyncFolder();
            return;
        }
        Toast.makeText(this, "Sincronizando…", Toast.LENGTH_SHORT).show();
        SyncManager.syncNow(this, store, new SyncManager.Callback() {
            @Override public void onDone(String message) {
                main.post(() -> {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    if (mode == 2) showLibrary();
                    refreshPlayerUi();
                });
            }
            @Override public void onError(String message) {
                main.post(() -> Toast.makeText(MainActivity.this, message,
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showDiagnostics() {
        String report = Diagnostics.report(this);
        TextView body = text(report, 14, TEXT, false);
        body.setPadding(dp(20), dp(12), dp(20), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new AlertDialog.Builder(this)
                .setTitle("Diagnóstico")
                .setView(scroll)
                .setPositiveButton("Copiar", (dialog, which) -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager)
                                    getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                                "Diagnóstico musicLINE", report));
                        Toast.makeText(this, "Diagnóstico copiado ✓", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Compartir", (dialog, which) -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_SUBJECT, "Diagnóstico musicLINE");
                    share.putExtra(Intent.EXTRA_TEXT, report);
                    startActivity(Intent.createChooser(share, "Compartir diagnóstico"));
                })
                .setNegativeButton("Borrar registro", (dialog, which) -> {
                    Diagnostics.clear(this);
                    Toast.makeText(this, "Registro borrado.", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    // ================= Reproducción =================
    private void ensureService() {
        Intent i = new Intent(this, PlaybackService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void onRowClicked(int position) {
        if (mode == 0) {
            if (position < 0 || position >= homeRows.size()) return;
            Row row = homeRows.get(position);
            if (!"song".equals(row.kind)) return;
            List<Song> songs = new ArrayList<>();
            int start = 0;
            for (Row r : homeRows) {
                if ("song".equals(r.kind) && r.section.equals(row.section)) {
                    if (r == row) start = songs.size();
                    songs.add(r.song);
                }
            }
            playSongs(songs, start);
            return;
        }
        if (mode == 2) {
            if (position < 0 || position >= libraryRows.size()) return;
            Row row = libraryRows.get(position);
            if ("action".equals(row.kind)) {
                switch (row.section) {
                    case "createPlaylist": createPlaylistDialog(null); break;
                    case "importPlaylist": importPlaylistDialog(); break;
                    case "restoreAutoBackup": restoreAutoBackupUi(); break;
                    case "deleteAllDownloads": confirmDeleteAllDownloads(); break;
                    case "exportBackup": exportBackup(); break;
                    case "importBackup": importBackup(); break;
                    case "settings": showSettings(); break;
                    case "downloadTools": showDownloadTools(); break;
                    case "repairDownloads": repairDownloads(); break;
                    case "syncNow": syncNowUi(); break;
                    case "checkUpdates": Updater.check(this, store, true); break;
                }
                return;
            }
            if ("playlist".equals(row.kind)) {
                List<Store.Playlist> pls = store.playlists();
                if (row.playlistIndex < pls.size()) {
                    Store.Playlist pl = pls.get(row.playlistIndex);
                    if (pl.songs.isEmpty()) {
                        Toast.makeText(this, "Esta playlist está vacía. Agrega canciones con ＋ Playlist.",
                                Toast.LENGTH_LONG).show();
                        playlistMenu(row.playlistIndex);
                    } else {
                        playSongs(pl.songs, 0);
                    }
                }
                return;
            }
            if (!"song".equals(row.kind)) return;
            List<Song> songs = new ArrayList<>();
            int start = 0;
            for (Row r : libraryRows) {
                if ("song".equals(r.kind) && r.section.equals(row.section)) {
                    if (r == row) start = songs.size();
                    songs.add(r.song);
                }
            }
            playSongs(songs, start);
        } else {
            if (position < 0 || position >= currentResults.size()) return;
            playSongs(currentResults, position);
        }
    }

    private void repairDownloads() {
        int broken = downloads.scanBroken();
        if (broken == 0) {
            Toast.makeText(this, "No hay descargas dañadas ✓", Toast.LENGTH_SHORT).show();
            showLibrary();
            return;
        }
        int queued = downloads.repairBroken();
        Toast.makeText(this, "Reparando " + queued +
                " descarga(s): se bajarán otra vez.", Toast.LENGTH_LONG).show();
        showLibrary();
    }

    private void playSongs(final List<Song> songs, final int start) {
        ensureService();
        // El servicio puede tardar un instante en crearse.
        main.postDelayed(() -> {
            PlaybackService s = PlaybackService.get();
            if (s != null) {
                s.playQueue(songs, start);
            } else {
                main.postDelayed(() -> {
                    PlaybackService s2 = PlaybackService.get();
                    if (s2 != null) s2.playQueue(songs, start);
                    else Toast.makeText(this, "No se pudo iniciar el reproductor.",
                            Toast.LENGTH_LONG).show();
                }, 400);
            }
        }, 120);
    }

    private void toggleFavoriteCurrent() {
        PlaybackService s = PlaybackService.get();
        Song song = s != null ? s.currentSong() : null;
        if (song == null) return;
        boolean fav = store.toggleFavorite(song);
        Toast.makeText(this, fav ? "Agregada a favoritos ♥" : "Quitada de favoritos",
                Toast.LENGTH_SHORT).show();
        refreshPlayerUi();
        if (mode == 2) showLibrary();
    }

    // ================= Listener del servicio =================
    @Override
    public void onStateChanged() {
        refreshPlayerUi();
        if (queuePage != null && queuePage.getVisibility() == View.VISIBLE) {
            refreshQueuePage();
        }
    }

    @Override
    public void onError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        statusText.setText(message);
        refreshPlayerUi();
    }

    private void refreshPlayerUi() {
        PlaybackService s = PlaybackService.get();
        Song song = s != null ? s.currentSong() : null;
        if (song == null) {
            miniPlayer.setVisibility(View.GONE);
            if (headerWave != null) headerWave.setPlaying(false);
            if (fullWave != null) fullWave.setPlaying(false);
            if (miniEq != null) miniEq.setPlaying(false);
            return;
        }
        if (headerWave != null) headerWave.setPlaying(s.isPlaying());
        if (fullWave != null) fullWave.setPlaying(s.isPlaying());
        if (miniEq != null) miniEq.setPlaying(s.isPlaying());
        miniPlayer.setVisibility(View.VISIBLE);
        miniTitle.setText(song.title);
        miniArtist.setText(s.isLoading() ? "Cargando…"
                : song.artist + " · " + s.sourceLabel());
        miniPlayBtn.setText(s.isPlaying() ? "⏸" : "▶");
        loadCover(song, miniCover);
        fullTitle.setText(song.title);
        fullArtist.setText(s.isLoading() ? "Cargando…" : song.artist);
        if (fullSource != null) {
            fullSource.setText(s.isOfflineSource() ? "● Offline · desde tu descarga"
                    : "● En línea");
            fullSource.setTextColor(s.isOfflineSource() ? ACCENT2 : MUTED);
        }
        if (speedBtn != null) speedBtn.setText(speedLabel(s.playbackSpeed()) + " Velocidad");
        fullPlayBtn.setText(s.isPlaying() ? "⏸" : "▶");
        favBtn.setText(store.isFavorite(song) ? "♥" : "♡");
        favBtn.setTextColor(store.isFavorite(song) ? ACCENT2 : TEXT);
        loadCover(song, fullCover);
        if (shuffleBtn != null) {
            shuffleBtn.setTextColor(s.isShuffle() ? ACCENT2 : MUTED);
            shuffleBtn.setText(s.isShuffle() ? "⇄ Aleatorio ✓" : "⇄ Aleatorio");
            int rm = s.repeatMode();
            repeatBtn.setText(rm == 1 ? "↻ Todas ✓" : rm == 2 ? "↻ Una ✓" : "↻ Repetir");
            repeatBtn.setTextColor(rm == 0 ? MUTED : ACCENT2);
            int sleep = s.sleepRemainingMinutes();
            sleepBtn.setText(sleep > 0 ? "☾ " + sleep + " min" : "☾ Dormir");
            sleepBtn.setTextColor(sleep > 0 ? ACCENT2 : MUTED);
        }
        refreshDownloadBtn();
        updateProgressUi();
        adapter.notifyDataSetChanged();
    }

    private void refreshDownloadBtn() {
        if (downloadBtn == null) return;
        PlaybackService svc = PlaybackService.get();
        Song song = svc != null ? svc.currentSong() : null;
        downloadBtn.setText(song == null ? "⬇ Descargar" : downloadLabel(song));
    }

    private String downloadLabel(Song song) {
        Downloads.Entry e = downloads.find(song.url);
        if (e == null) return "⬇ Descargar";
        switch (e.state) {
            case Downloads.ST_DONE: return "✓ Offline";
            case Downloads.ST_DOWNLOADING: return "⏸ " + e.percent() + "%";
            case Downloads.ST_QUEUED: return "⏳ En cola";
            case Downloads.ST_PAUSED: return "▶ Reanudar";
            case Downloads.ST_ERROR: return "↻ Reintentar";
            case Downloads.ST_BROKEN: return "🛠 Reparar";
            default: return "⬇ Descargar";
        }
    }

    private void toggleDownload(Song song) {
        Downloads.Entry e = downloads.find(song.url);
        if (e == null) {
            downloads.enqueue(song);
            Toast.makeText(this, store.wifiOnly() && !downloads.onWifi()
                    ? "Quedó en cola: se descargará cuando haya Wi-Fi."
                    : "Descargando para escuchar offline…", Toast.LENGTH_SHORT).show();
        } else if (e.state == Downloads.ST_DOWNLOADING || e.state == Downloads.ST_QUEUED) {
            downloads.pause(e);
            Toast.makeText(this, "Descarga pausada.", Toast.LENGTH_SHORT).show();
        } else if (e.state == Downloads.ST_BROKEN) {
            downloads.resume(e);
            Toast.makeText(this, "Reparando descarga: se bajará otra vez…",
                    Toast.LENGTH_SHORT).show();
        } else if (e.state == Downloads.ST_PAUSED || e.state == Downloads.ST_ERROR) {
            downloads.resume(e);
            Toast.makeText(this, "Reanudando descarga…", Toast.LENGTH_SHORT).show();
        } else if (e.state == Downloads.ST_DONE) {
            Toast.makeText(this, "Ya está descargada: suena sin internet ✓", Toast.LENGTH_SHORT).show();
        }
        if (mode == 2) showLibrary();
        refreshDownloadBtn();
    }

    private void updateProgressUi() {
        PlaybackService s = PlaybackService.get();
        if (lyricsPage != null && lyricsPage.getVisibility() == View.VISIBLE) {
            updateLyricsHighlight();
        }
        if (s == null || fullPlayer.getVisibility() != View.VISIBLE) return;
        int dur = s.durationMs();
        int pos = s.positionMs();
        timeNow.setText(fmtTime(pos));
        timeTotal.setText(fmtTime(dur));
        if (!seeking && dur > 0) seekBar.setProgress(pos * 1000 / dur);
    }

    private String fmtTime(int ms) {
        if (ms <= 0) return "0:00";
        int totalSec = ms / 1000;
        return (totalSec / 60) + ":" + String.format("%02d", totalSec % 60);
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("musicLINE")
                .setMessage("Busca y escucha música usando el motor de extracción " +
                        "NewPipeExtractor (Team NewPipe), publicado bajo la licencia " +
                        "GNU GPL v3 o posterior. Esta app también se distribuye bajo GPLv3; " +
                        "el código fuente está en la carpeta musicline.\n\n" +
                        "musicLINE no está afiliada a YouTube ni a Google, no usa su marca " +
                        "ni sus recursos, y no requiere iniciar sesión.")
                .setPositiveButton("Entendido", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        if (queuePage != null && queuePage.getVisibility() == View.VISIBLE) {
            queuePage.setVisibility(View.GONE);
        } else if (lyricsPage != null && lyricsPage.getVisibility() == View.VISIBLE) {
            lyricsPage.setVisibility(View.GONE);
        } else if (fullPlayer.getVisibility() == View.VISIBLE) {
            fullPlayer.setVisibility(View.GONE);
        } else {
            super.onBackPressed();
        }
    }

    // ================= Miniaturas =================
    private void loadThumb(final String url, final ImageView view) {
        if (url == null || url.isEmpty()) {
            view.setImageBitmap(null);
            return;
        }
        view.setTag(url);
        FastExtractor.loadThumb(this, url, bmp -> {
            if (bmp != null && url.equals(view.getTag())) view.setImageBitmap(bmp);
        });
    }

    // ================= Acciones extra =================
    private TextView smallAction(String label) {
        TextView t = text(label, 14, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(SURFACE2, 18));
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private void loadCover(Song song, ImageView view) {
        Downloads.Entry e = downloads != null ? downloads.find(song.url) : null;
        File cover = e != null ? downloads.coverFile(e) : null;
        if (cover != null && cover.exists() && cover.length() > 0) {
            Bitmap bmp = BitmapFactory.decodeFile(cover.getAbsolutePath());
            if (bmp != null) { view.setImageBitmap(bmp); return; }
        }
        loadThumb(song.thumb, view);
    }

    private void songMenu(final Song song) {
        Downloads.Entry e = downloads.find(song.url);
        List<String> options = new ArrayList<>();
        options.add(downloadLabel(song).replace("✓ Offline", "✓ Ya descargada (offline)"));
        options.add("＋ Agregar a playlist");
        options.add(store.isFavorite(song) ? "♥ Quitar de favoritos" : "♡ Agregar a favoritos");
        if (e != null && e.state != Downloads.ST_DOWNLOADING) options.add("🗑 Borrar descarga");
        if (e != null && e.state == Downloads.ST_BROKEN) {
            options.add("🛠 Reparar descarga");
        }
        if (e != null && (e.state == Downloads.ST_DOWNLOADING || e.state == Downloads.ST_QUEUED
                || e.state == Downloads.ST_PAUSED || e.state == Downloads.ST_ERROR)) {
            options.add("✕ Cancelar descarga");
        }
        new AlertDialog.Builder(this)
                .setTitle(song.title)
                .setItems(options.toArray(new String[0]), (dialog, which) -> {
                    String opt = options.get(which);
                    if (opt.startsWith("＋")) addToPlaylistDialog(song);
                    else if (opt.contains("favoritos")) {
                        boolean fav = store.toggleFavorite(song);
                        Toast.makeText(this, fav ? "Agregada a favoritos ♥" : "Quitada de favoritos",
                                Toast.LENGTH_SHORT).show();
                        if (mode == 2) showLibrary(); else refreshPlayerUi();
                    } else if (opt.startsWith("🗑")) {
                        Downloads.Entry en = downloads.find(song.url);
                        if (en != null) downloads.delete(en);
                        Toast.makeText(this, "Descarga borrada.", Toast.LENGTH_SHORT).show();
                        if (mode == 2) showLibrary();
                    } else if (opt.startsWith("🛠")) {
                        toggleDownload(song);
                    } else if (opt.startsWith("✕")) {
                        Downloads.Entry en = downloads.find(song.url);
                        if (en != null) downloads.cancel(en);
                        Toast.makeText(this, "Descarga cancelada.", Toast.LENGTH_SHORT).show();
                        if (mode == 2) showLibrary();
                    } else {
                        toggleDownload(song);
                    }
                })
                .show();
    }

    private void addToPlaylistDialog(final Song song) {
        List<Store.Playlist> pls = store.playlists();
        List<String> names = new ArrayList<>();
        for (Store.Playlist pl : pls) names.add(pl.name + " (" + pl.songs.size() + ")");
        names.add("＋ Crear playlist nueva…");
        new AlertDialog.Builder(this)
                .setTitle("Agregar a playlist")
                .setItems(names.toArray(new String[0]), (dialog, which) -> {
                    if (which == pls.size()) {
                        createPlaylistDialog(song);
                    } else {
                        boolean added = store.addToPlaylist(which, song);
                        Toast.makeText(this, added
                                ? "Agregada a “" + pls.get(which).name + "”"
                                : "Ya estaba en esa playlist.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void createPlaylistDialog(final Song thenAdd) {
        EditText input = new EditText(this);
        input.setHint("Nombre de la playlist");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Crear playlist")
                .setView(input)
                .setPositiveButton("Crear", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "Mi playlist";
                    int idx = store.createPlaylist(name);
                    if (thenAdd != null) store.addToPlaylist(idx, thenAdd);
                    Toast.makeText(this, "Playlist “" + name + "” creada.", Toast.LENGTH_SHORT).show();
                    if (mode == 2) showLibrary();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void playlistMenu(final int index) {
        List<Store.Playlist> pls = store.playlists();
        if (index < 0 || index >= pls.size()) return;
        Store.Playlist pl = pls.get(index);
        String[] options = {"▶ Reproducir", "⬇ Descargar playlist completa (offline)",
                "⇪ Compartir playlist", "✎ Renombrar", "🗑 Borrar playlist"};
        new AlertDialog.Builder(this)
                .setTitle(pl.name + " · " + pl.songs.size() + " canciones")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        if (pl.songs.isEmpty()) Toast.makeText(this, "Playlist vacía.",
                                Toast.LENGTH_SHORT).show();
                        else playSongs(pl.songs, 0);
                    } else if (which == 1) {
                        if (pl.songs.isEmpty()) {
                            Toast.makeText(this, "Playlist vacía.", Toast.LENGTH_SHORT).show();
                        } else {
                            downloads.enqueueAll(pl.songs);
                            Toast.makeText(this, "Descargando " + pl.songs.size() +
                                    " canciones en cola para offline…", Toast.LENGTH_LONG).show();
                            showLibrary();
                        }
                    } else if (which == 2) {
                        sharePlaylist(pl);
                    } else if (which == 3) {
                        EditText input = new EditText(this);
                        input.setText(pl.name);
                        input.setSingleLine(true);
                        new AlertDialog.Builder(this)
                                .setTitle("Renombrar playlist")
                                .setView(input)
                                .setPositiveButton("Guardar", (d, w) -> {
                                    String name = input.getText().toString().trim();
                                    if (!name.isEmpty()) store.renamePlaylist(index, name);
                                    showLibrary();
                                })
                                .setNegativeButton("Cancelar", null)
                                .show();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("¿Borrar “" + pl.name + "”?")
                                .setMessage("Se borra la playlist, no las canciones descargadas.")
                                .setPositiveButton("Borrar", (d, w) -> {
                                    store.deletePlaylist(index);
                                    showLibrary();
                                })
                                .setNegativeButton("Cancelar", null)
                                .show();
                    }
                })
                .show();
    }

    private void sharePlaylist(Store.Playlist pl) {
        if (pl.songs.isEmpty()) {
            Toast.makeText(this, "Playlist vacía.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Playlist musicLINE: " + pl.name);
        send.putExtra(Intent.EXTRA_TEXT, PlaylistImporter.shareText(pl));
        try {
            startActivity(Intent.createChooser(send, "Compartir playlist"));
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo compartir.", Toast.LENGTH_LONG).show();
        }
    }

    private void importPlaylistDialog() {
        EditText input = new EditText(this);
        input.setHint("Pega el enlace de la playlist");
        input.setSingleLine(false);
        input.setMinLines(2);
        new AlertDialog.Builder(this)
                .setTitle("Importar playlist")
                .setMessage("Enlace de YouTube o YouTube Music, o texto de una "
                        + "playlist compartida desde musicLINE.")
                .setView(input)
                .setPositiveButton("Importar", (d, w) ->
                        importPlaylistText(input.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void importPlaylistText(String text) {
        statusText.setText("Importando playlist…");
        progress.setVisibility(View.VISIBLE);
        PlaylistImporter.importText(this, text, new PlaylistImporter.Callback() {
            @Override public void onImported(String name, List<Song> songs) {
                main.post(() -> {
                    progress.setVisibility(View.GONE);
                    List<Store.Playlist> pls = store.playlists();
                    Store.Playlist pl = new Store.Playlist(name);
                    pl.songs = new ArrayList<>(songs);
                    pls.add(pl);
                    store.savePlaylists(pls);
                    SyncManager.syncAutomatically(MainActivity.this, store);
                    Toast.makeText(MainActivity.this,
                            "Playlist importada ✓: " + name + " (" + songs.size()
                                    + " canciones)", Toast.LENGTH_LONG).show();
                    showLibrary();
                });
            }
            @Override public void onError(String message) {
                main.post(() -> {
                    progress.setVisibility(View.GONE);
                    statusText.setText(message);
                    Toast.makeText(MainActivity.this, message,
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void restoreAutoBackupUi() {
        if (!SyncManager.hasFolder(store)) {
            Toast.makeText(this,
                    "Elige primero una carpeta: ahí se guarda el respaldo automático diario.",
                    Toast.LENGTH_LONG).show();
            chooseSyncFolder();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Restaurar respaldo automático")
                .setMessage("Se reemplazan favoritos, playlists, historial y ajustes "
                        + "con la copia automática de tu carpeta.")
                .setPositiveButton("Restaurar", (d, w) ->
                        SyncManager.restoreAutoBackup(this, store,
                                new SyncManager.Callback() {
                                    @Override public void onDone(String message) {
                                        main.post(() -> {
                                            Toast.makeText(MainActivity.this, message,
                                                    Toast.LENGTH_LONG).show();
                                            showLibrary();
                                            refreshPlayerUi();
                                        });
                                    }
                                    @Override public void onError(String message) {
                                        main.post(() -> Toast.makeText(
                                                MainActivity.this, message,
                                                Toast.LENGTH_LONG).show());
                                    }
                                }))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmDeleteAllDownloads() {
        new AlertDialog.Builder(this)
                .setTitle("¿Borrar todas las descargas?")
                .setMessage("Se liberarán " + Downloads.fmtBytes(downloads.totalBytesUsed()) +
                        " y ya no podrás escucharlas sin internet.")
                .setPositiveButton("Borrar todo", (d, w) -> {
                    downloads.deleteAll();
                    showLibrary();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private String speedLabel(float speed) {
        if (Math.abs(speed - 0.75f) < 0.01f) return "0.75x";
        if (Math.abs(speed - 1.25f) < 0.01f) return "1.25x";
        if (Math.abs(speed - 1.5f) < 0.01f) return "1.5x";
        if (Math.abs(speed - 2f) < 0.01f) return "2x";
        return "1x";
    }

    private void showSpeedDialog() {
        float[] speeds = {0.75f, 1f, 1.25f, 1.5f, 2f};
        String[] labels = {"0.75x", "1x (normal)", "1.25x", "1.5x", "2x"};
        new AlertDialog.Builder(this)
                .setTitle("Velocidad de reproducción")
                .setItems(labels, (d, which) -> {
                    ensureService();
                    PlaybackService svc = PlaybackService.get();
                    boolean ok = true;
                    if (svc != null) ok = svc.setPlaybackSpeed(speeds[which]);
                    else store.setPlaybackSpeed(speeds[which]);
                    Toast.makeText(this, ok
                            ? "Velocidad " + labels[which]
                            : "Tu teléfono no aceptó esa velocidad ahora; quedó guardada.",
                            Toast.LENGTH_SHORT).show();
                    refreshPlayerUi();
                })
                .show();
    }

    private LinearLayout buildQueuePage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setPadding(dp(20), dp(16), dp(20), dp(20));
        TextView close = text("⌄  Cola actual", 18, TEXT, true);
        close.setPadding(0, dp(4), 0, dp(8));
        close.setOnClickListener(v -> queuePage.setVisibility(View.GONE));
        page.addView(close);
        TextView hint = text("Toca una canción para saltar a ella. ✕ la quita de la cola, "
                + "sin borrar su descarga.", 14, MUTED, false);
        hint.setPadding(0, 0, 0, dp(10));
        page.addView(hint);
        ScrollView scroll = new ScrollView(this);
        queueList = new LinearLayout(this);
        queueList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(queueList);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        Button clear = new Button(this);
        clear.setText("Limpiar cola (dejar solo la actual)");
        clear.setOnClickListener(v -> {
            PlaybackService svc = PlaybackService.get();
            if (svc != null) svc.clearQueueKeepCurrent();
            refreshQueuePage();
            refreshPlayerUi();
            Toast.makeText(this, "Cola limpia. Tus descargas no se borraron.",
                    Toast.LENGTH_SHORT).show();
        });
        page.addView(clear);
        return page;
    }

    private void showQueue() {
        ensureService();
        queuePage.setVisibility(View.VISIBLE);
        refreshQueuePage();
    }

    private void refreshQueuePage() {
        if (queueList == null) return;
        queueList.removeAllViews();
        PlaybackService svc = PlaybackService.get();
        List<Song> songs = svc != null ? svc.queue() : new ArrayList<>();
        int current = svc != null ? svc.queueIndex() : -1;
        if (songs.isEmpty()) {
            queueList.addView(text("La cola está vacía. Reproduce una canción primero.",
                    15, MUTED, false));
            return;
        }
        for (int i = 0; i < songs.size(); i++) {
            final int idx = i;
            Song song = songs.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(8), dp(10));
            row.setBackground(rounded(i == current ? SURFACE2 : SURFACE, 12));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.setMargins(0, dp(4), 0, dp(4));
            row.setLayoutParams(rowLp);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = text((i == current ? "♪ " : "") + song.title, 15,
                    i == current ? ACCENT2 : TEXT, i == current);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            TextView artist = text(song.artist
                    + (downloads.isDownloaded(song) ? " · ✓ offline" : ""), 13, MUTED, false);
            artist.setSingleLine(true);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            texts.addView(artist);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView remove = text("✕", 20, MUTED, true);
            remove.setPadding(dp(12), dp(8), dp(8), dp(8));
            remove.setOnClickListener(v -> {
                PlaybackService s2 = PlaybackService.get();
                if (s2 != null) s2.removeFromQueue(idx);
                refreshQueuePage();
                refreshPlayerUi();
            });
            row.addView(remove);
            row.setOnClickListener(v -> {
                PlaybackService s2 = PlaybackService.get();
                if (s2 != null) s2.jumpToQueue(idx);
                refreshQueuePage();
            });
            queueList.addView(row);
        }
    }

    private void showSleepDialog() {
        PlaybackService svc = PlaybackService.get();
        int remaining = svc != null ? svc.sleepRemainingMinutes() : 0;
        String[] labels = {"Apagado", "5 minutos", "10 minutos", "15 minutos",
                "30 minutos", "45 minutos", "60 minutos"};
        int[] values = {0, 5, 10, 15, 30, 45, 60};
        new AlertDialog.Builder(this)
                .setTitle(remaining > 0
                        ? "Temporizador: pausa en " + remaining + " min"
                        : "Temporizador para dormir")
                .setItems(labels, (dialog, which) -> {
                    PlaybackService s2 = PlaybackService.get();
                    if (s2 == null) {
                        Toast.makeText(this, "Primero reproduce una canción.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    s2.setSleepTimerMinutes(values[which]);
                    Toast.makeText(this, values[which] == 0
                            ? "Temporizador apagado."
                            : "La música se pausará en " + values[which] + " minutos ☾",
                            Toast.LENGTH_SHORT).show();
                    refreshPlayerUi();
                })
                .show();
    }

    private void showSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        scroll.addView(box);

        box.addView(text("Tema negro con verde", 16, TEXT, true));
        RadioGroup theme = new RadioGroup(this);
        String[] themeLabels = {"Negro y verde (principal)", "Verde neón",
                "Verde bosque", "Menta"};
        for (int i = 0; i < themeLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(themeLabels[i]);
            rb.setId(i + 101);
            theme.addView(rb);
        }
        theme.check(store.themeVariant() + 101);
        theme.setOnCheckedChangeListener((group, checkedId) -> {
            int v = checkedId - 101;
            if (v != store.themeVariant()) {
                store.setThemeVariant(v);
                Toast.makeText(this, "Tema aplicado: " + themeLabels[v],
                        Toast.LENGTH_SHORT).show();
                recreate();
            }
        });
        box.addView(theme);
        Switch reduce = new Switch(this);
        reduce.setText("Reducir animaciones (cuida la batería)");
        reduce.setChecked(store.reduceAnimations());
        reduce.setOnCheckedChangeListener((v, checked) -> {
            store.setReduceAnimations(checked);
            refreshPlayerUi();
        });
        box.addView(reduce);

        box.addView(text("Calidad de descarga", 16, TEXT, true));
        RadioGroup quality = new RadioGroup(this);
        String[] qLabels = {"Ahorro de datos (menor bitrate)",
                "Normal (cerca de 128 kbps)", "Alta (mayor bitrate)"};
        for (int i = 0; i < qLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(qLabels[i]);
            rb.setId(i + 1);
            quality.addView(rb);
        }
        quality.check(store.downloadQuality() + 1);
        quality.setOnCheckedChangeListener((group, checkedId) ->
                store.setDownloadQuality(checkedId - 1));
        box.addView(quality);

        Switch wifi = new Switch(this);
        wifi.setText("Descargar solo con Wi-Fi");
        wifi.setChecked(store.wifiOnly());
        wifi.setOnCheckedChangeListener((v, checked) -> store.setWifiOnly(checked));
        box.addView(wifi);

        TextView storage = text("Descargas ocupan " +
                Downloads.fmtBytes(downloads.totalBytesUsed()) + " (" +
                downloads.entries().size() + " canciones)", 14, MUTED, false);
        storage.setPadding(0, dp(12), 0, dp(4));
        box.addView(storage);
        Button deleteAll = new Button(this);
        deleteAll.setText("Borrar todas las descargas");
        deleteAll.setOnClickListener(v -> confirmDeleteAllDownloads());
        box.addView(deleteAll);

        box.addView(text("Audio", 16, TEXT, true));
        boolean eqOk = PlaybackService.eqSupported();
        Switch eq = new Switch(this);
        eq.setText(eqOk ? "Ecualizador" : "Ecualizador (no soportado en este teléfono)");
        eq.setEnabled(eqOk);
        eq.setChecked(store.eqEnabled());
        eq.setOnCheckedChangeListener((v, checked) -> {
            store.setEqEnabled(checked);
            PlaybackService svc = PlaybackService.get();
            if (svc != null) svc.applyAudioFx();
        });
        box.addView(eq);
        Button preset = new Button(this);
        java.util.List<String> presets = PlaybackService.eqPresetNames();
        preset.setText("Preset: " + (presets.isEmpty() ? "—"
                : presets.get(Math.min(store.eqPreset(), presets.size() - 1))));
        preset.setEnabled(eqOk);
        preset.setOnClickListener(v -> {
            if (presets.isEmpty()) return;
            new AlertDialog.Builder(this)
                    .setTitle("Preset del ecualizador")
                    .setItems(presets.toArray(new String[0]), (d, which) -> {
                        store.setEqPreset(which);
                        store.setEqEnabled(true);
                        eq.setChecked(true);
                        preset.setText("Preset: " + presets.get(which));
                        PlaybackService svc = PlaybackService.get();
                        if (svc != null) svc.applyAudioFx();
                    })
                    .show();
        });
        box.addView(preset);

        Switch normalize = new Switch(this);
        normalize.setText("Normalizar volumen");
        normalize.setChecked(store.normalize());
        normalize.setOnCheckedChangeListener((v, checked) -> {
            store.setNormalize(checked);
            PlaybackService svc = PlaybackService.get();
            if (svc != null) svc.applyAudioFx();
        });
        box.addView(normalize);
        TextView gainLabel = text("Intensidad de normalización", 14, MUTED, false);
        box.addView(gainLabel);
        SeekBar gain = new SeekBar(this);
        gain.setMax(1000);
        gain.setProgress(store.normalizeGainMb());
        gain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) store.setNormalizeGainMb(p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                PlaybackService svc = PlaybackService.get();
                if (svc != null) svc.applyAudioFx();
            }
        });
        box.addView(gain);

        box.addView(text("Offline y reproducción", 16, TEXT, true));
        Switch only = new Switch(this);
        only.setText("Solo descargadas (ver y reproducir solo offline)");
        only.setChecked(store.onlyDownloaded());
        only.setOnCheckedChangeListener((v, checked) -> {
            store.setOnlyDownloaded(checked);
            refreshOnlyDownloadedBtn();
            if (mode == 2) showLibrary();
            else if (checked) showOnlyDownloaded("Solo descargadas");
        });
        box.addView(only);
        Button speed = new Button(this);
        speed.setText("Velocidad: " + speedLabel(store.playbackSpeed()));
        speed.setOnClickListener(v -> showSpeedDialog());
        box.addView(speed);
        Button repair = new Button(this);
        repair.setText("Reparar descargas dañadas (" + downloads.brokenCount() + ")");
        repair.setOnClickListener(v -> repairDownloads());
        box.addView(repair);

        box.addView(text("Rendimiento y arranque rápido", 16, TEXT, true));
        TextView perfInfo = text(FastExtractor.cacheSummary(this) + "\n" +
                Diagnostics.timingSummary(this), 13, MUTED, false);
        box.addView(perfInfo);
        box.addView(text("Calidad al reproducir en línea", 14, TEXT, true));
        RadioGroup streamQuality = new RadioGroup(this);
        String[] sqLabels = {"Arranque rápido (suena antes, menor bitrate)",
                "Normal (cerca de 128 kbps)", "Alta (mayor bitrate, tarda más)"};
        for (int i = 0; i < sqLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(sqLabels[i]);
            rb.setId(101 + i);
            streamQuality.addView(rb);
        }
        streamQuality.check(101 + store.streamQuality());
        streamQuality.setOnCheckedChangeListener((group, checkedId) ->
                store.setStreamQuality(checkedId - 101));
        box.addView(streamQuality);
        Switch prefetch = new Switch(this);
        prefetch.setText("Precargar siguiente canción y primeros resultados");
        prefetch.setChecked(store.prefetchEnabled());
        prefetch.setOnCheckedChangeListener((v, checked) ->
                store.setPrefetchEnabled(checked));
        box.addView(prefetch);
        Switch prefetchWifi = new Switch(this);
        prefetchWifi.setText("Precargar solo con Wi-Fi");
        prefetchWifi.setChecked(store.prefetchWifiOnly());
        prefetchWifi.setOnCheckedChangeListener((v, checked) ->
                store.setPrefetchWifiOnly(checked));
        box.addView(prefetchWifi);
        Button clearCaches = new Button(this);
        clearCaches.setText("Borrar cachés de velocidad");
        clearCaches.setOnClickListener(v -> {
            FastExtractor.clearCaches(this);
            perfInfo.setText("Cachés borradas. La próxima canción se extraerá de nuevo.");
            Toast.makeText(this, "Cachés borradas ✓", Toast.LENGTH_SHORT).show();
        });
        box.addView(clearCaches);

        box.addView(text("Fundido entre canciones", 16, TEXT, true));
        RadioGroup crossfade = new RadioGroup(this);
        String[] cfLabels = {"Sin fundido", "3 segundos", "5 segundos", "8 segundos"};
        int[] cfValues = {0, 3, 5, 8};
        for (int i = 0; i < cfLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(cfLabels[i]);
            rb.setId(201 + i);
            crossfade.addView(rb);
        }
        int cfChecked = 1;
        for (int i = 0; i < cfValues.length; i++) {
            if (cfValues[i] == store.crossfadeSeconds()) cfChecked = i;
        }
        crossfade.check(201 + cfChecked);
        crossfade.setOnCheckedChangeListener((group, checkedId) ->
                store.setCrossfadeSeconds(cfValues[checkedId - 201]));
        box.addView(crossfade);

        box.addView(text("Actualizaciones", 16, TEXT, true));
        TextView version = text("Versión instalada: " + Updater.installedVersionName(this) +
                " (" + Updater.installedVersionCode(this) + ")", 14, MUTED, false);
        box.addView(version);
        Switch updateWifi = new Switch(this);
        updateWifi.setText("Descargar actualizaciones solo con Wi-Fi");
        updateWifi.setChecked(store.updateWifiOnly());
        updateWifi.setOnCheckedChangeListener((v, checked) -> {
            store.setUpdateWifiOnly(checked);
            store.touchDataModified();
        });
        box.addView(updateWifi);
        Button checkUpdates = new Button(this);
        checkUpdates.setText("Buscar actualizaciones");
        checkUpdates.setOnClickListener(v -> Updater.check(this, store, true));
        box.addView(checkUpdates);

        box.addView(text("Sincronización por carpeta", 16, TEXT, true));
        TextView syncState = text(SyncManager.hasFolder(store)
                ? "Carpeta elegida. Se guarda musicline-sync.json automáticamente."
                : "Elige una carpeta para guardar favoritos, playlists y ajustes.", 14, MUTED, false);
        box.addView(syncState);
        Button chooseSync = new Button(this);
        chooseSync.setText(SyncManager.hasFolder(store)
                ? "Cambiar carpeta de sincronización" : "Elegir carpeta de sincronización");
        chooseSync.setOnClickListener(v -> chooseSyncFolder());
        box.addView(chooseSync);
        Button syncNow = new Button(this);
        syncNow.setText("Sincronizar ahora");
        syncNow.setOnClickListener(v -> syncNowUi());
        box.addView(syncNow);
        Switch autoBackup = new Switch(this);
        autoBackup.setText(SyncManager.hasFolder(store)
                ? "Respaldo automático diario en la carpeta"
                : "Respaldo automático (elige carpeta primero)");
        autoBackup.setChecked(store.autoBackup());
        autoBackup.setOnCheckedChangeListener((v, checked) -> {
            store.setAutoBackup(checked);
            if (checked) {
                if (SyncManager.hasFolder(store)) {
                    store.setLastAutoBackupAt(0);
                    SyncManager.autoBackupIfDue(this, store);
                } else {
                    Toast.makeText(this,
                            "Elige una carpeta para activar el respaldo automático.",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        box.addView(autoBackup);
        Button restore = new Button(this);
        restore.setText("Restaurar respaldo automático");
        restore.setOnClickListener(v -> restoreAutoBackupUi());
        box.addView(restore);

        box.addView(text("Estabilidad", 16, TEXT, true));
        Button diagnostics = new Button(this);
        diagnostics.setText("Ver diagnóstico de errores");
        diagnostics.setOnClickListener(v -> showDiagnostics());
        box.addView(diagnostics);

        box.addView(text("Respaldo", 16, TEXT, true));
        Button exportBtn = new Button(this);
        exportBtn.setText("Exportar respaldo (JSON)");
        exportBtn.setOnClickListener(v -> exportBackup());
        box.addView(exportBtn);
        Button importBtn = new Button(this);
        importBtn.setText("Importar respaldo (JSON)");
        importBtn.setOnClickListener(v -> importBackup());
        box.addView(importBtn);

        new AlertDialog.Builder(this)
                .setTitle("Ajustes de musicLINE")
                .setView(scroll)
                .setPositiveButton("Listo", null)
                .show();
    }

    // ---------- Respaldo ----------
    private void exportBackup() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "musicline-respaldo.json");
        try { startActivityForResult(i, 101); }
        catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos.", Toast.LENGTH_LONG).show();
        }
    }

    private void importBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, 102); }
        catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == 103) {
            SyncManager.saveFolderPermission(this, store, uri);
            Toast.makeText(this, "Carpeta de sincronización guardada ✓",
                    Toast.LENGTH_LONG).show();
            syncNowUi();
        } else if (requestCode == 101) {
            new Thread(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(store.exportJson().getBytes(StandardCharsets.UTF_8));
                    main.post(() -> Toast.makeText(this,
                            "Respaldo exportado ✓ (favoritos, playlists, historial y ajustes)",
                            Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    main.post(() -> Toast.makeText(this,
                            "No se pudo exportar: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }, "musicline-backup").start();
        } else if (requestCode == 102) {
            new Thread(() -> {
                try {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(
                            getContentResolver().openInputStream(uri), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    }
                    String summary = store.importJson(sb.toString());
                    main.post(() -> {
                        Toast.makeText(this, "Respaldo importado ✓: " + summary,
                                Toast.LENGTH_LONG).show();
                        PlaybackService svc = PlaybackService.get();
                        if (svc != null) svc.applyAudioFx();
                        if (mode == 2) showLibrary(); else refreshPlayerUi();
                    });
                } catch (Exception e) {
                    main.post(() -> Toast.makeText(this,
                            "No se importó nada. Archivo inválido: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }, "musicline-backup").start();
        }
    }

    // ---------- Enlaces compartidos ----------
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String shared = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            shared = intent.getData().toString();
        }
        if (shared == null) return;
        if (PlaylistImporter.looksLikePlaylist(shared)) {
            importPlaylistText(shared);
            return;
        }
        Matcher m = Pattern.compile(
                "https?://(?:www\\.|m\\.|music\\.)?(?:youtube\\.com/(?:watch\\?[^\\s]*|shorts/[^\\s]+|live/[^\\s]+)|youtu\\.be/[^\\s]+)")
                .matcher(shared);
        if (!m.find()) {
            Toast.makeText(this, "Ese enlace no parece de YouTube.", Toast.LENGTH_LONG).show();
            return;
        }
        final String url = m.group();
        statusText.setText("Abriendo enlace compartido…");
        progress.setVisibility(View.VISIBLE);
        FastExtractor.resolve(this, url, store.streamQuality(),
                FastExtractor.PRIORITY_USER, false,
                new FastExtractor.ResolveCallback() {
                    @Override public void onResolved(FastExtractor.Resolved r) {
                        progress.setVisibility(View.GONE);
                        Song song = new Song(
                                r.title.isEmpty() ? "Canción compartida" : r.title,
                                r.artist, url, r.thumb, r.duration);
                        List<Song> one = new ArrayList<>();
                        one.add(song);
                        statusText.setText("Reproduciendo enlace compartido. Puedes descargarla "
                                + "o agregarla a una playlist desde el reproductor.");
                        playSongs(one, 0);
                    }
                    @Override public void onError(Exception e) {
                        progress.setVisibility(View.GONE);
                        statusText.setText(PlaybackService.friendlyError(e));
                    }
                });
    }

    // ---------- Letras ----------
    private LinearLayout buildLyricsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setPadding(dp(20), dp(16), dp(20), dp(20));
        TextView close = text("⌄  Letra", 16, MUTED, true);
        close.setPadding(0, dp(4), 0, dp(8));
        close.setOnClickListener(v -> lyricsPage.setVisibility(View.GONE));
        page.addView(close);
        lyricsTitle = text("", 18, TEXT, true);
        page.addView(lyricsTitle);
        lyricsScroll = new ScrollView(this);
        ScrollView scroll = lyricsScroll;
        lyricsBody = text("", 19, MUTED, false);
        lyricsBody.setLineSpacing(0, 1.35f);
        lyricsBody.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(lyricsBody);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return page;
    }

    private void openLyrics() {
        PlaybackService svc = PlaybackService.get();
        Song song = svc != null ? svc.currentSong() : null;
        if (song == null) {
            Toast.makeText(this, "Primero reproduce una canción.", Toast.LENGTH_SHORT).show();
            return;
        }
        lyricsPage.setVisibility(View.VISIBLE);
        lyricsTitle.setText(song.title);
        if (song.url.equals(lyricsForUrl) && currentLyrics != null) {
            updateLyricsHighlight();
            return;
        }
        lyricsForUrl = song.url;
        lastLyricsIdx = -1;
        currentLyrics = null;
        lyricsBody.setText("Buscando letra en LRCLIB…");
        new Thread(() -> {
            try {
                Lyrics.Result r = Lyrics.fetch(song);
                main.post(() -> {
                    if (!song.url.equals(lyricsForUrl)) return;
                    currentLyrics = r;
                    if (r.lines.isEmpty()) {
                        lyricsBody.setText("No se encontró letra para esta canción en LRCLIB.");
                    } else {
                        updateLyricsHighlight();
                    }
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (song.url.equals(lyricsForUrl)) {
                        lyricsBody.setText("No se pudo cargar la letra: " +
                                PlaybackService.friendlyError(e));
                    }
                });
            }
        }, "musicline-lyrics").start();
    }

    private void updateLyricsHighlight() {
        if (currentLyrics == null || currentLyrics.lines.isEmpty()) return;
        PlaybackService svc = PlaybackService.get();
        int pos = svc != null ? svc.positionMs() : 0;
        int currentIdx = -1;
        if (currentLyrics.synced) {
            for (int i = 0; i < currentLyrics.lines.size(); i++) {
                long t = currentLyrics.lines.get(i).timeMs;
                if (t >= 0 && t <= pos) currentIdx = i;
            }
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < currentLyrics.lines.size(); i++) {
            String line = currentLyrics.lines.get(i).text;
            int start = sb.length();
            sb.append(line.isEmpty() ? "♪" : line).append("\n");
            int end = sb.length();
            if (i == currentIdx) {
                sb.setSpan(new ForegroundColorSpan(Color.WHITE), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new BackgroundColorSpan(Color.parseColor("#0B3D24")), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(1.22f), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                sb.setSpan(new ForegroundColorSpan(MUTED), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        lyricsBody.setText(sb);
        if (currentIdx >= 0 && currentIdx != lastLyricsIdx && lyricsScroll != null) {
            lastLyricsIdx = currentIdx;
            final int idx = currentIdx;
            lyricsBody.post(() -> {
                if (lyricsBody.getLayout() != null && idx < lyricsBody.getLayout().getLineCount()) {
                    int y = lyricsBody.getLayout().getLineTop(idx) - dp(160);
                    if (store != null && store.reduceAnimations()) lyricsScroll.scrollTo(0, Math.max(0, y));
                    else lyricsScroll.smoothScrollTo(0, Math.max(0, y));
                }
            });
        }
    }

    // ================= Adaptador =================
    private class SongAdapter extends BaseAdapter {
        @Override public int getCount() {
            if (mode == 0) return homeRows.size();
            return mode == 2 ? libraryRows.size() : currentResults.size();
        }
        @Override public Object getItem(int position) {
            if (mode == 0) return homeRows.get(position);
            return mode == 2 ? libraryRows.get(position) : currentResults.get(position);
        }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean isEnabled(int position) {
            if (mode == 0) return true;
            if (mode != 2) return true;
            Row r = libraryRows.get(position);
            return !"header".equals(r.kind);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (mode == 0) {
                Row item = homeRows.get(position);
                if ("section".equals(item.kind)) {
                    LinearLayout box = new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(16), dp(18), dp(16), dp(8));
                    if (item.subtitle != null && !item.subtitle.isEmpty()) {
                        TextView sub = text(item.subtitle, 14, MUTED, false);
                        box.addView(sub);
                    }
                    TextView title = text(item.label, 26, TEXT, true);
                    box.addView(title);
                    box.setLayoutParams(new AbsListView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    return box;
                }
                if ("cards".equals(item.kind)) return animateIn(cardsRow(item), position);
                if ("header".equals(item.kind)) {
                    TextView header = text(item.label, 15, MUTED, false);
                    header.setPadding(dp(16), dp(8), dp(16), dp(12));
                    return header;
                }
                return animateIn(songRow(item.song, item.section), position);
            }
            if (mode == 2) {
                Row item = libraryRows.get(position);
                if ("header".equals(item.kind)) {
                    TextView header = text(item.label, 15, MUTED, true);
                    header.setPadding(dp(16), dp(16), dp(16), dp(6));
                    header.setLayoutParams(new AbsListView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    return header;
                }
                if ("action".equals(item.kind) || "playlist".equals(item.kind)) {
                    TextView row = text(item.label, 16, TEXT, false);
                    row.setPadding(dp(16), dp(12), dp(16), dp(12));
                    row.setBackground(cardBg());
                    LinearLayout wrap = new LinearLayout(MainActivity.this);
                    wrap.setPadding(dp(12), dp(4), dp(12), dp(4));
                    wrap.addView(row, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    if ("playlist".equals(item.kind)) {
                        TextView menu = text("⋮", 20, MUTED, true);
                        menu.setPadding(dp(12), dp(10), dp(8), dp(10));
                        menu.setOnClickListener(v -> playlistMenu(item.playlistIndex));
                        wrap.addView(menu);
                    }
                    return wrap;
                }
                return songRow(item.song, item.section);
            }
            return songRow(currentResults.get(position), "results");
        }

        private View animateIn(View view, int position) {
            if (store != null && !store.reduceAnimations() && position < 10
                    && animatedRows.add(position)) {
                view.setAlpha(0f);
                view.setTranslationY(dp(14));
                view.animate().alpha(1f).translationY(0f)
                        .setStartDelay(position * 45L).setDuration(220).start();
            }
            return view;
        }

        private View cardsRow(final Row item) {
            HorizontalScrollView scroll = new HorizontalScrollView(MainActivity.this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(16), dp(4), dp(16), dp(18));
            List<Song> songs = item.songs != null ? item.songs : new ArrayList<>();
            if (songs.isEmpty()) {
                row.addView(text("Cargando…", 15, MUTED, false));
            }
            for (int i = 0; i < songs.size(); i++) {
                final int idx = i;
                final Song song = songs.get(i);
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(dp(168),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                cardLp.rightMargin = dp(14);
                card.setLayoutParams(cardLp);
                card.setBackground(cardBg());
                card.setPadding(dp(10), dp(10), dp(10), dp(12));
                ImageView cover = new ImageView(MainActivity.this);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cover.setBackground(rounded(SURFACE2, 18));
                roundClip(cover, 18);
                card.addView(cover, new LinearLayout.LayoutParams(dp(148), dp(148)));
                loadCover(song, cover);
                TextView title = text(song.title, 15, TEXT, true);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(0, dp(8), 0, 0);
                card.addView(title);
                TextView artist = text(song.artist, 13, MUTED, false);
                artist.setSingleLine(true);
                artist.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(artist);
                card.setOnClickListener(v -> playSongs(songs, idx));
                card.setOnLongClickListener(v -> { songMenu(song); return true; });
                row.addView(card);
            }
            scroll.addView(row);
            scroll.setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return scroll;
        }

        private View songRow(final Song song, String section) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(8), dp(8));
            PlaybackService svc0 = PlaybackService.get();
            boolean current0 = svc0 != null && svc0.currentSong() != null &&
                    svc0.currentSong().url.equals(song.url);
            if (current0) {
                GradientDrawable bg = gradient(SURFACE, Color.parseColor("#050807"), 22);
                bg.setStroke(dp(1), ACCENT);
                row.setBackground(bg);
            } else {
                row.setBackground(cardBg());
            }
            ViewGroup.LayoutParams rowLp = new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            row.setLayoutParams(rowLp);

            ImageView cover = new ImageView(MainActivity.this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(rounded(SURFACE2, 16));
            roundClip(cover, 16);
            row.addView(cover, new LinearLayout.LayoutParams(dp(56), dp(56)));
            loadCover(song, cover);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, dp(8), 0);
            PlaybackService svc = PlaybackService.get();
            boolean isCurrent = svc != null && svc.currentSong() != null &&
                    svc.currentSong().url.equals(song.url);
            TextView title = text((isCurrent ? "♪ " : "") + song.title, 16,
                    isCurrent ? ACCENT : TEXT, isCurrent);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            Downloads.Entry entry = downloads.find(song.url);
            String sub = song.artist;
            if ("downloads".equals(section) && entry != null) {
                sub = Downloads.stateText(entry) +
                        (song.durationText().isEmpty() ? "" : " · " + song.durationText());
            } else if (entry != null && entry.state == Downloads.ST_DONE) {
                sub = song.artist + " · ✓ offline";
            } else if (entry != null && entry.state == Downloads.ST_DOWNLOADING) {
                sub = song.artist + " · ⬇ " + entry.percent() + "%";
            }
            TextView artist = text(sub, 13, MUTED, false);
            artist.setSingleLine(true);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            texts.addView(artist);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            if (mode != 0) {
                TextView dur = text(song.durationText(), 13, MUTED, false);
                row.addView(dur);
                TextView dl = text(downloadIcon(song), 19,
                        entry != null && entry.state == Downloads.ST_DONE ? ACCENT : MUTED, true);
                dl.setPadding(dp(10), dp(8), dp(4), dp(8));
                dl.setOnClickListener(v -> toggleDownload(song));
                row.addView(dl);
            }

            if (isCurrent) {
                EqView eq = new EqView();
                eq.setPlaying(svc != null && svc.isPlaying());
                LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(dp(36), dp(26));
                eqLp.setMargins(dp(4), 0, dp(4), 0);
                row.addView(eq, eqLp);
            }
            TextView menu = text("⋮", 20, MUTED, true);
            menu.setPadding(dp(6), dp(8), dp(8), dp(8));
            menu.setOnClickListener(v -> songMenu(song));
            row.addView(menu);
            return row;
        }

        private String downloadIcon(Song song) {
            Downloads.Entry e = downloads.find(song.url);
            if (e == null) return "⬇";
            switch (e.state) {
                case Downloads.ST_DONE: return "✓";
                case Downloads.ST_DOWNLOADING: return "⏸";
                case Downloads.ST_QUEUED: return "⏳";
                case Downloads.ST_PAUSED: return "▶";
                case Downloads.ST_ERROR: return "↻";
                case Downloads.ST_BROKEN: return "🛠";
                default: return "⬇";
            }
        }
    }
}
