package cloud.joganuvem;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.BuildConfig;
import com.limelight.R;
import com.limelight.binding.PlatformBinding;
import com.limelight.preferences.GlPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Tela principal do Joga Nuvem Android (Neon Dusk).
 *
 * Fluxo completo em um unico APK:
 *  - Entrar / Criar conta (Bearer token cifrado via Android Keystore)
 *  - Inicio com saldo, status de controle (Bluetooth/USB-OTG ou touch virtual),
 *    presets de qualidade/controle, fila com aviso por e-mail, aceite de oferta,
 *    pareamento automatico por certificado e abertura direta do GTA VI no Game.
 *  - Comprar horas com PIX (QR Code + copia e cola + confirmacao automatica)
 *  - Extrato dos ultimos 30 lancamentos
 *  - Ajustes (video, controle virtual/fisico, ao vivo, atualizacoes, Sobre/GPLv3)
 */
public class JnMainActivity extends Activity {
    private static final int TAB_HOME = 0;
    private static final int TAB_BUY = 1;
    private static final int TAB_HISTORY = 2;
    private static final int TAB_SETTINGS = 3;

    private static final String DISCORD_URL = "https://discord.gg/SJhZKwut27";
    private static final String ANDROID_REPO_URL = "https://github.com/FrankieScheuer/joganuvem-android";
    private static final String MOONLIGHT_URL = "https://github.com/moonlight-stream/moonlight-android";
    private static final String GPL_URL = "https://www.gnu.org/licenses/gpl-3.0.html";

    private JnPrefs prefs;
    private JnApi api;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();

    private FrameLayout rootFrame;
    private LinearLayout rootShell;
    private FrameLayout contentHost;
    private LinearLayout bottomNavWrap;
    private LinearLayout bottomNav;
    private final TextView[] navButtons = new TextView[4];
    private final ImageView[] navIcons = new ImageView[4];
    private final LinearLayout[] navPills = new LinearLayout[4];

    private int insetTop = 0;
    private int insetBottom = 0;
    private int insetImeBottom = 0;
    private boolean insetsApplied = false;

    private int currentTab = TAB_HOME;
    private boolean signupMode = false;
    private boolean passwordVisible = false;
    private String draftAuthEmail = "";
    private String currentAuthError = null;
    private boolean inAuthScreen = false;

    private JnApi.MeState meState;
    private JnApi.SessionState sessionState;
    private JnApi.AndroidRelease latestRelease;
    private List<JnApi.HistoryItem> historyItems = new ArrayList<>();
    private boolean historyLoaded = false;

    // Estado de fluxo de fila/conexao
    private final AtomicBoolean flowCancelled = new AtomicBoolean(true);
    private boolean flowRunning = false;
    private String connectingMessage = null;
    private boolean launchedGameForTicket = false;
    private int launchedTicketId = -1;
    private int offeredAlertTicketId = -1;

    // Estado de PIX e cupons
    private JnApi.Pack selectedPack = null;
    private JnApi.CouponInfo appliedCoupon = null;
    private String draftPixName = "";
    private String draftPixCpf = "";
    private String draftCouponCode = "";
    private JnApi.PixCharge activePix = null;
    private Bitmap cachedPixQrBitmap = null;
    private String cachedPixQrId = null;
    private final AtomicBoolean pixCancelled = new AtomicBoolean(true);

    // Referencias diretas aos contadores (atualizados a cada 1s sem recriar a tela nem zerar o scroll)
    private TextView tvSessionCountdown = null;
    private TextView tvPixCountdown = null;

