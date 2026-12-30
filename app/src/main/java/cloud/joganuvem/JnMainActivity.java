package cloud.joganuvem;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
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
    private FrameLayout contentHost;
    private LinearLayout bottomNav;
    private final TextView[] navButtons = new TextView[4];

    private int currentTab = TAB_HOME;
    private boolean signupMode = false;
    private boolean passwordVisible = false;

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(getResources().getColor(R.color.jn_bg));
            w.setNavigationBarColor(getResources().getColor(R.color.jn_bg_elevated));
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

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setFitsSystemWindows(true);

        contentHost = new FrameLayout(this);
        shell.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(getResources().getColor(R.color.jn_bg_elevated));
        bottomNav.setPadding(JnUi.dp(this, 6), JnUi.dp(this, 8), JnUi.dp(this, 6), JnUi.dp(this, 10));
        bottomNav.setVisibility(View.GONE);

        View navDivider = new View(this);
        navDivider.setBackgroundColor(getResources().getColor(R.color.jn_stroke));
        shell.addView(navDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, JnUi.dp(this, 1)));

        String[] labels = {"Início", "Horas", "Extrato", "Ajustes"};
        for (int i = 0; i < labels.length; i++) {
            final int tabIndex = i;
            TextView item = new TextView(this);
            item.setText(labels[i]);
            item.setGravity(Gravity.CENTER);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            item.setPadding(JnUi.dp(this, 4), JnUi.dp(this, 10), JnUi.dp(this, 4), JnUi.dp(this, 10));
            item.setFocusable(true);
            item.setOnClickListener(v -> selectTab(tabIndex));
            bottomNav.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navButtons[i] = item;
        }
        shell.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootFrame.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
            navButtons[i].setTextColor(getResources().getColor(active ? R.color.jn_c1 : R.color.jn_text_2));
            navButtons[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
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
        bottomNav.setVisibility(View.GONE);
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
                    bottomNav.setVisibility(View.VISIBLE);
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
        bottomNav.setVisibility(View.GONE);
        contentHost.removeAllViews();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = JnUi.dp(this, 22);
        wrap.setPadding(pad, JnUi.dp(this, 36), pad, JnUi.dp(this, 32));

        // Header marca
        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.jn_logo);
        brandRow.addView(logo, new LinearLayout.LayoutParams(JnUi.dp(this, 46), JnUi.dp(this, 46)));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(JnUi.dp(this, 12), 0, 0, 0);
        titleCol.addView(JnUi.text(this, "Joga Nuvem", 22f, R.color.jn_text, true));
        titleCol.addView(JnUi.text(this, "GTA VI na nuvem · Android", 13f, R.color.jn_text_2, false));
        brandRow.addView(titleCol);
        wrap.addView(brandRow, JnUi.lpMatchWrap(0, 24, this));

        // Card formulario
        LinearLayout card = JnUi.card(this, true);

        // Alternador Entrar / Criar conta
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnModeLogin = signupMode
                ? JnUi.secondaryButton(this, "Entrar")
                : JnUi.primaryButton(this, "Entrar");
        Button btnModeSignup = signupMode
                ? JnUi.primaryButton(this, "Criar conta")
                : JnUi.secondaryButton(this, "Criar conta");
        btnModeLogin.setOnClickListener(v -> {
            signupMode = false;
            renderAuth(null);
        });
        btnModeSignup.setOnClickListener(v -> {
            signupMode = true;
            renderAuth(null);
        });
        LinearLayout.LayoutParams lpHalf1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpHalf1.rightMargin = JnUi.dp(this, 6);
        LinearLayout.LayoutParams lpHalf2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpHalf2.leftMargin = JnUi.dp(this, 6);
        modeRow.addView(btnModeLogin, lpHalf1);
        modeRow.addView(btnModeSignup, lpHalf2);
        card.addView(modeRow, JnUi.lpMatchWrap(0, 18, this));

        card.addView(JnUi.text(this, "E-mail", 13f, R.color.jn_text_2, true), JnUi.lpMatchWrap(0, 6, this));
        final EditText etEmail = JnUi.input(this, "voce@exemplo.com",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        card.addView(etEmail, JnUi.lpMatchWrap(0, 14, this));

        card.addView(JnUi.text(this, "Senha", 13f, R.color.jn_text_2, true), JnUi.lpMatchWrap(0, 6, this));
        final EditText etPass = JnUi.input(this, signupMode ? "Mínimo 8 caracteres" : "Sua senha",
                JnUi.passwordInputType(passwordVisible));
        card.addView(etPass, JnUi.lpMatchWrap(0, 8, this));

        TextView togglePass = JnUi.text(this, passwordVisible ? "Ocultar senha" : "Mostrar senha",
                12.5f, R.color.jn_c1, true);
        togglePass.setPadding(0, JnUi.dp(this, 4), 0, JnUi.dp(this, 10));
        togglePass.setOnClickListener(v -> {
            passwordVisible = !passwordVisible;
            int sel = etPass.getSelectionEnd();
            etPass.setInputType(JnUi.passwordInputType(passwordVisible));
            if (sel >= 0) etPass.setSelection(sel);
            togglePass.setText(passwordVisible ? "Ocultar senha" : "Mostrar senha");
        });
        card.addView(togglePass);

        final CheckBox cbTerms = new CheckBox(this);
        if (signupMode) {
            cbTerms.setText("Li e aceito os Termos de Uso e a Política de Privacidade");
            cbTerms.setTextColor(getResources().getColor(R.color.jn_text_2));
            cbTerms.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            card.addView(cbTerms, JnUi.lpMatchWrap(2, 6, this));

            LinearLayout legalLinks = new LinearLayout(this);
            legalLinks.setOrientation(LinearLayout.HORIZONTAL);
            TextView lkTerms = JnUi.text(this, "Ler Termos", 12.5f, R.color.jn_c2, true);
            lkTerms.setPadding(0, JnUi.dp(this, 4), JnUi.dp(this, 16), JnUi.dp(this, 12));
            lkTerms.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/termos"));
            TextView lkPriv = JnUi.text(this, "Privacidade", 12.5f, R.color.jn_c2, true);
            lkPriv.setPadding(0, JnUi.dp(this, 4), 0, JnUi.dp(this, 12));
            lkPriv.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/privacidade"));
            legalLinks.addView(lkTerms);
            legalLinks.addView(lkPriv);
            card.addView(legalLinks);
        }

        final TextView tvErr = JnUi.text(this, errorMsg != null ? errorMsg : "", 13.5f, R.color.jn_err, false);
        tvErr.setVisibility(errorMsg != null && !errorMsg.isEmpty() ? View.VISIBLE : View.GONE);
        card.addView(tvErr, JnUi.lpMatchWrap(4, 10, this));

        final Button btnSubmit = JnUi.primaryButton(this, signupMode ? "Criar conta" : "Entrar");
        btnSubmit.setOnClickListener(v -> {
            String email = etEmail.getText().toString().trim();
            String pass = etPass.getText().toString();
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
                        btnSubmit.setText(isReg ? "Criar conta" : "Entrar");
                        tvErr.setText(ex.getMessage());
                        tvErr.setVisibility(View.VISIBLE);
                    });
                }
            });
        });
        card.addView(btnSubmit, JnUi.lpMatchWrap(4, 12, this));

        if (!signupMode) {
            TextView forgot = JnUi.text(this, "Esqueci minha senha", 13f, R.color.jn_text_2, false);
            forgot.setGravity(Gravity.CENTER);
            forgot.setPadding(0, JnUi.dp(this, 6), 0, JnUi.dp(this, 4));
            forgot.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/esqueci"));
            card.addView(forgot, JnUi.lpMatchWrap(0, 0, this));
        }

        wrap.addView(card, JnUi.lpMatchWrap(0, 18, this));

        TextView note = JnUi.text(this,
                "Suporte nativo a controle na tela (touch) e controles Bluetooth / USB-OTG.",
                12.5f, R.color.jn_text_3, false);
        note.setGravity(Gravity.CENTER);
        wrap.addView(note);

        scroll.addView(wrap);
        contentHost.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ==================== RENDERIZACAO DAS ABAS ====================

    private void renderCurrentTab() {
        if (meState == null) return;
        tvSessionCountdown = null;
        tvPixCountdown = null;
        contentHost.removeAllViews();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int p = JnUi.dp(this, 18);
        body.setPadding(p, JnUi.dp(this, 16), p, JnUi.dp(this, 28));

        switch (currentTab) {
            case TAB_HOME:
                buildHomeTab(body);
                break;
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

        scroll.addView(body);
        contentHost.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ---------- ABA INICIO ----------

    private void buildHomeTab(LinearLayout root) {
        // Cabecalho
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.jn_logo);
        top.addView(logo, new LinearLayout.LayoutParams(JnUi.dp(this, 36), JnUi.dp(this, 36)));
        LinearLayout topTxt = new LinearLayout(this);
        topTxt.setOrientation(LinearLayout.VERTICAL);
        topTxt.setPadding(JnUi.dp(this, 10), 0, 0, 0);
        topTxt.addView(JnUi.text(this, "Joga Nuvem", 18f, R.color.jn_text, true));
        topTxt.addView(JnUi.text(this, meState.email, 12.5f, R.color.jn_text_2, false));
        top.addView(topTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnRefresh = JnUi.secondaryButton(this, "Atualizar");
        btnRefresh.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnRefresh.setMinHeight(JnUi.dp(this, 36));
        btnRefresh.setPadding(JnUi.dp(this, 12), JnUi.dp(this, 6), JnUi.dp(this, 12), JnUi.dp(this, 6));
        btnRefresh.setOnClickListener(v -> refreshAll(false));
        top.addView(btnRefresh);
        root.addView(top, JnUi.lpMatchWrap(0, 14, this));

        // Banner de atualizacao APK
        if (latestRelease != null && latestRelease.versionCode > BuildConfig.VERSION_CODE) {
            LinearLayout upd = JnUi.card(this, true);
            upd.addView(JnUi.eyebrow(this, "Nova versão disponível"));
            upd.addView(JnUi.text(this, "Joga Nuvem " + latestRelease.version + " (" + latestRelease.size + ")",
                    15f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 10, this));
            Button btnUpd = JnUi.brandButton(this, "Baixar atualização");
            btnUpd.setOnClickListener(v -> JnUi.openUrl(this, api.getBaseUrl() + "/download/" + latestRelease.apk));
            upd.addView(btnUpd, JnUi.lpMatchWrap(0, 0, this));
            root.addView(upd, JnUi.lpMatchWrap(0, 14, this));
        }

        // Card saldo + chips
        LinearLayout balCard = JnUi.card(this, false);
        balCard.addView(JnUi.eyebrow(this, "Seu saldo"));
        balCard.addView(JnUi.text(this, JnFormat.balanceText(meState.balance),
                30f, meState.balance > 0 ? R.color.jn_text : R.color.jn_warn, true),
                JnUi.lpMatchWrap(4, 10, this));

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView chipNet = JnUi.chip(this,
                meState.paused ? "Em manutenção" : (prefs.isOnUnmeteredWifi() ? "Wi-Fi · 1080p pronto" : "Rede móvel · 720p"),
                !meState.paused);
        LinearLayout.LayoutParams lpC1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpC1.rightMargin = JnUi.dp(this, 8);
        chipRow.addView(chipNet, lpC1);

        boolean padAttached = JnStreamLauncher.hasPhysicalGamepad(this);
        TextView chipPad = JnUi.chip(this,
                padAttached ? "Controle físico conectado" : "Controle na tela pronto",
                true);
        chipRow.addView(chipPad);
        balCard.addView(chipRow);
        root.addView(balCard, JnUi.lpMatchWrap(0, 14, this));

        // Card de sessao ativa (fila / oferta / conectando / pronta)
        boolean hasActiveSess = sessionState != null && sessionState.id != null
                && !"idle".equals(sessionState.state);
        if (connectingMessage != null || hasActiveSess) {
            buildSessionCard(root);
        }

        // Card principal GTA VI (quando nao esta em fila/oferta/conectando)
        if (!hasActiveSess && connectingMessage == null) {
            LinearLayout hero = JnUi.card(this, true);
            hero.addView(JnUi.eyebrow(this, "Catálogo · RTX 5080"));
            hero.addView(JnUi.text(this, "GTA VI", 28f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 4, this));
            hero.addView(JnUi.text(this, "60 FPS · áudio estéreo · save exclusivo na nuvem",
                    13.5f, R.color.jn_text_2, false), JnUi.lpMatchWrap(0, 14, this));

            // Resumo rapido de qualidade e controle
            hero.addView(JnUi.text(this, "Qualidade: " + qualityLabel(prefs.getQualityPreset())
                    + "   ·   Controle: " + oscLabel(prefs.getOscMode()),
                    12.5f, R.color.jn_c1, true), JnUi.lpMatchWrap(0, 14, this));

            if (meState.paused) {
                hero.addView(JnUi.text(this, "Serviço temporariamente em manutenção. Volte em instantes.",
                        13.5f, R.color.jn_warn, true), JnUi.lpMatchWrap(0, 12, this));
            }

            if (meState.balance > 0) {
                Button btnPlay = JnUi.primaryButton(this, "Jogar agora");
                btnPlay.setEnabled(!meState.paused);
                btnPlay.setOnClickListener(v -> onPlayClicked());
                hero.addView(btnPlay, JnUi.lpMatchWrap(0, 10, this));
            } else {
                Button btnBuyNow = JnUi.brandButton(this, "Comprar horas com PIX");
                btnBuyNow.setOnClickListener(v -> selectTab(TAB_BUY));
                hero.addView(btnBuyNow, JnUi.lpMatchWrap(0, 10, this));
            }

            Button btnQuickSettings = JnUi.secondaryButton(this, "Ajustar qualidade e controle");
            btnQuickSettings.setOnClickListener(v -> selectTab(TAB_SETTINGS));
            hero.addView(btnQuickSettings, JnUi.lpMatchWrap(0, 0, this));
            root.addView(hero, JnUi.lpMatchWrap(0, 14, this));
        }

        // Atalho comprar horas quando ja tem saldo
        if (meState.balance > 0) {
            Button btnAddHours = JnUi.secondaryButton(this, "Adicionar mais horas via PIX");
            btnAddHours.setOnClickListener(v -> selectTab(TAB_BUY));
            root.addView(btnAddHours, JnUi.lpMatchWrap(0, 0, this));
        }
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
        root.addView(JnUi.eyebrow(this, "Comprar horas · PIX"));
        root.addView(JnUi.text(this, "Escolha um pacote", 24f, R.color.jn_text, true),
                JnUi.lpMatchWrap(4, 14, this));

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
                    ? JnUi.brandButton(this, "Pagar com PIX")
                    : JnUi.primaryButton(this, "Pagar com PIX");
            btnChoose.setOnClickListener(v -> {
                selectedPack = pack;
                appliedCoupon = null;
                draftCouponCode = "";
                renderCurrentTab();
            });
            card.addView(btnChoose, JnUi.lpMatchWrap(0, 0, this));
            root.addView(card, JnUi.lpMatchWrap(0, 12, this));
        }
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
        root.addView(card, JnUi.lpMatchWrap(0, 12, this));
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
        Button btnRef = JnUi.secondaryButton(this, "Atualizar");
        btnRef.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnRef.setMinHeight(JnUi.dp(this, 36));
        btnRef.setOnClickListener(v -> loadHistory());
        hdr.addView(btnRef);
        root.addView(hdr, JnUi.lpMatchWrap(0, 14, this));

        if (!historyLoaded) {
            LinearLayout card = JnUi.card(this, false);
            card.addView(JnUi.text(this, "Carregando extrato…", 14f, R.color.jn_text_2, false));
            root.addView(card);
            return;
        }
        if (historyItems.isEmpty()) {
            LinearLayout card = JnUi.card(this, false);
            card.addView(JnUi.text(this, "Nenhum lançamento ainda.", 14.5f, R.color.jn_text_2, false));
            root.addView(card);
            return;
        }

        LinearLayout listCard = JnUi.card(this, false);
        for (int i = 0; i < historyItems.size(); i++) {
            JnApi.HistoryItem item = historyItems.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, JnUi.dp(this, 10), 0, JnUi.dp(this, 10));

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.addView(JnUi.text(this, item.description(), 14.5f, R.color.jn_text, true));
            left.addView(JnUi.text(this, JnFormat.dateTime(item.ts), 12f, R.color.jn_text_3, false));
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView val = JnUi.text(this, JnFormat.signedDuration(item.seconds),
                    15f, item.seconds >= 0 ? R.color.jn_ok : R.color.jn_err, true);
            row.addView(val);
            listCard.addView(row);

            if (i + 1 < historyItems.size()) {
                View div = new View(this);
                div.setBackgroundColor(getResources().getColor(R.color.jn_stroke));
                listCard.addView(div, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, JnUi.dp(this, 1)));
            }
        }
        root.addView(listCard);
    }

    // ---------- ABA AJUSTES ----------

    private void buildSettingsTab(LinearLayout root) {
        root.addView(JnUi.eyebrow(this, "Preferências"));
        root.addView(JnUi.text(this, "Ajustes", 24f, R.color.jn_text, true), JnUi.lpMatchWrap(4, 14, this));

        // Streaming
        LinearLayout vidCard = JnUi.card(this, false);
        vidCard.addView(JnUi.eyebrow(this, "Vídeo e rede"));
        vidCard.addView(JnUi.text(this, "Qualidade: " + qualityLabel(prefs.getQualityPreset()),
                15f, R.color.jn_text, true), JnUi.lpMatchWrap(6, 8, this));
        Button btnQuality = JnUi.secondaryButton(this, "Alterar qualidade do stream");
        btnQuality.setOnClickListener(v -> showQualityPicker());
        vidCard.addView(btnQuality, JnUi.lpMatchWrap(0, 12, this));

        vidCard.addView(JnUi.text(this, "Codec: " + codecLabel(prefs.getVideoCodec()),
                15f, R.color.jn_text, true), JnUi.lpMatchWrap(0, 8, this));
        Button btnCodec = JnUi.secondaryButton(this, "Alterar codec (H.264 / HEVC)");
        btnCodec.setOnClickListener(v -> showCodecPicker());
        vidCard.addView(btnCodec, JnUi.lpMatchWrap(0, 12, this));

        Switch swPerf = new Switch(this);
        swPerf.setText("Mostrar estatísticas de FPS e latência na tela");
        swPerf.setTextColor(getResources().getColor(R.color.jn_text));
        swPerf.setChecked(prefs.isPerfOverlay());
        swPerf.setOnCheckedChangeListener((b, on) -> prefs.setPerfOverlay(on));
        vidCard.addView(swPerf);
        root.addView(vidCard, JnUi.lpMatchWrap(0, 14, this));

        // Controles
        LinearLayout padCard = JnUi.card(this, false);
        padCard.addView(JnUi.eyebrow(this, "Controles"));
        padCard.addView(JnUi.text(this, "Controle virtual na tela: " + oscLabel(prefs.getOscMode()),
                15f, R.color.jn_text, true), JnUi.lpMatchWrap(6, 8, this));
        Button btnOsc = JnUi.secondaryButton(this, "Alterar modo do controle na tela");
        btnOsc.setOnClickListener(v -> showOscPicker());
        padCard.addView(btnOsc, JnUi.lpMatchWrap(0, 12, this));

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
        privCard.addView(JnUi.eyebrow(this, "Privacidade"));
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