    // Tick de 1s para contagem regressiva de oferta/sessao/PIX
    private long lastSessionSyncMs = 0;
    private long lastPixCreatedMs = 0;
    private final Runnable countdownTicker = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing()) {
                updateCountdownsInPlace();
                ui.postDelayed(this, 1000);
            }
        }
    };

    private void updateCountdownsInPlace() {
        if (activePix != null && currentTab == TAB_BUY && tvPixCountdown != null) {
            int elapsed = (int) ((System.currentTimeMillis() - lastPixCreatedMs) / 1000L);
            int left = Math.max(0, activePix.expiresIn - elapsed);
            tvPixCountdown.setText("Expira em " + JnFormat.countdownText(left) + " · crédito automático após pagar");
        }
        if (sessionState != null && currentTab == TAB_HOME && tvSessionCountdown != null) {
            int elapsed = (int) ((System.currentTimeMillis() - lastSessionSyncMs) / 1000L);
            int remaining = Math.max(0, sessionState.seconds - elapsed);
            if ("offered".equals(sessionState.state)) {
                tvSessionCountdown.setText("Tempo para aceitar: " + JnFormat.countdownText(remaining));
            } else if ("ready".equals(sessionState.state)) {
                tvSessionCountdown.setText(remaining > 0
                        ? "Tempo restante: " + JnFormat.countdownText(remaining)
                        : "Sessão encerrando…");
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        insetTop = resolveFallbackStatusBarHeight();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(0xFF0E0E18);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                w.setDecorFitsSystemWindows(false);
            } else {
                w.getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            }
        }

        prefs = new JnPrefs(this);
        api = new JnApi(prefs);

        buildRootShell();
        probeGlRendererIfNeeded();
        // Gera o par de chaves cliente em segundo plano para acelerar o primeiro pareamento.
        bg.execute(() -> PlatformBinding.getCryptoProvider(getApplicationContext()).getClientCertificate());

        if (api.hasToken()) {
            showLoading("Conectando ao Joga Nuvem…");
            refreshAll(true);
        } else {
            renderAuth(null);
        }
        checkUpdatesInBackground();
    }

    private int resolveFallbackStatusBarHeight() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : JnUi.dp(this, 24);
    }

    private int getSafeTopPx() {
        return Math.max(insetTop, JnUi.dp(this, 20));
    }

    private int getSafeBottomPx() {
        return insetBottom;
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(countdownTicker);
        ui.postDelayed(countdownTicker, 1000);
        if (api.hasToken() && meState != null && !flowRunning) {
            refreshAll(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(countdownTicker);
    }

    @Override
    public void onBackPressed() {
        if (meState != null) {
            if (currentTab == TAB_BUY && activePix != null) {
                selectTab(TAB_HOME);
                return;
            }
            if (currentTab == TAB_BUY && selectedPack != null) {
                selectedPack = null;
                appliedCoupon = null;
                draftCouponCode = "";
                renderCurrentTab();
                return;
            }
            if (currentTab != TAB_HOME) {
                selectTab(TAB_HOME);
                return;
            }
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelFlow();
        cancelPixPoll();
        ui.removeCallbacksAndMessages(null);
        bg.shutdownNow();
    }

    private void buildRootShell() {
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(getResources().getColor(R.color.jn_bg));

        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);

        contentHost = new FrameLayout(this);
        rootShell.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomNavWrap = new LinearLayout(this);
        bottomNavWrap.setOrientation(LinearLayout.VERTICAL);
        bottomNavWrap.setBackgroundColor(0xFF0E0E18);
        bottomNavWrap.setVisibility(View.GONE);

        View navDivider = new View(this);
        navDivider.setBackgroundColor(0xFF22243A);
        bottomNavWrap.addView(navDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, JnUi.dp(this, 1)));

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setPadding(JnUi.dp(this, 8), JnUi.dp(this, 7), JnUi.dp(this, 8), JnUi.dp(this, 9));

        String[] labels = {"Início", "Horas", "Extrato", "Ajustes"};
        int[] icons = {R.drawable.ic_jn_home, R.drawable.ic_jn_bolt, R.drawable.ic_jn_history, R.drawable.ic_jn_settings};
        for (int i = 0; i < labels.length; i++) {
            final int tabIndex = i;
            LinearLayout tabItem = new LinearLayout(this);
            tabItem.setOrientation(LinearLayout.VERTICAL);
            tabItem.setGravity(Gravity.CENTER);
            tabItem.setPadding(JnUi.dp(this, 2), JnUi.dp(this, 3), JnUi.dp(this, 2), JnUi.dp(this, 2));
            tabItem.setClickable(true);
            tabItem.setFocusable(true);
            tabItem.setOnClickListener(v -> selectTab(tabIndex));

            LinearLayout pill = new LinearLayout(this);
            pill.setGravity(Gravity.CENTER);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            int icoSz = JnUi.dp(this, 20);
            pill.addView(iv, new LinearLayout.LayoutParams(icoSz, icoSz));
            tabItem.addView(pill, new LinearLayout.LayoutParams(JnUi.dp(this, 52), JnUi.dp(this, 28)));

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setGravity(Gravity.CENTER);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            lbl.setPadding(0, JnUi.dp(this, 2), 0, 0);
            tabItem.addView(lbl);

            bottomNav.addView(tabItem, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navButtons[i] = lbl;
            navIcons[i] = iv;
            navPills[i] = pill;
        }
        bottomNavWrap.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootShell.addView(bottomNavWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootFrame.addView(rootShell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            rootFrame.setOnApplyWindowInsetsListener((v, insets) -> {
                int newTop;
                int newBottom;
                int newIme = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    newTop = sys.top;
                    newBottom = sys.bottom;
                    newIme = ime.bottom;
                } else {
                    newTop = insets.getSystemWindowInsetTop();
                    newBottom = insets.getSystemWindowInsetBottom();
                }
                boolean changed = !insetsApplied || newTop != insetTop || newBottom != insetBottom;
                insetTop = newTop;
                insetBottom = newBottom;
                insetImeBottom = newIme;
                insetsApplied = true;

                bottomNavWrap.setPadding(0, 0, 0, insetBottom);
                int keyboardExtra = Math.max(0, insetImeBottom - (bottomNavWrap.getVisibility() == View.VISIBLE ? insetBottom : 0));
                rootShell.setPadding(0, 0, 0, keyboardExtra);

                if (changed) {
                    ui.post(() -> {
                        if (meState != null) {
                            renderCurrentTab();
                        } else if (inAuthScreen) {
                            renderAuth(currentAuthError);
                        }
                    });
                }
                return insets;
            });
        }

        setContentView(rootFrame);
    }

    /**
     * Mesmo detector de GPU OpenGL do PcView: permite ao MediaCodecHelper escolher
     * o decodificador hardware otimo sem falhas de chipset.
     */
    private void probeGlRendererIfNeeded() {
        GlPreferences glPrefs = GlPreferences.readPreferences(this);
        if (glPrefs.savedFingerprint.equals(Build.FINGERPRINT) && !glPrefs.glRenderer.isEmpty()) {
            return;
        }
        try {
            final GLSurfaceView glView = new GLSurfaceView(this);
            glView.setEGLContextClientVersion(2);
            glView.setRenderer(new GLSurfaceView.Renderer() {
                @Override
                public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                    String renderer = gl.glGetString(GL10.GL_RENDERER);
                    if (renderer != null && !renderer.isEmpty()) {
                        GlPreferences p = GlPreferences.readPreferences(JnMainActivity.this);
                        p.glRenderer = renderer;
                        p.savedFingerprint = Build.FINGERPRINT;
                        p.writePreferences();
                    }
                    ui.post(() -> rootFrame.removeView(glView));
                }

                @Override
                public void onSurfaceChanged(GL10 gl, int w, int h) {}

                @Override
                public void onDrawFrame(GL10 gl) {}
            });
            rootFrame.addView(glView, new FrameLayout.LayoutParams(1, 1));
        } catch (Exception ignored) {
        }
    }

    private void checkUpdatesInBackground() {
        bg.execute(() -> {
            JnApi.AndroidRelease rel = api.checkAndroidRelease();
            if (rel != null && rel.versionCode > BuildConfig.VERSION_CODE) {
                ui.post(() -> {
                    latestRelease = rel;
                    if (meState != null && (currentTab == TAB_HOME || currentTab == TAB_SETTINGS)) {
                        renderCurrentTab();
                    }
                });
            }
        });
    }

    private void updateNavHighlight() {
        for (int i = 0; i < navButtons.length; i++) {
            boolean active = (i == currentTab);
            navButtons[i].setTextColor(active ? 0xFFF5F7FB : 0xFF747E9B);
            navButtons[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (navIcons[i] != null) {
                navIcons[i].setColorFilter(active ? 0xFFFFB867 : 0xFF747E9B, PorterDuff.Mode.SRC_IN);
            }
            if (navPills[i] != null) {
                navPills[i].setBackground(active
                        ? JnUi.roundRect(0x28FF5C8A, 0x44FFB867, JnUi.dp(this, 1), JnUi.dp(this, 999))
                        : null);
            }
        }
    }

    private void selectTab(int tab) {
        currentTab = tab;
        updateNavHighlight();
        if (tab == TAB_HISTORY && !historyLoaded) {
            loadHistory();
        }
        renderCurrentTab();
    }

    private void showLoading(String message) {
        inAuthScreen = false;
        bottomNavWrap.setVisibility(View.GONE);
        contentHost.removeAllViews();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(JnUi.dp(this, 24), JnUi.dp(this, 24), JnUi.dp(this, 24), JnUi.dp(this, 24));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.jn_logo);
        box.addView(logo, new LinearLayout.LayoutParams(JnUi.dp(this, 68), JnUi.dp(this, 68)));
        box.addView(JnUi.spacer(this, 18));

        ProgressBar pb = new ProgressBar(this);
        box.addView(pb, new LinearLayout.LayoutParams(JnUi.dp(this, 32), JnUi.dp(this, 32)));
        box.addView(JnUi.spacer(this, 14));

        TextView msg = JnUi.text(this, message, 14.5f, R.color.jn_text_2, false);
        msg.setGravity(Gravity.CENTER);
        box.addView(msg);

        contentHost.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void refreshAll(boolean autoResumeQueue) {
        bg.execute(() -> {
            try {
                JnApi.MeState me = api.me();
                JnApi.SessionState sess = null;
                try {
                    sess = api.session();
                } catch (JnApi.ApiException ignored) {
                }
                final JnApi.SessionState finalSess = sess;
                ui.post(() -> {
                    meState = me;
                    if (finalSess != null) {
                        sessionState = finalSess;
                        lastSessionSyncMs = System.currentTimeMillis();
                        if ("idle".equals(finalSess.state)) {
                            launchedGameForTicket = false;
                            launchedTicketId = -1;
                        }
                    }
                    bottomNavWrap.setVisibility(View.VISIBLE);
                    updateNavHighlight();
                    renderCurrentTab();

                    if (autoResumeQueue && sessionState != null && sessionState.id != null
                            && ("waiting".equals(sessionState.state)
                            || "offered".equals(sessionState.state)
                            || "cleanup".equals(sessionState.state))) {
                        startQueueLoop(sessionState);
                    }
                });
            } catch (JnApi.SessionExpiredException e) {
                ui.post(() -> handleSessionExpired(e.getMessage()));
            } catch (JnApi.ApiException e) {
                ui.post(() -> {
                    if (meState == null) {
                        renderAuth(e.getMessage());
                    } else {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void handleSessionExpired(String msg) {
        cancelFlow();
        cancelPixPoll();
        meState = null;
        sessionState = null;
        historyItems.clear();
        historyLoaded = false;
        activePix = null;
        cachedPixQrBitmap = null;
        cachedPixQrId = null;
        selectedPack = null;
        appliedCoupon = null;
        draftPixName = "";
        draftPixCpf = "";
        draftCouponCode = "";
        renderAuth(msg != null ? msg : "Sua sessão expirou. Entre novamente.");
    }

    // ==================== TELA DE AUTENTICACAO ====================

    private void renderAuth(String errorMsg) {
        inAuthScreen = true;
        currentAuthError = errorMsg;
        bottomNavWrap.setVisibility(View.GONE);
        contentHost.removeAllViews();

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int heroH = Math.max(JnUi.dp(this, 360), (int) (screenH * 0.60f));

        FrameLayout authLayer = new FrameLayout(this);
        authLayer.setBackgroundColor(getResources().getColor(R.color.jn_bg));

        // Poster GTA VI em tela cheia no topo (Jason & Lucia 100% visiveis, sem nada sobre os rostos)
        ImageView bgArt = new ImageView(this);
        bgArt.setImageResource(R.drawable.jn_auth_bg);
        bgArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        authLayer.addView(bgArt, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroH));

        // Vinheta superior suave apenas atras da status bar e marca
        View topFade = new View(this);
        topFade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x9909090D, 0x3309090D, 0x0009090D}));
        authLayer.addView(topFade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, getSafeTopPx() + JnUi.dp(this, 96)));

        // Dissolve inferior cinematografico da imagem para o fundo escuro
        int bottomFadeH = (int) (heroH * 0.52f);
        View bottomFade = new View(this);
        bottomFade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x0009090D, 0xA809090D, 0xFF09090D}));
        FrameLayout.LayoutParams lpBf = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bottomFadeH);
        lpBf.topMargin = heroH - bottomFadeH + JnUi.dp(this, 2);
        authLayer.addView(bottomFade, lpBf);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // Barra superior limpa (marca apenas na esquerda — rosto do Jason 100% livre na direita!)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(JnUi.dp(this, 20), getSafeTopPx() + JnUi.dp(this, 12), JnUi.dp(this, 20), JnUi.dp(this, 10));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.jn_logo);
        topBar.addView(logo, new LinearLayout.LayoutParams(JnUi.dp(this, 36), JnUi.dp(this, 36)));

        TextView brandTxt = JnUi.text(this, "Joga Nuvem", 19f, R.color.jn_white, true);
        brandTxt.setPadding(JnUi.dp(this, 10), 0, 0, 0);
        topBar.addView(brandTxt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrap.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Janela aberta elastica que mostra Jason & Lucia inteiros e ancora o painel embaixo (zero vazio preto!)
        View heroWindow = new View(this);
        int minHeroGap = Math.max(JnUi.dp(this, 150), (int) (screenH * 0.23f));
        heroWindow.setMinimumHeight(minHeroGap);
        wrap.addView(heroWindow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Painel inferior estilo Bottom Sheet de vidro fosco ancorado na base da tela (borda apenas no topo)
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        float r = JnUi.dp(this, 28);
        float[] topRadii = new float[]{r, r, r, r, 0, 0, 0, 0};
        GradientDrawable sheetRim = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x55FFB867, 0x66FF5C8A, 0x558B5CF6});
        sheetRim.setCornerRadii(topRadii);
        GradientDrawable sheetFill = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF7151424, 0xFF0E0E18});
        sheetFill.setCornerRadii(topRadii);
        LayerDrawable sheetBg = new LayerDrawable(new Drawable[]{sheetRim, sheetFill});
        sheetBg.setLayerInset(1, 0, JnUi.dp(this, 1), 0, 0);
        sheet.setBackground(sheetBg);
        int spH = JnUi.dp(this, 22);
        sheet.setPadding(spH, JnUi.dp(this, 12), spH, getSafeBottomPx() + JnUi.dp(this, 22));

        // Alca sutil de Bottom Sheet
        View handle = new View(this);
        handle.setBackground(JnUi.roundRect(0x38FFFFFF, 0, 0, JnUi.dp(this, 999)));
        LinearLayout.LayoutParams lpHandle = new LinearLayout.LayoutParams(JnUi.dp(this, 38), JnUi.dp(this, 4));
        lpHandle.gravity = Gravity.CENTER_HORIZONTAL;
        lpHandle.bottomMargin = JnUi.dp(this, 14);
        sheet.addView(handle, lpHandle);

        // Cabecalho do sheet: Eyebrow + badge RTX 5080 (fora dos rostos!)
        LinearLayout sheetEyebrowRow = new LinearLayout(this);
        sheetEyebrowRow.setOrientation(LinearLayout.HORIZONTAL);
        sheetEyebrowRow.setGravity(Gravity.CENTER_VERTICAL);
        sheetEyebrowRow.addView(JnUi.eyebrow(this, "GTA VI na nuvem"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheetEyebrowRow.addView(JnUi.glassBadge(this, "● RTX 5080 · 60 FPS", 0xFF34D399, 0xFF34D399));
        sheet.addView(sheetEyebrowRow, JnUi.lpMatchWrap(0, 4, this));

        sheet.addView(JnUi.text(this,
                signupMode ? "Crie sua conta grátis" : "Entre e jogue em segundos",
                23f, R.color.jn_white, true), JnUi.lpMatchWrap(2, 16, this));

        // Seletor segmentado (Entrar | Criar conta)
        LinearLayout segTrack = new LinearLayout(this);
        segTrack.setOrientation(LinearLayout.HORIZONTAL);
        segTrack.setBackground(JnUi.roundRect(0xFF0A0A12, 0xFF24263C, JnUi.dp(this, 1), JnUi.dp(this, 14)));
        int sp = JnUi.dp(this, 4);
        segTrack.setPadding(sp, sp, sp, sp);

        final EditText etEmail = JnUi.input(this, "voce@exemplo.com",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etEmail.setMinHeight(JnUi.dp(this, 52));
        if (!draftAuthEmail.isEmpty()) etEmail.setText(draftAuthEmail);

        TextView tabLogin = new TextView(this);
        tabLogin.setText("Entrar");
        tabLogin.setGravity(Gravity.CENTER);
        tabLogin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tabLogin.setTypeface(signupMode ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        tabLogin.setTextColor(signupMode ? 0xFF8F99B5 : 0xFFF5F7FB);
        tabLogin.setPadding(0, JnUi.dp(this, 11), 0, JnUi.dp(this, 11));
        if (!signupMode) {
            tabLogin.setBackground(JnUi.roundRect(0xFF262038, 0x66FF5C8A, JnUi.dp(this, 1), JnUi.dp(this, 11)));
        }
        tabLogin.setOnClickListener(v -> {
            draftAuthEmail = etEmail.getText().toString();
            signupMode = false;
            renderAuth(null);
        });

        TextView tabSignup = new TextView(this);
        tabSignup.setText("Criar conta");
        tabSignup.setGravity(Gravity.CENTER);
        tabSignup.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tabSignup.setTypeface(signupMode ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabSignup.setTextColor(signupMode ? 0xFFF5F7FB : 0xFF8F99B5);
        tabSignup.setPadding(0, JnUi.dp(this, 11), 0, JnUi.dp(this, 11));
        if (signupMode) {
            tabSignup.setBackground(JnUi.roundRect(0xFF262038, 0x66FF5C8A, JnUi.dp(this, 1), JnUi.dp(this, 11)));
        }
        tabSignup.setOnClickListener(v -> {
            draftAuthEmail = etEmail.getText().toString();
            signupMode = true;
            renderAuth(null);
        });

        segTrack.addView(tabLogin, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        segTrack.addView(tabSignup, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(segTrack, JnUi.lpMatchWrap(0, 18, this));

        sheet.addView(JnUi.text(this, "E-mail", 13f, R.color.jn_text_2, true), JnUi.lpMatchWrap(0, 6, this));
        sheet.addView(etEmail, JnUi.lpMatchWrap(0, 14, this));

        LinearLayout passLabelRow = new LinearLayout(this);
        passLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        passLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        passLabelRow.addView(JnUi.text(this, "Senha", 13f, R.color.jn_text_2, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView togglePass = JnUi.text(this, passwordVisible ? "Ocultar" : "Mostrar",
                12.5f, R.color.jn_c1, true);
        passLabelRow.addView(togglePass);
        sheet.addView(passLabelRow, JnUi.lpMatchWrap(0, 6, this));

        final EditText etPass = JnUi.input(this, signupMode ? "Mínimo 8 caracteres" : "Sua senha",
                JnUi.passwordInputType(passwordVisible));
        etPass.setMinHeight(JnUi.dp(this, 52));
        sheet.addView(etPass, JnUi.lpMatchWrap(0, 12, this));

        togglePass.setOnClickListener(v -> {
            passwordVisible = !passwordVisible;
            int sel = etPass.getSelectionEnd();
            etPass.setInputType(JnUi.passwordInputType(passwordVisible));
            if (sel >= 0) etPass.setSelection(sel);
            togglePass.setText(passwordVisible ? "Ocultar" : "Mostrar");
        });

        final CheckBox cbTerms = new CheckBox(this);
        if (signupMode) {
            cbTerms.setText("Li e aceito os Termos de Uso e a Política de Privacidade");
            cbTerms.setTextColor(getResources().getColor(R.color.jn_text_2));
            cbTerms.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            sheet.addView(cbTerms, JnUi.lpMatchWrap(2, 6, this));

            LinearLayout legalLinks = new LinearLayout(this);
            legalLinks.setOrientation(LinearLayout.HORIZONTAL);
            TextView lkTerms = JnUi.text(this, "Ler Termos", 12.5f, R.color.jn_c2, true);
            lkTerms.setPadding(0, JnUi.dp(this, 4), JnUi.dp(this, 16), JnUi.dp(this, 10));
            lkTerms.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/termos"));
            TextView lkPriv = JnUi.text(this, "Privacidade", 12.5f, R.color.jn_c2, true);
            lkPriv.setPadding(0, JnUi.dp(this, 4), 0, JnUi.dp(this, 10));
            lkPriv.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/privacidade"));
            legalLinks.addView(lkTerms);
            legalLinks.addView(lkPriv);
            sheet.addView(legalLinks);
        }

        // Banner estilizado de erro (so aparece quando houver mensagem)
        final TextView tvErr = JnUi.text(this, errorMsg != null ? errorMsg : "", 13f, R.color.jn_err, false);
        tvErr.setBackground(JnUi.roundRect(0x24F87171, 0x66F87171, JnUi.dp(this, 1), JnUi.dp(this, 12)));
        tvErr.setPadding(JnUi.dp(this, 12), JnUi.dp(this, 10), JnUi.dp(this, 12), JnUi.dp(this, 10));
        tvErr.setVisibility(errorMsg != null && !errorMsg.isEmpty() ? View.VISIBLE : View.GONE);
        sheet.addView(tvErr, JnUi.lpMatchWrap(2, 12, this));

        final Button btnSubmit = JnUi.brandButton(this, signupMode ? "Criar conta grátis" : "Entrar na conta");
        btnSubmit.setMinHeight(JnUi.dp(this, 54));
        btnSubmit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        btnSubmit.setOnClickListener(v -> {
            String email = etEmail.getText().toString().trim();
            String pass = etPass.getText().toString();
            draftAuthEmail = email;
            if (email.isEmpty() || !email.contains("@") || email.length() > 254) {
                tvErr.setText("Informe um e-mail válido.");
                tvErr.setVisibility(View.VISIBLE);
                return;
            }
            if (pass.isEmpty()) {
                tvErr.setText("Informe sua senha.");
                tvErr.setVisibility(View.VISIBLE);
                return;
            }
            if (signupMode) {
                if (pass.length() < 8 || pass.length() > 128) {
                    tvErr.setText("A senha precisa ter de 8 a 128 caracteres.");
                    tvErr.setVisibility(View.VISIBLE);
                    return;
                }
                if (!cbTerms.isChecked()) {
                    tvErr.setText("Aceite os termos de uso para criar a conta.");
                    tvErr.setVisibility(View.VISIBLE);
                    return;
                }
            }
            btnSubmit.setEnabled(false);
            btnSubmit.setText(signupMode ? "Criando conta…" : "Entrando…");
            tvErr.setVisibility(View.GONE);
            final boolean isReg = signupMode;
            bg.execute(() -> {
                try {
                    if (isReg) {
                        api.signup(email, pass, true);
                    } else {
                        api.login(email, pass);
                    }
                    ui.post(() -> {
                        showLoading("Carregando sua conta…");
                        refreshAll(true);
                    });
                } catch (JnApi.ApiException | JnApi.SessionExpiredException ex) {
                    ui.post(() -> {
                        btnSubmit.setEnabled(true);
                        btnSubmit.setText(isReg ? "Criar conta grátis" : "Entrar na conta");
                        tvErr.setText(ex.getMessage());
                        tvErr.setVisibility(View.VISIBLE);
                    });
                }
            });
        });
        sheet.addView(btnSubmit, JnUi.lpMatchWrap(4, 14, this));

        if (!signupMode) {
            TextView forgot = JnUi.text(this, "Esqueci minha senha", 13.5f, R.color.jn_text_2, true);
            forgot.setGravity(Gravity.CENTER);
            forgot.setPadding(0, JnUi.dp(this, 6), 0, JnUi.dp(this, 10));
            forgot.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/esqueci"));
            sheet.addView(forgot, JnUi.lpMatchWrap(0, 4, this));
        }

        // Rodape sutil dentro do sheet
        View sep = new View(this);
        sep.setBackgroundColor(0xFF202236);
        sheet.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, JnUi.dp(this, 1)));

        LinearLayout footRow = new LinearLayout(this);
        footRow.setOrientation(LinearLayout.HORIZONTAL);
        footRow.setGravity(Gravity.CENTER);
        footRow.setPadding(0, JnUi.dp(this, 14), 0, 0);
        footRow.addView(JnUi.tintedIcon(this, R.drawable.ic_jn_gamepad, 16, 0xFFFFB867));
        TextView note = JnUi.text(this,
                "  Touch na tela · Xbox, DualSense e USB-OTG",
                12f, R.color.jn_text_2, false);
        footRow.addView(note);
        sheet.addView(footRow);

        wrap.addView(sheet, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(wrap);
        authLayer.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        contentHost.addView(authLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ==================== RENDERIZACAO DAS ABAS ====================

    private void renderCurrentTab() {
        if (meState == null) return;
        inAuthScreen = false;
        currentAuthError = null;
        tvSessionCountdown = null;
        tvPixCountdown = null;
        contentHost.removeAllViews();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        if (currentTab == TAB_HOME) {
            // Home usa hero full-bleed ate o topo da status bar
            body.setPadding(0, 0, 0, JnUi.dp(this, 24));
            buildHomeTab(body);
        } else {
            int p = JnUi.dp(this, 18);
            body.setPadding(p, getSafeTopPx() + JnUi.dp(this, 18), p, JnUi.dp(this, 28));
            switch (currentTab) {
                case TAB_BUY:
                    buildBuyTab(body);
                    break;
                case TAB_HISTORY:
                    buildHistoryTab(body);
                    break;
                case TAB_SETTINGS:
                    buildSettingsTab(body);
                    break;
            }
        }

        scroll.addView(body);
        contentHost.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ---------- ABA INICIO ----------

    private void buildHomeTab(LinearLayout root) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        boolean hasHours = meState.balance > 0;
        boolean padAttached = JnStreamLauncher.hasPhysicalGamepad(this);
        boolean wifiOk = prefs.isOnUnmeteredWifi();
        boolean hasActiveSess = sessionState != null && sessionState.id != null
                && !"idle".equals(sessionState.state);

        // 1. BARRA SUPERIOR LIMPA (fora da arte — zero sobreposicao nos rostos de Jason & Lucia!)
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(JnUi.dp(this, 18), getSafeTopPx() + JnUi.dp(this, 10), JnUi.dp(this, 18), JnUi.dp(this, 12));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.jn_logo);
        top.addView(logo, new LinearLayout.LayoutParams(JnUi.dp(this, 36), JnUi.dp(this, 36)));

        LinearLayout topTxt = new LinearLayout(this);
        topTxt.setOrientation(LinearLayout.VERTICAL);
        topTxt.setPadding(JnUi.dp(this, 10), 0, JnUi.dp(this, 8), 0);
        topTxt.addView(JnUi.text(this, "Joga Nuvem", 17f, R.color.jn_white, true));
        TextView tvMail = JnUi.text(this, meState.email, 11.5f, R.color.jn_text_2, false);
        tvMail.setSingleLine(true);
        tvMail.setEllipsize(TextUtils.TruncateAt.END);
        topTxt.addView(tvMail);
        top.addView(topTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout balPill = new LinearLayout(this);
        balPill.setOrientation(LinearLayout.HORIZONTAL);
        balPill.setGravity(Gravity.CENTER_VERTICAL);
        balPill.setBackground(JnUi.roundRect(
                0xFF141524,
                hasHours ? 0x8034D399 : 0x80FBBF24,
                JnUi.dp(this, 1), JnUi.dp(this, 999)));
        balPill.setPadding(JnUi.dp(this, 11), JnUi.dp(this, 7), JnUi.dp(this, 11), JnUi.dp(this, 7));
        balPill.setClickable(true);
        balPill.setOnClickListener(v -> selectTab(TAB_BUY));
        balPill.addView(JnUi.tintedIcon(this, R.drawable.ic_jn_bolt, 14, hasHours ? 0xFF34D399 : 0xFFFBBF24));
        balPill.addView(JnUi.text(this, " " + JnFormat.balanceText(meState.balance),
                12.5f, hasHours ? R.color.jn_white : R.color.jn_warn, true));
        LinearLayout.LayoutParams lpBal = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBal.rightMargin = JnUi.dp(this, 8);
        top.addView(balPill, lpBal);

        LinearLayout btnRef = new LinearLayout(this);
        btnRef.setGravity(Gravity.CENTER);
        btnRef.setBackground(JnUi.roundRect(0xFF141524, 0xFF2B2D45, JnUi.dp(this, 1), JnUi.dp(this, 999)));
        btnRef.setClickable(true);
        btnRef.setOnClickListener(v -> refreshAll(false));
        btnRef.addView(JnUi.tintedIcon(this, R.drawable.ic_jn_refresh, 17, 0xFFF5F7FB));
        int refSz = JnUi.dp(this, 36);
        top.addView(btnRef, new LinearLayout.LayoutParams(refSz, refSz));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. CORPO PRINCIPAL (padding lateral 18dp)
        LinearLayout deck = new LinearLayout(this);
        deck.setOrientation(LinearLayout.VERTICAL);
        deck.setPadding(JnUi.dp(this, 18), JnUi.dp(this, 2), JnUi.dp(this, 18), 0);

        // Banner de atualizacao APK (se houver)
        if (latestRelease != null && latestRelease.versionCode > BuildConfig.VERSION_CODE) {
            LinearLayout upd = JnUi.card(this, true);
            upd.addView(JnUi.eyebrow(this, "Nova versão disponível"));
            upd.addView(JnUi.text(this, "Joga Nuvem " + latestRelease.version + " (" + latestRelease.size + ")",
                    15f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 10, this));
            Button btnUpd = JnUi.brandButton(this, "Baixar atualização");
            btnUpd.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/download/" + latestRelease.apk));
            upd.addView(btnUpd, JnUi.lpMatchWrap(0, 0, this));
            deck.addView(upd, JnUi.lpMatchWrap(0, 14, this));
        }

        // 3. CARD HERO CINEMATOGRAFICO DO JOGO (Jason & Lucia 100% livres no topo + titulo + CTA integrado!)
        int heroArtH = hasActiveSess || connectingMessage != null
                ? Math.max(JnUi.dp(this, 220), (int) (screenH * 0.25f))
                : Math.max(JnUi.dp(this, 400), (int) (screenH * 0.465f));

        FrameLayout heroCard = new FrameLayout(this);
        int heroRad = JnUi.dp(this, 24);
        heroCard.setBackground(JnUi.roundRect(0xFF131320, 0x48FF5C8A, JnUi.dp(this, 1), heroRad));
        JnUi.clipRounded(heroCard, heroRad);

        ImageView heroImg = new ImageView(this);
        heroImg.setImageResource(R.drawable.jn_card_hero);
        heroImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroCard.addView(heroImg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, heroArtH));

        // Dissolve inferior dramatico sobre a arte
        int scrimH = (int) (heroArtH * 0.68f);
        View botScrim = new View(this);
        botScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x000D0D18, 0xA60D0D18, 0xF50E0E1A, 0xFF11111E}));
        FrameLayout.LayoutParams lpScrim = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, scrimH, Gravity.BOTTOM);
        heroCard.addView(botScrim, lpScrim);

        // Conteudo ancorado na base do card Hero (badges + titulo + CTA)
        LinearLayout heroFoot = new LinearLayout(this);
        heroFoot.setOrientation(LinearLayout.VERTICAL);
        heroFoot.setPadding(JnUi.dp(this, 18), JnUi.dp(this, 14), JnUi.dp(this, 18), JnUi.dp(this, 18));

        LinearLayout badgeRow = new LinearLayout(this);
        badgeRow.setOrientation(LinearLayout.HORIZONTAL);
        badgeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badgeGpu = JnUi.glassBadge(this,
                meState.paused ? "● Em manutenção" : "● RTX 5080 · 60 FPS",
                meState.paused ? 0xFFFBBF24 : 0xFF34D399,
                meState.paused ? 0xFFFBBF24 : 0xFF34D399);
        LinearLayout.LayoutParams lpBg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBg.rightMargin = JnUi.dp(this, 8);
        badgeRow.addView(badgeGpu, lpBg);
        badgeRow.addView(JnUi.glassBadge(this,
                padAttached ? "Controle físico" : "Touch pronto",
                0xFFF5F7FB, 0xFFFF5C8A));
        heroFoot.addView(badgeRow, JnUi.lpMatchWrap(0, 10, this));

        heroFoot.addView(JnUi.eyebrow(this, "Catálogo em destaque"));
        heroFoot.addView(JnUi.text(this, "Grand Theft Auto VI", 29f, R.color.jn_white, true),
                JnUi.lpMatchWrap(2, 2, this));
        heroFoot.addView(JnUi.text(this, "Full HD 60 FPS · áudio estéreo · save exclusivo na nuvem",
                12.5f, R.color.jn_text_2, false), JnUi.lpMatchWrap(0, hasActiveSess || connectingMessage != null ? 0 : 14, this));

        if (connectingMessage == null && !hasActiveSess) {
            if (meState.paused) {
                TextView tvMaint = JnUi.text(this, "Serviço temporariamente em manutenção. Volte em instantes.",
                        12.5f, R.color.jn_warn, true);
                tvMaint.setBackground(JnUi.roundRect(0x28FBBF24, 0x66FBBF24, JnUi.dp(this, 1), JnUi.dp(this, 12)));
                tvMaint.setPadding(JnUi.dp(this, 12), JnUi.dp(this, 9), JnUi.dp(this, 12), JnUi.dp(this, 9));
                heroFoot.addView(tvMaint, JnUi.lpMatchWrap(0, 10, this));
            }
            if (hasHours) {
                Button btnPlay = JnUi.brandIconButton(this, "Jogar GTA VI agora", R.drawable.ic_jn_play);
                btnPlay.setMinHeight(JnUi.dp(this, 54));
                btnPlay.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                btnPlay.setEnabled(!meState.paused);
                btnPlay.setAlpha(meState.paused ? 0.5f : 1f);
                btnPlay.setOnClickListener(v -> onPlayClicked());
                heroFoot.addView(btnPlay, JnUi.lpMatchWrap(0, 0, this));
            } else {
                Button btnBuyNow = JnUi.brandIconButton(this, "Comprar horas com PIX", R.drawable.ic_jn_bolt);
                btnBuyNow.setMinHeight(JnUi.dp(this, 54));
                btnBuyNow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                btnBuyNow.setOnClickListener(v -> selectTab(TAB_BUY));
                heroFoot.addView(btnBuyNow, JnUi.lpMatchWrap(0, 0, this));
            }
        }

        heroCard.addView(heroFoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Borda sutil por cima do conteudo recortado para acabamento premium
        View heroStroke = new View(this);
        heroStroke.setBackground(JnUi.roundRect(0x00000000, 0x52FF5C8A, JnUi.dp(this, 1), heroRad));
        heroCard.addView(heroStroke, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, heroArtH));

        deck.addView(heroCard, JnUi.lpMatchWrap(0, 14, this));

        // Card de sessao ativa (quando estiver na fila, ofertado ou jogando)
        if (connectingMessage != null || hasActiveSess) {
            buildSessionCard(deck);
        }

        // Faixa 3 colunas de configuracao instantanea (Qualidade | Controle | Codec)
        LinearLayout quick3 = new LinearLayout(this);
        quick3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout tQual = buildQuickTile("QUALIDADE", qualityLabel(prefs.getQualityPreset()), v -> showQualityPicker());
        LinearLayout tCtrl = buildQuickTile("CONTROLE", oscLabel(prefs.getOscMode()), v -> showOscPicker());
        LinearLayout tCod = buildQuickTile("CODEC", codecLabel(prefs.getVideoCodec()), v -> showCodecPicker());
        LinearLayout.LayoutParams lp3a = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp3a.rightMargin = JnUi.dp(this, 8);
        LinearLayout.LayoutParams lp3b = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp3b.rightMargin = JnUi.dp(this, 8);
        LinearLayout.LayoutParams lp3c = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        quick3.addView(tQual, lp3a);
        quick3.addView(tCtrl, lp3b);
        quick3.addView(tCod, lp3c);
        deck.addView(quick3, JnUi.lpMatchWrap(0, 14, this));

        // Grade Bento 2 colunas (Adicionar horas | Extrato e uso)
        LinearLayout bentoRow = new LinearLayout(this);
        bentoRow.setOrientation(LinearLayout.HORIZONTAL);

        String buySub = meState.minPrice > 0
                ? "A partir de " + JnFormat.brl(meState.minPrice) + " · PIX"
                : "Crédito imediato via PIX";
        LinearLayout bentoBuy = buildBentoAction(R.drawable.ic_jn_bolt, 0xFFFFB867,
                hasHours ? "Adicionar horas" : "Comprar horas", buySub, v -> selectTab(TAB_BUY));
        LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpB1.rightMargin = JnUi.dp(this, 6);
        bentoRow.addView(bentoBuy, lpB1);

        LinearLayout bentoHist = buildBentoAction(R.drawable.ic_jn_history, 0xFF34D399,
                "Extrato de horas", "Compras e tempo jogado", v -> selectTab(TAB_HISTORY));
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpB2.leftMargin = JnUi.dp(this, 6);
        bentoRow.addView(bentoHist, lpB2);
        deck.addView(bentoRow, JnUi.lpMatchWrap(0, 14, this));

        // Card de prontidao (controles suportados + status da rede + atalho de ajustes)
        LinearLayout readyCard = JnUi.card(this, false);
        readyCard.setClickable(true);
        readyCard.setOnClickListener(v -> selectTab(TAB_SETTINGS));
        readyCard.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_gamepad, 0xFF8B5CF6,
                padAttached ? "Controle físico pronto" : "Jogue no touch ou controle",
                wifiOk ? "Wi-Fi estável · 1080p 60 FPS liberado" : "Rede móvel · 720p otimizado"),
                JnUi.lpMatchWrap(0, 10, this));
        readyCard.addView(JnUi.text(this,
                "Suporte automático para controle virtual na tela e controles Bluetooth / USB-OTG (Xbox, DualSense, DualShock 4, Backbone e Gamesir).",
                12.5f, R.color.jn_text_2, false), JnUi.lpMatchWrap(0, 10, this));
        readyCard.addView(JnUi.text(this, "Ajustar vídeo, opacidade e vibração ›", 13f, R.color.jn_c1, true));
        deck.addView(readyCard, JnUi.lpMatchWrap(0, 0, this));

        root.addView(deck, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout buildQuickTile(String label, String value, View.OnClickListener onClick) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackground(JnUi.roundRect(0xFF1B1B2D, 0xFF2D2F48, JnUi.dp(this, 1), JnUi.dp(this, 13)));
        tile.setPadding(JnUi.dp(this, 12), JnUi.dp(this, 10), JnUi.dp(this, 12), JnUi.dp(this, 10));
        tile.setClickable(true);
        tile.setOnClickListener(onClick);
        TextView tvL = JnUi.text(this, label, 10f, R.color.jn_text_3, true);
        tvL.setLetterSpacing(0.10f);
        tile.addView(tvL);
        TextView tvV = JnUi.text(this, value + " ›", 13f, R.color.jn_text, true);
        tvV.setSingleLine(true);
        tvV.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(tvV, JnUi.lpMatchWrap(2, 0, this));
        return tile;
    }

    private LinearLayout buildBentoAction(int iconRes, int tint, String title, String sub, View.OnClickListener onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.jn_card_bg);
        int p = JnUi.dp(this, 14);
        box.setPadding(p, p, p, p);
        box.setClickable(true);
        box.setOnClickListener(onClick);

        LinearLayout iconWrap = new LinearLayout(this);
        iconWrap.setGravity(Gravity.CENTER);
        iconWrap.setBackground(JnUi.roundRect(0x22000000 | (tint & 0x00FFFFFF),
                0x55000000 | (tint & 0x00FFFFFF), JnUi.dp(this, 1), JnUi.dp(this, 11)));
        iconWrap.addView(JnUi.tintedIcon(this, iconRes, 18, tint));
        int sz = JnUi.dp(this, 36);
        LinearLayout.LayoutParams lpIco = new LinearLayout.LayoutParams(sz, sz);
        lpIco.bottomMargin = JnUi.dp(this, 10);
        box.addView(iconWrap, lpIco);

        box.addView(JnUi.text(this, title, 14.5f, R.color.jn_text, true));
        box.addView(JnUi.text(this, sub, 11.5f, R.color.jn_text_2, false), JnUi.lpMatchWrap(2, 0, this));
        return box;
    }

    private void buildSessionCard(LinearLayout root) {
        LinearLayout card = JnUi.card(this, true);
        String st = sessionState != null ? sessionState.state : "connecting";
        int elapsed = (int) ((System.currentTimeMillis() - lastSessionSyncMs) / 1000L);
        int remaining = sessionState != null ? Math.max(0, sessionState.seconds - elapsed) : 0;

        if (connectingMessage != null) {
            card.addView(JnUi.eyebrow(this, "Conectando à GPU"));
            card.addView(JnUi.text(this, connectingMessage, 17f, R.color.jn_text, true),
                    JnUi.lpMatchWrap(6, 12, this));
            ProgressBar pb = new ProgressBar(this);
            card.addView(pb, new LinearLayout.LayoutParams(JnUi.dp(this, 30), JnUi.dp(this, 30)));
            card.addView(JnUi.spacer(this, 14));
            Button btnCancel = JnUi.dangerButton(this, "Cancelar");
            btnCancel.setOnClickListener(v -> stopSessionNow());
            card.addView(btnCancel, JnUi.lpMatchWrap(0, 0, this));
        } else if ("offered".equals(st)) {
            card.addView(JnUi.eyebrow(this, "Sua vez chegou!"));
            card.addView(JnUi.text(this, "Vaga liberada para jogar agora", 20f, R.color.jn_text, true),
                    JnUi.lpMatchWrap(4, 6, this));
            tvSessionCountdown = JnUi.text(this, "Tempo para aceitar: " + JnFormat.countdownText(remaining),
                    15f, R.color.jn_ok, true);
            card.addView(tvSessionCountdown, JnUi.lpMatchWrap(0, 14, this));

            Button btnAccept = JnUi.brandButton(this, "Aceitar e abrir GTA VI");
            btnAccept.setOnClickListener(v -> acceptOfferNow());
            card.addView(btnAccept, JnUi.lpMatchWrap(0, 10, this));

            Button btnDecline = JnUi.dangerButton(this, "Recusar vaga");
            btnDecline.setOnClickListener(v -> stopSessionNow());
            card.addView(btnDecline, JnUi.lpMatchWrap(0, 0, this));
        } else if ("waiting".equals(st) || "cleanup".equals(st)) {
            boolean cleanup = "cleanup".equals(st);
            card.addView(JnUi.eyebrow(this, cleanup ? "Preparando GPU" : "Fila de espera"));
            String headline = cleanup
                    ? "Salvando a sessão anterior…"
                    : (sessionState.maintenance
                    ? "Fila em manutenção"
                    : "Posição na fila: #" + Math.max(1, sessionState.position));
            card.addView(JnUi.text(this, headline, 21f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 8, this));
            card.addView(JnUi.text(this, "Nenhuma hora é descontada enquanto você aguarda.",
                    13f, R.color.jn_text_2, false), JnUi.lpMatchWrap(0, 12, this));

            if (!cleanup && sessionState.id != null) {
                Switch swNotify = new Switch(this);
                swNotify.setText("Avisar por e-mail quando chegar minha vez");
                swNotify.setTextColor(getResources().getColor(R.color.jn_text));
                swNotify.setChecked(sessionState.notify);
                swNotify.setOnCheckedChangeListener((btn, checked) -> toggleQueueNotify(checked));
                card.addView(swNotify, JnUi.lpMatchWrap(0, 14, this));
            }

            Button btnLeave = JnUi.dangerButton(this, "Sair da fila");
            btnLeave.setOnClickListener(v -> stopSessionNow());
            card.addView(btnLeave, JnUi.lpMatchWrap(0, 0, this));
        } else if ("ready".equals(st)) {
            card.addView(JnUi.eyebrow(this, "Sessão ativa"));
            card.addView(JnUi.text(this, "GTA VI pronto para jogar", 20f, R.color.jn_text, true),
                    JnUi.lpMatchWrap(4, 6, this));
            if (remaining > 0) {
                tvSessionCountdown = JnUi.text(this, "Tempo restante: " + JnFormat.countdownText(remaining),
                        14.5f, R.color.jn_ok, true);
                card.addView(tvSessionCountdown, JnUi.lpMatchWrap(0, 14, this));
            }
            Button btnResume = JnUi.primaryButton(this,
                    launchedGameForTicket ? "Voltar para o jogo" : "Conectar ao jogo");
            btnResume.setOnClickListener(v -> connectAndLaunchGame(sessionState.id));
            card.addView(btnResume, JnUi.lpMatchWrap(0, 10, this));

            Button btnEnd = JnUi.dangerButton(this, "Encerrar sessão e salvar");
            btnEnd.setOnClickListener(v -> confirmStopSession());
            card.addView(btnEnd, JnUi.lpMatchWrap(0, 0, this));
        }

        root.addView(card, JnUi.lpMatchWrap(0, 14, this));
    }

    // ---------- LOGICA DE JOGAR / FILA / PAREAMENTO ----------

    private void onPlayClicked() {
        if (meState == null) return;
        if (meState.liveEnabled) {
            new AlertDialog.Builder(this)
                    .setTitle("Transmissão ao vivo ativa")
                    .setMessage("O site está exibindo o jogo ao vivo agora. Deseja permitir que sua partida apareça no ao vivo?")
                    .setPositiveButton("Permitir e jogar", (d, w) -> updateLiveAndJoin(true))
                    .setNegativeButton("Jogar sem ao vivo", (d, w) -> updateLiveAndJoin(false))
                    .setNeutralButton("Cancelar", null)
                    .show();
            return;
        }
        joinQueueNow();
    }

    private void updateLiveAndJoin(boolean allow) {
        bg.execute(() -> {
            try {
                boolean updated = api.setAllowLive(allow);
                ui.post(() -> {
                    if (meState != null) {
                        meState = new JnApi.MeState(meState.id, meState.email, meState.balance,
                                meState.paused, updated, meState.liveEnabled, meState.minPrice, meState.packs);
                    }
                    joinQueueNow();
                });
            } catch (Exception e) {
                ui.post(this::joinQueueNow);
            }
        });
    }

    private void joinQueueNow() {
        connectingMessage = "Entrando na fila…";
        renderCurrentTab();
        bg.execute(() -> {
            try {
                JnApi.SessionState r;
                try {
                    r = api.join(false);
                } catch (JnApi.ApiException e) {
                    if (e.status == 409) {
                        r = api.session();
                    } else {
                        throw e;
                    }
                }
                final JnApi.SessionState initial = r;
                ui.post(() -> {
                    connectingMessage = null;
                    sessionState = initial;
                    lastSessionSyncMs = System.currentTimeMillis();
                    if (initial.id == null || "idle".equals(initial.state)) {
                        Toast.makeText(this, "Não foi possível entrar na fila. Tente de novo.", Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                        return;
                    }
                    startQueueLoop(initial);
                });
            } catch (JnApi.SessionExpiredException e) {
                ui.post(() -> handleSessionExpired(e.getMessage()));
            } catch (JnApi.ApiException e) {
                ui.post(() -> {
                    connectingMessage = null;
                    if (e.isNoBalance()) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                        selectTab(TAB_BUY);
                    } else {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                    }
                });
            }
        });
    }

    private void startQueueLoop(JnApi.SessionState initial) {
        cancelFlow();
        flowCancelled.set(false);
        flowRunning = true;
        final AtomicBoolean cancelToken = flowCancelled;

        bg.execute(() -> {
            JnApi.SessionState r = initial;
            int netFails = 0;
            int cleanupWaits = 0;
            try {
                while (!cancelToken.get()) {
                    final JnApi.SessionState snap = r;
                    ui.post(() -> {
                        sessionState = snap;
                        lastSessionSyncMs = System.currentTimeMillis();
                        if ("offered".equals(snap.state) && snap.id != null && offeredAlertTicketId != snap.id) {
                            offeredAlertTicketId = snap.id;
                            vibrateAlert();
                        }
                        renderCurrentTab();
                    });

                    if ("ready".equals(r.state) && r.id != null) {
                        final int readyId = r.id;
                        flowRunning = false;
                        ui.post(() -> connectAndLaunchGame(readyId));
                        return;
                    }
                    if ("cleanup".equals(r.state) && cleanupWaits < 36) {
                        cleanupWaits++;
                        Thread.sleep(5000);
                        try {
                            r = api.join(false);
                        } catch (JnApi.ApiException e) {
                            if (e.status == 409) {
                                r = api.session();
                            } else {
                                throw e;
                            }
                        }
                        continue;
                    }
                    if ("idle".equals(r.state) || "cleanup".equals(r.state)) {
                        flowRunning = false;
                        ui.post(() -> {
                            Toast.makeText(this, "Reserva encerrada. Nenhuma hora foi descontada.", Toast.LENGTH_LONG).show();
                            refreshAll(false);
                        });
                        return;
                    }

                    Thread.sleep(4000);
                    if (cancelToken.get()) return;
                    try {
                        r = api.session();
                        netFails = 0;
                    } catch (JnApi.ApiException e) {
                        if (++netFails >= 6) throw e;
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (JnApi.SessionExpiredException e) {
                flowRunning = false;
                ui.post(() -> handleSessionExpired(e.getMessage()));
            } catch (JnApi.ApiException e) {
                flowRunning = false;
                ui.post(() -> {
                    Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    renderCurrentTab();
                });
            } finally {
                flowRunning = false;
            }
        });
    }

    private void toggleQueueNotify(boolean on) {
        if (sessionState == null || sessionState.id == null) return;
        final int tid = sessionState.id;
        bg.execute(() -> {
            try {
                JnApi.SessionState updated = api.setNotify(tid, on);
                ui.post(() -> {
                    sessionState = updated;
                    lastSessionSyncMs = System.currentTimeMillis();
                    renderCurrentTab();
                });
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void acceptOfferNow() {
        if (sessionState == null || sessionState.id == null) return;
        final int tid = sessionState.id;
        connectingMessage = "Vaga aceita! Conectando à GPU…";
        renderCurrentTab();
        bg.execute(() -> {
            try {
                JnApi.SessionState updated = api.accept(tid);
                ui.post(() -> {
                    sessionState = updated;
                    lastSessionSyncMs = System.currentTimeMillis();
                    if ("ready".equals(updated.state) && updated.id != null) {
                        connectAndLaunchGame(updated.id);
                    } else {
                        connectingMessage = null;
                        startQueueLoop(updated);
                    }
                });
            } catch (JnApi.SessionExpiredException e) {
                ui.post(() -> handleSessionExpired(e.getMessage()));
            } catch (JnApi.ApiException e) {
                ui.post(() -> {
                    connectingMessage = null;
                    Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    refreshAll(false);
                });
            }
        });
    }

    private void connectAndLaunchGame(int ticketId) {
        cancelFlow();
        flowCancelled.set(false);
        flowRunning = true;
        final AtomicBoolean cancelToken = flowCancelled;
        final int uid = meState != null ? meState.id : 0;

        connectingMessage = "Preparando a conexão com a GPU…";
        renderCurrentTab();

        bg.execute(() -> {
            try {
                Intent gameIntent = JnStreamLauncher.authorizeAndPrepare(
                        getApplicationContext(),
                        api,
                        prefs,
                        uid,
                        ticketId,
                        msg -> ui.post(() -> {
                            connectingMessage = msg;
                            renderCurrentTab();
                        }),
                        cancelToken
                );
                if (cancelToken.get()) return;

                // Confirma que a reserva segue ativa antes de abrir o stream.
                JnApi.SessionState fresh = api.session();
                if (!"ready".equals(fresh.state)) {
                    throw new JnStreamLauncher.PairException("A reserva terminou antes do vídeo abrir.");
                }

                ui.post(() -> {
                    connectingMessage = null;
                    flowRunning = false;
                    launchedGameForTicket = true;
                    launchedTicketId = ticketId;
                    sessionState = fresh;
                    lastSessionSyncMs = System.currentTimeMillis();
                    renderCurrentTab();
                    startActivity(gameIntent);
                });
            } catch (JnApi.SessionExpiredException e) {
                flowRunning = false;
                ui.post(() -> {
                    connectingMessage = null;
                    handleSessionExpired(e.getMessage());
                });
            } catch (Exception e) {
                flowRunning = false;
                if (!cancelToken.get()) {
                    ui.post(() -> {
                        connectingMessage = null;
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                        refreshAll(false);
                    });
                }
            }
        });
    }

    private void confirmStopSession() {
        new AlertDialog.Builder(this)
                .setTitle("Encerrar sessão?")
                .setMessage("O jogo será fechado, seu save ficará guardado e o desconto de horas será interrompido.")
                .setPositiveButton("Encerrar agora", (d, w) -> stopSessionNow())
                .setNegativeButton("Voltar", null)
                .show();
    }

    private void stopSessionNow() {
        cancelFlow();
        connectingMessage = null;
        final Integer tid = (sessionState != null && sessionState.id != null)
                ? sessionState.id
                : (launchedTicketId > 0 ? launchedTicketId : null);
        bg.execute(() -> {
            try {
                if (tid != null) {
                    api.stop(tid);
                } else {
                    JnApi.SessionState cur = api.session();
                    if (cur.id != null) {
                        api.stop(cur.id);
                    }
                }
            } catch (Exception ignored) {
            }
            ui.post(() -> {
                launchedGameForTicket = false;
                launchedTicketId = -1;
                Toast.makeText(this, "Sessão encerrada. Saldo atualizado.", Toast.LENGTH_SHORT).show();
                refreshAll(false);
            });
        });
    }

    private void cancelFlow() {
        flowCancelled.set(true);
        flowRunning = false;
    }

    private void vibrateAlert() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(350);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- ABA COMPRAR HORAS (PIX) ----------

    private void buildBuyTab(LinearLayout root) {
        LinearLayout topHdr = new LinearLayout(this);
        topHdr.setOrientation(LinearLayout.HORIZONTAL);
        topHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hdrCol = new LinearLayout(this);
        hdrCol.setOrientation(LinearLayout.VERTICAL);
        hdrCol.addView(JnUi.eyebrow(this, "Comprar horas · PIX"));
        String buyTitle = activePix != null
                ? "Pague com PIX"
                : (selectedPack != null ? "Finalizar PIX" : "Escolha um pacote");
        hdrCol.addView(JnUi.text(this, buyTitle, 24f, R.color.jn_text, true));
        topHdr.addView(hdrCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topHdr.addView(JnUi.chip(this, JnFormat.balanceText(meState.balance), meState.balance > 0));
        root.addView(topHdr, JnUi.lpMatchWrap(0, 16, this));

        if (activePix != null) {
            buildPixPaymentView(root);
            return;
        }
        if (selectedPack != null) {
            buildPixCheckoutForm(root);
            return;
        }

        if (meState.packs.isEmpty()) {
            LinearLayout empty = JnUi.card(this, false);
            empty.addView(JnUi.text(this, "Nenhum pacote disponível no momento.", 14f, R.color.jn_text_2, false));
            root.addView(empty, JnUi.lpMatchWrap(0, 12, this));
            return;
        }

        for (JnApi.Pack pack : meState.packs) {
            boolean featured = pack.tag != null && !pack.tag.isEmpty();
            LinearLayout card = JnUi.card(this, featured);

            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView tvHours = JnUi.text(this,
                    pack.hours + (pack.hours == 1 ? " hora" : " horas"), 20f, R.color.jn_text, true);
            header.addView(tvHours, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (featured) {
                header.addView(JnUi.chip(this, pack.tag, false));
            } else if (pack.off > 0) {
                header.addView(JnUi.chip(this, "-" + pack.off + "%", true));
            }
            card.addView(header, JnUi.lpMatchWrap(0, 6, this));

            LinearLayout priceRow = new LinearLayout(this);
            priceRow.setOrientation(LinearLayout.HORIZONTAL);
            priceRow.setGravity(Gravity.BOTTOM);
            priceRow.addView(JnUi.text(this, JnFormat.brl(pack.price), 24f, R.color.jn_text, true));
            if (pack.full > pack.price) {
                TextView tvFull = JnUi.text(this, "  " + JnFormat.brl(pack.full), 14f, R.color.jn_text_3, false);
                tvFull.setPaintFlags(tvFull.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                priceRow.addView(tvFull);
            }
            card.addView(priceRow, JnUi.lpMatchWrap(0, 4, this));

            String meta = JnFormat.brl(pack.perHour) + "/hora";
            if (pack.save > 0) {
                meta += "  ·  Economize " + JnFormat.brl(pack.save);
            }
            card.addView(JnUi.text(this, meta, 13f, R.color.jn_text_2, false), JnUi.lpMatchWrap(0, 12, this));

            Button btnChoose = featured
                    ? JnUi.brandIconButton(this, "Pagar com PIX", R.drawable.ic_jn_bolt)
                    : JnUi.secondaryButton(this, "Pagar com PIX");
            btnChoose.setOnClickListener(v -> {
                selectedPack = pack;
                appliedCoupon = null;
                draftCouponCode = "";
                renderCurrentTab();
            });
            card.addView(btnChoose, JnUi.lpMatchWrap(0, 0, this));
            root.addView(card, JnUi.lpMatchWrap(0, 12, this));
        }

        LinearLayout trust = JnUi.card(this, false);
        trust.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_shield, 0xFF34D399,
                "Pagamento instantâneo via PIX",
                "Sem assinatura · horas não expiram"), JnUi.lpMatchWrap(0, 8, this));
        trust.addView(JnUi.text(this,
                "Assim que o PIX é confirmado, suas horas caem automaticamente na conta e o tempo só desconta enquanto o GTA VI estiver rodando.",
                12.5f, R.color.jn_text_2, false));
        root.addView(trust, JnUi.lpMatchWrap(2, 0, this));
    }

    private void buildPixCheckoutForm(LinearLayout root) {
        LinearLayout card = JnUi.card(this, true);
        card.addView(JnUi.eyebrow(this, "Resumo do pedido"));

        double finalPrice = appliedCoupon != null
                ? appliedCoupon.priceFor(selectedPack.hours, selectedPack.price)
                : selectedPack.price;
        LinearLayout summaryRow = new LinearLayout(this);
        summaryRow.setOrientation(LinearLayout.HORIZONTAL);
        summaryRow.setGravity(Gravity.BOTTOM);
        summaryRow.addView(JnUi.text(this,
                selectedPack.hours + (selectedPack.hours == 1 ? " hora" : " horas") + " · " + JnFormat.brl(finalPrice),
                20f, R.color.jn_text, true));
        if (appliedCoupon != null && finalPrice < selectedPack.price) {
            TextView tvOrig = JnUi.text(this, "  " + JnFormat.brl(selectedPack.price), 13.5f, R.color.jn_text_3, false);
            tvOrig.setPaintFlags(tvOrig.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            summaryRow.addView(tvOrig);
        }
        card.addView(summaryRow, JnUi.lpMatchWrap(4, appliedCoupon != null ? 6 : 14, this));

        if (appliedCoupon != null) {
            card.addView(JnUi.chip(this,
                    "Cupom " + appliedCoupon.code + " (-" + appliedCoupon.off + "%)", true),
                    JnUi.lpMatchWrap(0, 12, this));
        }

        card.addView(JnUi.text(this, "Nome completo", 13f, R.color.jn_text_2, true), JnUi.lpMatchWrap(0, 6, this));
        final EditText etName = JnUi.input(this, "Seu nome completo",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        if (!draftPixName.isEmpty()) etName.setText(draftPixName);
        card.addView(etName, JnUi.lpMatchWrap(0, 12, this));

        card.addView(JnUi.text(this, "CPF (exigido pelo PIX)", 13f, R.color.jn_text_2, true), JnUi.lpMatchWrap(0, 6, this));
        final EditText etCpf = JnUi.input(this, "000.000.000-00", InputType.TYPE_CLASS_NUMBER);
        if (!draftPixCpf.isEmpty()) etCpf.setText(draftPixCpf);
        card.addView(etCpf, JnUi.lpMatchWrap(0, 12, this));

        card.addView(JnUi.text(this, "Cupom de desconto (opcional)", 13f, R.color.jn_text_2, true),
                JnUi.lpMatchWrap(0, 6, this));
        LinearLayout couponRow = new LinearLayout(this);
        couponRow.setOrientation(LinearLayout.HORIZONTAL);
        couponRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText etCoupon = JnUi.input(this, "EX: BEMVINDO",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        if (appliedCoupon != null) {
            etCoupon.setText(appliedCoupon.code);
            etCoupon.setEnabled(false);
        } else if (!draftCouponCode.isEmpty()) {
            etCoupon.setText(draftCouponCode);
        }
        LinearLayout.LayoutParams lpCoupIn = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpCoupIn.rightMargin = JnUi.dp(this, 8);
        couponRow.addView(etCoupon, lpCoupIn);

        final Button btnCoupon = JnUi.secondaryButton(this, appliedCoupon != null ? "Remover" : "Aplicar");
        btnCoupon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnCoupon.setPadding(JnUi.dp(this, 14), JnUi.dp(this, 10), JnUi.dp(this, 14), JnUi.dp(this, 10));
        couponRow.addView(btnCoupon, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(couponRow, JnUi.lpMatchWrap(0, 10, this));

        final TextView tvErr = JnUi.text(this, "", 13f, R.color.jn_err, false);
        tvErr.setVisibility(View.GONE);
        card.addView(tvErr, JnUi.lpMatchWrap(2, 10, this));

        btnCoupon.setOnClickListener(v -> {
            draftPixName = etName.getText().toString();
            draftPixCpf = etCpf.getText().toString();
            if (appliedCoupon != null) {
                appliedCoupon = null;
                draftCouponCode = "";
                renderCurrentTab();
                return;
            }
            String code = etCoupon.getText().toString().trim();
            draftCouponCode = code;
            if (code.isEmpty()) {
                tvErr.setText("Digite o código do cupom para aplicar.");
                tvErr.setVisibility(View.VISIBLE);
                return;
            }
            btnCoupon.setEnabled(false);
            btnCoupon.setText("Validando…");
            tvErr.setVisibility(View.GONE);
            bg.execute(() -> {
                try {
                    JnApi.CouponInfo info = api.checkCoupon(code);
                    ui.post(() -> {
                        appliedCoupon = info;
                        draftCouponCode = info.code;
                        renderCurrentTab();
                    });
                } catch (JnApi.SessionExpiredException e) {
                    ui.post(() -> handleSessionExpired(e.getMessage()));
                } catch (JnApi.ApiException e) {
                    ui.post(() -> {
                        btnCoupon.setEnabled(true);
                        btnCoupon.setText("Aplicar");
                        tvErr.setText(e.getMessage());
                        tvErr.setVisibility(View.VISIBLE);
                    });
                }
            });
        });

        final Button btnGen = JnUi.brandButton(this, "Gerar QR Code PIX");
        btnGen.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            String cpf = JnFormat.digitsOnly(etCpf.getText().toString());
            draftPixName = name;
            draftPixCpf = etCpf.getText().toString();
            if (name.length() < 3) {
                tvErr.setText("Digite seu nome completo.");
                tvErr.setVisibility(View.VISIBLE);
                return;
            }
            if (!JnFormat.isValidCpf(cpf)) {
                tvErr.setText("CPF inválido. Confira os 11 dígitos.");
                tvErr.setVisibility(View.VISIBLE);
                return;
            }
            btnGen.setEnabled(false);
            btnGen.setText("Gerando PIX…");
            tvErr.setVisibility(View.GONE);
            final int hrs = selectedPack.hours;
            final String couponToSend = appliedCoupon != null
                    ? appliedCoupon.code
                    : etCoupon.getText().toString().trim();
            bg.execute(() -> {
                try {
                    JnApi.PixCharge charge = api.createPix(hrs, name, cpf, couponToSend);
                    ui.post(() -> {
                        activePix = charge;
                        cachedPixQrBitmap = null;
                        cachedPixQrId = null;
                        lastPixCreatedMs = System.currentTimeMillis();
                        startPixPolling(charge.id);
                        renderCurrentTab();
                    });
                } catch (JnApi.SessionExpiredException e) {
                    ui.post(() -> handleSessionExpired(e.getMessage()));
                } catch (JnApi.ApiException e) {
                    ui.post(() -> {
                        btnGen.setEnabled(true);
                        btnGen.setText("Gerar QR Code PIX");
                        tvErr.setText(e.getMessage());
                        tvErr.setVisibility(View.VISIBLE);
                    });
                }
            });
        });
        card.addView(btnGen, JnUi.lpMatchWrap(4, 10, this));

        Button btnBack = JnUi.secondaryButton(this, "Voltar aos pacotes");
        btnBack.setOnClickListener(v -> {
            selectedPack = null;
            appliedCoupon = null;
            draftCouponCode = "";
            renderCurrentTab();
        });
        card.addView(btnBack, JnUi.lpMatchWrap(0, 0, this));
        root.addView(card, JnUi.lpMatchWrap(0, 14, this));

        LinearLayout pixInfo = JnUi.card(this, false);
        pixInfo.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_shield, 0xFF34D399,
                "Por que pedimos seu CPF?",
                "Exigência do Banco Central para PIX"), JnUi.lpMatchWrap(0, 8, this));
        pixInfo.addView(JnUi.text(this,
                "Seu CPF é usado apenas para gerar a cobrança PIX segura. Assim que o pagamento for confirmado, as horas entram automaticamente na sua conta.",
                12.5f, R.color.jn_text_2, false));
        root.addView(pixInfo, JnUi.lpMatchWrap(0, 0, this));
    }

    private void buildPixPaymentView(LinearLayout root) {
        LinearLayout card = JnUi.card(this, true);
        int elapsed = (int) ((System.currentTimeMillis() - lastPixCreatedMs) / 1000L);
        int left = Math.max(0, activePix.expiresIn - elapsed);

        card.addView(JnUi.eyebrow(this, "Aguardando pagamento"));
        card.addView(JnUi.text(this, JnFormat.brl(activePix.amount) + " · "
                + activePix.hours + (activePix.hours == 1 ? " hora" : " horas"),
                21f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 4, this));
        if (activePix.coupon != null && !activePix.coupon.isEmpty()) {
            card.addView(JnUi.chip(this, "Cupom " + activePix.coupon + " aplicado", true),
                    JnUi.lpMatchWrap(2, 6, this));
        }
        tvPixCountdown = JnUi.text(this, "Expira em " + JnFormat.countdownText(left) + " · crédito automático após pagar",
                13f, R.color.jn_ok, false);
        card.addView(tvPixCountdown, JnUi.lpMatchWrap(0, 14, this));

        if (activePix.qrPngBase64 != null && !activePix.qrPngBase64.isEmpty()) {
            try {
                if (cachedPixQrBitmap == null || !activePix.id.equals(cachedPixQrId)) {
                    byte[] raw = Base64.decode(activePix.qrPngBase64, Base64.DEFAULT);
                    cachedPixQrBitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    cachedPixQrId = activePix.id;
                }
                if (cachedPixQrBitmap != null) {
                    LinearLayout qrFrame = new LinearLayout(this);
                    qrFrame.setGravity(Gravity.CENTER);
                    GradientDrawable bgWhite = new GradientDrawable();
                    bgWhite.setColor(0xFFFFFFFF);
                    bgWhite.setCornerRadius(JnUi.dp(this, 16));
                    qrFrame.setBackground(bgWhite);
                    int p = JnUi.dp(this, 12);
                    qrFrame.setPadding(p, p, p, p);
                    ImageView iv = new ImageView(this);
                    iv.setImageBitmap(cachedPixQrBitmap);
                    int sz = JnUi.dp(this, 210);
                    qrFrame.addView(iv, new LinearLayout.LayoutParams(sz, sz));
                    LinearLayout.LayoutParams lpQr = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lpQr.gravity = Gravity.CENTER_HORIZONTAL;
                    lpQr.bottomMargin = JnUi.dp(this, 14);
                    card.addView(qrFrame, lpQr);
                }
            } catch (Exception ignored) {
            }
        }

        if (activePix.copyPaste != null && !activePix.copyPaste.isEmpty()) {
            Button btnCopy = JnUi.brandButton(this, "Copiar código PIX (copia e cola)");
            btnCopy.setOnClickListener(v -> JnUi.copyToClipboard(this, "Código PIX Joga Nuvem", activePix.copyPaste));
            card.addView(btnCopy, JnUi.lpMatchWrap(0, 10, this));
        }

        Button btnCancel = JnUi.secondaryButton(this, "Fechar cobrança");
        btnCancel.setOnClickListener(v -> {
            cancelPixPoll();
            activePix = null;
            cachedPixQrBitmap = null;
            cachedPixQrId = null;
            selectedPack = null;
            appliedCoupon = null;
            draftCouponCode = "";
            renderCurrentTab();
        });
        card.addView(btnCancel, JnUi.lpMatchWrap(0, 0, this));
        root.addView(card, JnUi.lpMatchWrap(0, 12, this));
    }

    private void startPixPolling(String pixId) {
        cancelPixPoll();
        pixCancelled.set(false);
        final AtomicBoolean cancelToken = pixCancelled;
        bg.execute(() -> {
            try {
                while (!cancelToken.get()) {
                    Thread.sleep(4000);
                    if (cancelToken.get()) return;
                    try {
                        String st = api.pixStatus(pixId);
                        if ("paid".equalsIgnoreCase(st)) {
                            ui.post(() -> {
                                cancelPixPoll();
                                activePix = null;
                                cachedPixQrBitmap = null;
                                cachedPixQrId = null;
                                selectedPack = null;
                                appliedCoupon = null;
                                draftCouponCode = "";
                                historyLoaded = false;
                                Toast.makeText(this, "PIX confirmado! Suas horas foram creditadas.", Toast.LENGTH_LONG).show();
                                currentTab = TAB_HOME;
                                updateNavHighlight();
                                refreshAll(false);
                            });
                            return;
                        }
                        if ("expired".equalsIgnoreCase(st) || "failed".equalsIgnoreCase(st)
                                || "cancelled".equalsIgnoreCase(st)) {
                            ui.post(() -> {
                                cancelPixPoll();
                                activePix = null;
                                cachedPixQrBitmap = null;
                                cachedPixQrId = null;
                                selectedPack = null;
                                appliedCoupon = null;
                                draftCouponCode = "";
                                Toast.makeText(this, "Esta cobrança PIX expirou.", Toast.LENGTH_LONG).show();
                                renderCurrentTab();
                            });
                            return;
                        }
                    } catch (JnApi.SessionExpiredException e) {
                        ui.post(() -> handleSessionExpired(e.getMessage()));
                        return;
                    } catch (JnApi.ApiException ignored) {
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void cancelPixPoll() {
        pixCancelled.set(true);
    }

    // ---------- ABA EXTRATO ----------

    private void loadHistory() {
        bg.execute(() -> {
            try {
                List<JnApi.HistoryItem> list = api.history();
                ui.post(() -> {
                    historyItems = list;
                    historyLoaded = true;
                    if (currentTab == TAB_HISTORY) renderCurrentTab();
                });
            } catch (JnApi.SessionExpiredException e) {
                ui.post(() -> handleSessionExpired(e.getMessage()));
            } catch (JnApi.ApiException e) {
                ui.post(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void buildHistoryTab(LinearLayout root) {
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(JnUi.eyebrow(this, "Histórico"));
        col.addView(JnUi.text(this, "Extrato de horas", 24f, R.color.jn_text, true));
        hdr.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout btnRef = new LinearLayout(this);
        btnRef.setGravity(Gravity.CENTER);
        btnRef.setBackground(JnUi.roundRect(0xFF171726, 0xFF2B2D45, JnUi.dp(this, 1), JnUi.dp(this, 999)));
        btnRef.setClickable(true);
        btnRef.setOnClickListener(v -> loadHistory());
        btnRef.addView(JnUi.tintedIcon(this, R.drawable.ic_jn_refresh, 17, 0xFFC5CCE0));
        int refSz = JnUi.dp(this, 38);
        hdr.addView(btnRef, new LinearLayout.LayoutParams(refSz, refSz));
        root.addView(hdr, JnUi.lpMatchWrap(0, 14, this));

        // Resumo rapido de saldo no topo do extrato
        LinearLayout sumCard = JnUi.card(this, true);
        LinearLayout sumRow = new LinearLayout(this);
        sumRow.setOrientation(LinearLayout.HORIZONTAL);
        sumRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout sumLeft = new LinearLayout(this);
        sumLeft.setOrientation(LinearLayout.VERTICAL);
        sumLeft.addView(JnUi.eyebrow(this, "Saldo disponível"));
        sumLeft.addView(JnUi.text(this, JnFormat.balanceText(meState.balance),
                24f, R.color.jn_white, true), JnUi.lpMatchWrap(2, 0, this));
        sumRow.addView(sumLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnAdd = JnUi.secondaryButton(this, "+ Comprar horas");
        btnAdd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        btnAdd.setMinHeight(JnUi.dp(this, 42));
        btnAdd.setPadding(JnUi.dp(this, 14), JnUi.dp(this, 8), JnUi.dp(this, 14), JnUi.dp(this, 8));
        btnAdd.setOnClickListener(v -> selectTab(TAB_BUY));
        sumRow.addView(btnAdd, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sumCard.addView(sumRow);
        root.addView(sumCard, JnUi.lpMatchWrap(0, 14, this));

        if (!historyLoaded) {
            LinearLayout card = JnUi.card(this, false);
            card.addView(JnUi.text(this, "Carregando extrato…", 14f, R.color.jn_text_2, false));
            root.addView(card);
            return;
        }
        if (historyItems.isEmpty()) {
            LinearLayout card = JnUi.card(this, false);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout icoWrap = new LinearLayout(this);
            icoWrap.setGravity(Gravity.CENTER);
            icoWrap.setBackground(JnUi.roundRect(0x20FFB867, 0x44FFB867, JnUi.dp(this, 1), JnUi.dp(this, 999)));
            icoWrap.addView(JnUi.tintedIcon(this, R.drawable.ic_jn_history, 24, 0xFFFFB867));
            LinearLayout.LayoutParams lpIco = new LinearLayout.LayoutParams(JnUi.dp(this, 52), JnUi.dp(this, 52));
            lpIco.bottomMargin = JnUi.dp(this, 12);
            card.addView(icoWrap, lpIco);
            TextView tvTitle = JnUi.text(this, "Nenhum lançamento ainda", 16.5f, R.color.jn_text, true);
            tvTitle.setGravity(Gravity.CENTER);
            card.addView(tvTitle, JnUi.lpMatchWrap(0, 6, this));
            TextView tvSub = JnUi.text(this, "Suas recargas PIX e partidas de GTA VI aparecerão registradas aqui.",
                    13f, R.color.jn_text_2, false);
            tvSub.setGravity(Gravity.CENTER);
            card.addView(tvSub, JnUi.lpMatchWrap(0, 16, this));
            Button btnFirst = JnUi.brandIconButton(this, "Comprar minhas primeiras horas", R.drawable.ic_jn_bolt);
            btnFirst.setOnClickListener(v -> selectTab(TAB_BUY));
            card.addView(btnFirst, JnUi.lpMatchWrap(0, 0, this));
            root.addView(card);
            return;
        }

        LinearLayout listCard = JnUi.card(this, false);
        for (int i = 0; i < historyItems.size(); i++) {
            JnApi.HistoryItem item = historyItems.get(i);
            boolean credit = item.seconds >= 0;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, JnUi.dp(this, 10), 0, JnUi.dp(this, 10));

            LinearLayout badge = new LinearLayout(this);
            badge.setGravity(Gravity.CENTER);
            int tint = credit ? 0xFF34D399 : 0xFFFF5C8A;
            badge.setBackground(JnUi.roundRect(0x20000000 | (tint & 0x00FFFFFF),
                    0x44000000 | (tint & 0x00FFFFFF), JnUi.dp(this, 1), JnUi.dp(this, 999)));
            badge.addView(JnUi.tintedIcon(this, credit ? R.drawable.ic_jn_bolt : R.drawable.ic_jn_play, 16, tint));
            LinearLayout.LayoutParams lpBadge = new LinearLayout.LayoutParams(JnUi.dp(this, 36), JnUi.dp(this, 36));
            lpBadge.rightMargin = JnUi.dp(this, 12);
            row.addView(badge, lpBadge);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.addView(JnUi.text(this, item.description(), 14.5f, R.color.jn_text, true));
            left.addView(JnUi.text(this, JnFormat.dateTime(item.ts), 12f, R.color.jn_text_3, false));
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView val = JnUi.text(this, JnFormat.signedDuration(item.seconds),
                    14.5f, credit ? R.color.jn_ok : R.color.jn_err, true);
            row.addView(val);
            listCard.addView(row);

            if (i + 1 < historyItems.size()) {
                View div = new View(this);
                div.setBackgroundColor(0xFF22243A);
                listCard.addView(div, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, JnUi.dp(this, 1)));
            }
        }
        root.addView(listCard, JnUi.lpMatchWrap(0, 14, this));

        LinearLayout ruleCard = JnUi.card(this, false);
        ruleCard.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_shield, 0xFFFFB867,
                "Como funciona seu saldo",
                "Transparência em cada minuto"), JnUi.lpMatchWrap(0, 8, this));
        ruleCard.addView(JnUi.text(this,
                "• Desconto apenas enquanto o GTA VI está aberto na GPU.\n"
                + "• Tempo aguardando na fila é 100% gratuito.\n"
                + "• Suas horas nunca expiram e ficam ligadas à sua conta.",
                12.5f, R.color.jn_text_2, false));
        root.addView(ruleCard, JnUi.lpMatchWrap(0, 0, this));
    }

    // ---------- ABA AJUSTES ----------

    private void buildSettingsTab(LinearLayout root) {
        root.addView(JnUi.eyebrow(this, "Preferências"));
        root.addView(JnUi.text(this, "Ajustes", 24f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 16, this));

        // Streaming
        LinearLayout vidCard = JnUi.card(this, false);
        vidCard.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_wifi, 0xFF34D399,
                "Vídeo e rede", "Resolução, FPS e decodificação"), JnUi.lpMatchWrap(0, 14, this));
        vidCard.addView(JnUi.settingRow(this, "Qualidade do stream", qualityLabel(prefs.getQualityPreset()),
                v -> showQualityPicker()), JnUi.lpMatchWrap(0, 10, this));
        vidCard.addView(JnUi.settingRow(this, "Codec de vídeo", codecLabel(prefs.getVideoCodec()),
                v -> showCodecPicker()), JnUi.lpMatchWrap(0, 14, this));

        Switch swPerf = new Switch(this);
        swPerf.setText("Mostrar estatísticas de FPS e latência na tela");
        swPerf.setTextColor(getResources().getColor(R.color.jn_text));
        swPerf.setChecked(prefs.isPerfOverlay());
        swPerf.setOnCheckedChangeListener((b, on) -> prefs.setPerfOverlay(on));
        vidCard.addView(swPerf);
        root.addView(vidCard, JnUi.lpMatchWrap(0, 14, this));

        // Controles
        LinearLayout padCard = JnUi.card(this, false);
        padCard.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_gamepad, 0xFF8B5CF6,
                "Controles", "Touch virtual, Bluetooth e USB-OTG"), JnUi.lpMatchWrap(0, 14, this));
        padCard.addView(JnUi.settingRow(this, "Controle virtual na tela", oscLabel(prefs.getOscMode()),
                v -> showOscPicker()), JnUi.lpMatchWrap(0, 14, this));

        final TextView tvOp = JnUi.text(this, "Opacidade dos botões na tela: " + prefs.getOscOpacity() + "%",
                13.5f, R.color.jn_text_2, false);
        padCard.addView(tvOp, JnUi.lpMatchWrap(0, 6, this));
        SeekBar sbOp = new SeekBar(this);
        sbOp.setMax(70); // 30..100
        sbOp.setProgress(prefs.getOscOpacity() - 30);
        sbOp.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = 30 + p;
                tvOp.setText("Opacidade dos botões na tela: " + v + "%");
                prefs.setOscOpacity(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        padCard.addView(sbOp, JnUi.lpMatchWrap(0, 10, this));

        Switch swVib = new Switch(this);
        swVib.setText("Vibrar ao tocar nos botões virtuais");
        swVib.setTextColor(getResources().getColor(R.color.jn_text));
        swVib.setChecked(prefs.isVibrateOsc());
        swVib.setOnCheckedChangeListener((b, on) -> prefs.setVibrateOsc(on));
        padCard.addView(swVib, JnUi.lpMatchWrap(0, 8, this));

        padCard.addView(JnUi.text(this,
                "Controles físicos Bluetooth e USB-OTG (Xbox, DualSense/DS4, Backbone, Gamesir, Kishi) funcionam automaticamente. No modo Automático, o controle na tela some quando um controle físico está conectado.",
                12.5f, R.color.jn_text_3, false));
        root.addView(padCard, JnUi.lpMatchWrap(0, 14, this));

        // Privacidade / Ao vivo
        LinearLayout privCard = JnUi.card(this, false);
        privCard.addView(JnUi.sectionHeader(this, R.drawable.ic_jn_shield, 0xFFFF5C8A,
                "Privacidade e conta", "Ao vivo, suporte e licenças GPLv3"), JnUi.lpMatchWrap(0, 12, this));
        Switch swLive = new Switch(this);
        swLive.setText("Permitir exibir minha partida no Ao Vivo do site");
        swLive.setTextColor(getResources().getColor(R.color.jn_text));
        swLive.setChecked(meState.allowLive);
        swLive.setOnCheckedChangeListener((b, on) -> bg.execute(() -> {
            try {
                boolean saved = api.setAllowLive(on);
                ui.post(() -> meState = new JnApi.MeState(meState.id, meState.email, meState.balance,
                        meState.paused, saved, meState.liveEnabled, meState.minPrice, meState.packs));
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }));
        privCard.addView(swLive, JnUi.lpMatchWrap(6, 0, this));
        root.addView(privCard, JnUi.lpMatchWrap(0, 14, this));

        // Conta, suporte e licencas (GPLv3)
        LinearLayout infoCard = JnUi.card(this, false);
        infoCard.addView(JnUi.eyebrow(this, "Conta, suporte e licenças"));
        addLinkButton(infoCard, "Minha conta e saves no site", api.getBaseUrl() + "/app/conta");
        addLinkButton(infoCard, "Suporte e protocolos", api.getBaseUrl() + "/suporte");
        addLinkButton(infoCard, "Comunidade no Discord", DISCORD_URL);
        addLinkButton(infoCard, "Termos de uso", api.getBaseUrl() + "/termos");
        addLinkButton(infoCard, "Política de privacidade", api.getBaseUrl() + "/privacidade");

        Button btnLicenses = JnUi.secondaryButton(this, "Sobre / Licenças (GPLv3 · Moonlight)");
        btnLicenses.setOnClickListener(v -> showAboutDialog());
        infoCard.addView(btnLicenses, JnUi.lpMatchWrap(8, 8, this));

        infoCard.addView(JnUi.text(this, "Versão " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")",
                12f, R.color.jn_text_3, false));
        root.addView(infoCard, JnUi.lpMatchWrap(0, 14, this));

        Button btnLogout = JnUi.dangerButton(this, "Sair da conta");
        btnLogout.setOnClickListener(v -> {
            cancelFlow();
            cancelPixPoll();
            bg.execute(() -> {
                api.logout();
                ui.post(() -> handleSessionExpired(null));
            });
        });
        root.addView(btnLogout, JnUi.lpMatchWrap(0, 0, this));
    }

    private void addLinkButton(LinearLayout parent, String label, String url) {
        Button b = JnUi.secondaryButton(this, label);
        b.setOnClickListener(v -> JnUi.openUrl(this, url));
        parent.addView(b, JnUi.lpMatchWrap(8, 0, this));
    }

    private void showQualityPicker() {
        String[] labels = {
                "Automático (1080p Wi-Fi / 720p 4G-5G)",
                "1080p · 60 FPS · 20 Mbps",
                "720p · 60 FPS · 8 Mbps",
                "720p · 30 FPS · 4 Mbps (economia)"
        };
        String[] keys = {JnPrefs.QUALITY_AUTO, JnPrefs.QUALITY_1080P60, JnPrefs.QUALITY_720P60, JnPrefs.QUALITY_720P30};
        new AlertDialog.Builder(this)
                .setTitle("Qualidade do stream")
                .setItems(labels, (d, which) -> {
                    prefs.setQualityPreset(keys[which]);
                    renderCurrentTab();
                })
                .show();
    }

    private void showCodecPicker() {
        String[] labels = {
                "H.264 (recomendado · menor latência)",
                "HEVC / H.265 (melhor no 4G/5G)",
                "Automático"
        };
        String[] keys = {JnPrefs.CODEC_H264, JnPrefs.CODEC_HEVC, JnPrefs.CODEC_AUTO};
        new AlertDialog.Builder(this)
                .setTitle("Codec de vídeo")
                .setItems(labels, (d, which) -> {
                    prefs.setVideoCodec(keys[which]);
                    renderCurrentTab();
                })
                .show();
    }

    private void showOscPicker() {
        String[] labels = {
                "Automático (mostra sem controle físico)",
                "Sempre mostrar controle na tela",
                "Desativado (somente controle físico)"
        };
        String[] keys = {JnPrefs.OSC_AUTO, JnPrefs.OSC_ALWAYS, JnPrefs.OSC_OFF};
        new AlertDialog.Builder(this)
                .setTitle("Controle virtual na tela")
                .setItems(labels, (d, which) -> {
                    prefs.setOscMode(keys[which]);
                    renderCurrentTab();
                })
                .show();
    }

    private void showAboutDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Joga Nuvem para Android")
                .setMessage("Versão " + BuildConfig.VERSION_NAME + "\n\n"
                        + "Este aplicativo é software livre distribuído sob a licença GNU GPLv3, "
                        + "baseado no projeto Moonlight Android (github.com/moonlight-stream/moonlight-android).\n\n"
                        + "O código-fonte correspondente está disponível publicamente em:\n"
                        + ANDROID_REPO_URL)
                .setPositiveButton("Código-fonte", (d, w) -> JnUi.openUrl(this, ANDROID_REPO_URL))
                .setNeutralButton("Licença GPLv3", (d, w) -> JnUi.openUrl(this, GPL_URL))
                .setNegativeButton("Fechar", null)
                .show();
    }

    private static String qualityLabel(String q) {
        if (JnPrefs.QUALITY_1080P60.equals(q)) return "1080p 60 FPS";
        if (JnPrefs.QUALITY_720P60.equals(q)) return "720p 60 FPS";
        if (JnPrefs.QUALITY_720P30.equals(q)) return "720p 30 FPS";
        return "Automático";
    }

    private static String codecLabel(String c) {
        if (JnPrefs.CODEC_HEVC.equals(c)) return "HEVC (H.265)";
        if (JnPrefs.CODEC_AUTO.equals(c)) return "Automático";
        return "H.264";
    }

    private static String oscLabel(String m) {
        if (JnPrefs.OSC_ALWAYS.equals(m)) return "Sempre na tela";
        if (JnPrefs.OSC_OFF.equals(m)) return "Desativado";
        return "Automático";
    }
}
