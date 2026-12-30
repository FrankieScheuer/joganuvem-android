package cloud.joganuvem;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

import java.util.Locale;

/**
 * Tela de abertura Neon Dusk em tela cheia para o stream de jogo no Android.
 * Substitui o SpinnerDialog antigo do Moonlight por uma experiencia de cloud
 * gaming alinhada ao player Windows (JnLaunchScreen.qml) e ao player web (/jogar).
 */
public final class JnLaunchOverlay extends FrameLayout {

    public static final class StageInfo {
        public final String label;
        public final int stepIndex; // 0=GPU, 1=Video, 2=Audio, 3=Controles
        public final int progress;  // 0..100

        public StageInfo(String label, int stepIndex, int progress) {
            this.label = label;
            this.stepIndex = stepIndex;
            this.progress = progress;
        }

        public static StageInfo fromMoonlightStage(String rawStage) {
            if (rawStage == null || rawStage.trim().isEmpty()) {
                return new StageInfo("Conectando à RTX 5080…", 0, 14);
            }
            String s = rawStage.trim().toLowerCase(Locale.ROOT);
            if (s.contains("rtsp") || s.contains("platform") || s.contains("name")
                    || s.contains("launch") || s.contains("resume")) {
                return new StageInfo("Negociando sessão com a GPU…", 0, 28);
            }
            if (s.contains("control")) {
                return new StageInfo("Estabelecendo canal seguro…", 0, 44);
            }
            if (s.contains("video")) {
                return new StageInfo("Iniciando vídeo em alta definição…", 1, 64);
            }
            if (s.contains("audio")) {
                return new StageInfo("Sincronizando áudio estéreo…", 2, 80);
            }
            if (s.contains("input")) {
                return new StageInfo("Ativando controles e baixa latência…", 3, 94);
            }
            return new StageInfo("Preparando " + rawStage.trim() + "…", 1, 52);
        }
    }

    private static final String[] STEP_NAMES = {"GPU", "Vídeo", "Áudio", "Controles"};
    private static final String[] TIPS = {
            "Controles Bluetooth e USB-OTG funcionam automaticamente.",
            "Seu progresso fica salvo na nuvem ao encerrar a sessão.",
            "Toque com 3 dedos na tela para abrir o teclado virtual.",
            "Use Wi-Fi 5 GHz ou 5G para a menor latência em 60 FPS."
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView[] stepChips = new TextView[4];
    private final TextView tvStage;
    private final TextView tvPercent;
    private final TextView tvTip;
    private final ProgressTrackView progressBar;
    private final OrbitalRingView orbitalView;
    private final AuroraScrimView auroraView;
    private final ObjectAnimator kenBurnsX;
    private final ObjectAnimator kenBurnsY;

    private int tipIndex = 0;
    private int currentProgress = 12;
    private int currentStep = 0;
    private boolean dismissed = false;

    private final Runnable tipRotator = new Runnable() {
        @Override
        public void run() {
            if (dismissed) return;
            tipIndex = (tipIndex + 1) % TIPS.length;
            tvTip.animate().alpha(0f).setDuration(200).withEndAction(() -> {
                if (dismissed) return;
                tvTip.setText(TIPS[tipIndex]);
                tvTip.animate().alpha(1f).setDuration(260).start();
            }).start();
            handler.postDelayed(this, 4200);
        }
    };

    public JnLaunchOverlay(Context context, String appName, final Runnable onCancel) {
        super(context);
        setBackgroundColor(0xFF09090D);
        setClickable(true);
        setFocusable(true);

        // 1. Hero art backdrop com animacao Ken Burns sutil
        ImageView heroBg = new ImageView(context);
        heroBg.setImageResource(R.drawable.jn_launch_hero);
        heroBg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroBg.setAlpha(0.36f);
        heroBg.setScaleX(1.03f);
        heroBg.setScaleY(1.03f);
        addView(heroBg, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        kenBurnsX = ObjectAnimator.ofFloat(heroBg, "scaleX", 1.03f, 1.11f);
        kenBurnsX.setDuration(14000);
        kenBurnsX.setRepeatCount(ValueAnimator.INFINITE);
        kenBurnsX.setRepeatMode(ValueAnimator.REVERSE);
        kenBurnsY = ObjectAnimator.ofFloat(heroBg, "scaleY", 1.03f, 1.11f);
        kenBurnsY.setDuration(14000);
        kenBurnsY.setRepeatCount(ValueAnimator.INFINITE);
        kenBurnsY.setRepeatMode(ValueAnimator.REVERSE);
        kenBurnsX.start();
        kenBurnsY.start();

        // 2. Vinheta escura + aurora Neon Dusk animada
        auroraView = new AuroraScrimView(context);
        addView(auroraView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 3. Cartao central glassmorfico
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xDB12121E);
        cardBg.setCornerRadius(dp(context, 22));
        cardBg.setStroke(dp(context, 1), 0x4DFF5C8A);
        card.setBackground(cardBg);
        int padH = dp(context, 24);
        int padV = dp(context, 20);
        card.setPadding(padH, padV, padH, padV);

        // Cabecalho: Orbital spinner + logo + titulo do jogo
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout emblemBox = new FrameLayout(context);
        int ringSz = dp(context, 62);
        orbitalView = new OrbitalRingView(context);
        emblemBox.addView(orbitalView, new LayoutParams(ringSz, ringSz));
        ImageView logo = new ImageView(context);
        logo.setImageResource(R.drawable.jn_logo);
        int logoSz = dp(context, 34);
        LayoutParams lpLogo = new LayoutParams(logoSz, logoSz);
        lpLogo.gravity = Gravity.CENTER;
        emblemBox.addView(logo, lpLogo);
        header.addView(emblemBox, new LinearLayout.LayoutParams(ringSz, ringSz));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(context, 16), 0, 0, 0);

        TextView eyebrow = new TextView(context);
        eyebrow.setText("JOGA NUVEM · RTX 5080");
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        eyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        eyebrow.setLetterSpacing(0.14f);
        eyebrow.setTextColor(0xFFFFB867);
        titleCol.addView(eyebrow);

        TextView title = new TextView(context);
        title.setText((appName != null && !appName.trim().isEmpty()) ? appName.trim() : "GTA VI");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF5F7FB);
        titleCol.addView(title);

        TextView sub = new TextView(context);
        sub.setText("60 FPS · áudio estéreo · baixa latência");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setTextColor(0xFFA3ACC2);
        titleCol.addView(sub);

        header.addView(titleCol, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        card.addView(header, lpMatch(0, 16, context));

        // Pipeline de 4 etapas
        LinearLayout stepsRow = new LinearLayout(context);
        stepsRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < STEP_NAMES.length; i++) {
            TextView pill = new TextView(context);
            pill.setText(STEP_NAMES[i]);
            pill.setGravity(Gravity.CENTER);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6));
            LinearLayout.LayoutParams lpStep = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lpStep.leftMargin = dp(context, 6);
            stepsRow.addView(pill, lpStep);
            stepChips[i] = pill;
        }
        card.addView(stepsRow, lpMatch(0, 14, context));

        // Texto de status + %
        LinearLayout statusRow = new LinearLayout(context);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        tvStage = new TextView(context);
        tvStage.setText("Conectando à RTX 5080…");
        tvStage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvStage.setTypeface(Typeface.DEFAULT_BOLD);
        tvStage.setTextColor(0xFFF5F7FB);
        statusRow.addView(tvStage, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        tvPercent = new TextView(context);
        tvPercent.setText("14%");
        tvPercent.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvPercent.setTypeface(Typeface.DEFAULT_BOLD);
        tvPercent.setTextColor(0xFFFFB867);
        statusRow.addView(tvPercent);
        card.addView(statusRow, lpMatch(0, 8, context));

        // Barra de progresso Neon Dusk com shimmer
        progressBar = new ProgressTrackView(context);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(context, 7));
        lpBar.bottomMargin = dp(context, 14);
        card.addView(progressBar, lpBar);

        // Dica rotativa
        tvTip = new TextView(context);
        tvTip.setText(TIPS[0]);
        tvTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvTip.setTextColor(0xFF8F99B5);
        tvTip.setGravity(Gravity.CENTER);
        card.addView(tvTip, lpMatch(0, 0, context));

        int maxCardW = Math.min(dp(context, 460),
                context.getResources().getDisplayMetrics().widthPixels - dp(context, 36));
        LayoutParams lpCard = new LayoutParams(Math.max(dp(context, 280), maxCardW), LayoutParams.WRAP_CONTENT);
        lpCard.gravity = Gravity.CENTER;
        addView(card, lpCard);

        // 4. Botao sutil de cancelar no canto inferior direito
        if (onCancel != null) {
            Button btnCancel = new Button(context);
            btnCancel.setText("Cancelar");
            btnCancel.setAllCaps(false);
            btnCancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            btnCancel.setTypeface(Typeface.DEFAULT_BOLD);
            btnCancel.setTextColor(0xFFC5CCE0);
            GradientDrawable cancelBg = new GradientDrawable();
            cancelBg.setColor(0x99161623);
            cancelBg.setCornerRadius(dp(context, 20));
            cancelBg.setStroke(dp(context, 1), 0x55404060);
            btnCancel.setBackground(cancelBg);
            btnCancel.setStateListAnimator(null);
            btnCancel.setMinHeight(dp(context, 38));
            btnCancel.setPadding(dp(context, 18), dp(context, 6), dp(context, 18), dp(context, 6));
            btnCancel.setOnClickListener(v -> onCancel.run());
            LayoutParams lpCancel = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lpCancel.gravity = Gravity.BOTTOM | Gravity.END;
            lpCancel.rightMargin = dp(context, 20);
            lpCancel.bottomMargin = dp(context, 18);
            addView(btnCancel, lpCancel);
        }

        applyStepStyles(0);
        progressBar.animateTo(14);
        handler.postDelayed(tipRotator, 4200);
    }

    public boolean isShowing() {
        return !dismissed && getVisibility() == View.VISIBLE;
    }

    public void setStage(String rawStage) {
        if (dismissed) return;
        StageInfo info = StageInfo.fromMoonlightStage(rawStage);
        tvStage.setText(info.label);
        if (info.stepIndex >= currentStep) {
            currentStep = info.stepIndex;
            applyStepStyles(currentStep);
        }
        if (info.progress > currentProgress) {
            currentProgress = info.progress;
            tvPercent.setText(currentProgress + "%");
            progressBar.animateTo(currentProgress);
        }
    }

    public void dismiss(boolean animated) {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        kenBurnsX.cancel();
        kenBurnsY.cancel();
        orbitalView.stop();
        auroraView.stop();
        progressBar.stop();

        if (!animated) {
            detachFromParent();
            return;
        }
        tvStage.setText("Conectado! Entrando no jogo…");
        tvPercent.setText("100%");
        applyStepStyles(4);
        progressBar.setProgressImmediate(100);
        animate()
                .alpha(0f)
                .setDuration(340)
                .setInterpolator(new DecelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        detachFromParent();
                    }
                })
                .start();
    }

    private void detachFromParent() {
        setVisibility(View.GONE);
        ViewParent parent = getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(this);
        }
    }

    private void applyStepStyles(int activeIdx) {
        for (int i = 0; i < stepChips.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(getContext(), 10));
            if (i < activeIdx) {
                bg.setColor(0x2834D399);
                bg.setStroke(dp(getContext(), 1), 0x8034D399);
                stepChips[i].setTextColor(0xFF34D399);
            } else if (i == activeIdx) {
                bg.setColors(new int[]{0x44FFB867, 0x44FF5C8A, 0x448B5CF6});
                bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
                bg.setStroke(dp(getContext(), 1), 0xCCFF5C8A);
                stepChips[i].setTextColor(0xFFF5F7FB);
            } else {
                bg.setColor(0x881A1A2B);
                bg.setStroke(dp(getContext(), 1), 0x333A3A58);
                stepChips[i].setTextColor(0xFF6B7591);
            }
            stepChips[i].setBackground(bg);
        }
    }

    private static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    private static LinearLayout.LayoutParams lpMatch(int topDp, int bottomDp, Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topDp);
        lp.bottomMargin = dp(ctx, bottomDp);
        return lp;
    }

    // ---- Custom View: Vinheta + Orbes Aurora Neon Dusk ----

    private static final class AuroraScrimView extends View {
        private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint orb1Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint orb2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator pulseAnim;
        private float phase = 0f;

        AuroraScrimView(Context ctx) {
            super(ctx);
            pulseAnim = ValueAnimator.ofFloat(0f, 1f);
            pulseAnim.setDuration(4800);
            pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
            pulseAnim.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            pulseAnim.start();
        }

        void stop() {
            pulseAnim.cancel();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            float r = Math.max(w, h) * 0.78f;
            vignettePaint.setShader(new RadialGradient(
                    w * 0.5f, h * 0.5f, r,
                    new int[]{0x9909090D, 0xDF09090D, 0xF709090D},
                    new float[]{0f, 0.58f, 1f},
                    Shader.TileMode.CLAMP));
            orb1Paint.setShader(new RadialGradient(
                    w * 0.18f, h * 0.22f, Math.max(w, h) * 0.42f,
                    new int[]{0x38FF5C8A, 0x16FFB867, 0x00000000},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            orb2Paint.setShader(new RadialGradient(
                    w * 0.84f, h * 0.78f, Math.max(w, h) * 0.44f,
                    new int[]{0x388B5CF6, 0x14FF5C8A, 0x00000000},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            canvas.drawRect(0, 0, w, h, vignettePaint);
            orb1Paint.setAlpha((int) (175 + 80 * phase));
            orb2Paint.setAlpha((int) (255 - 80 * phase));
            canvas.drawRect(0, 0, w, h, orb1Paint);
            canvas.drawRect(0, 0, w, h, orb2Paint);
        }
    }

    // ---- Custom View: Aneis Orbitais Giratorios ----

    private static final class OrbitalRingView extends View {
        private final Paint outerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF outerRect = new RectF();
        private final RectF innerRect = new RectF();
        private final ValueAnimator spinAnim;
        private float angle = 0f;

        OrbitalRingView(Context ctx) {
            super(ctx);
            float stroke = dp(ctx, 3);
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(stroke);
            trackPaint.setColor(0x28FFFFFF);

            outerPaint.setStyle(Paint.Style.STROKE);
            outerPaint.setStrokeWidth(stroke);
            outerPaint.setStrokeCap(Paint.Cap.ROUND);

            innerPaint.setStyle(Paint.Style.STROKE);
            innerPaint.setStrokeWidth(dp(ctx, 2));
            innerPaint.setStrokeCap(Paint.Cap.ROUND);
            innerPaint.setColor(0xAA8B5CF6);

            spinAnim = ValueAnimator.ofFloat(0f, 360f);
            spinAnim.setDuration(2400);
            spinAnim.setRepeatCount(ValueAnimator.INFINITE);
            spinAnim.setInterpolator(new LinearInterpolator());
            spinAnim.addUpdateListener(a -> {
                angle = (float) a.getAnimatedValue();
                invalidate();
            });
            spinAnim.start();
        }

        void stop() {
            spinAnim.cancel();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            float pad1 = outerPaint.getStrokeWidth();
            outerRect.set(pad1, pad1, w - pad1, h - pad1);
            float pad2 = pad1 + dp(getContext(), 6);
            innerRect.set(pad2, pad2, w - pad2, h - pad2);
            outerPaint.setShader(new SweepGradient(
                    w * 0.5f, h * 0.5f,
                    new int[]{0x00FFB867, 0xFFFFB867, 0xFFFF5C8A, 0xFF8B5CF6},
                    new float[]{0f, 0.35f, 0.7f, 1f}));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            canvas.drawOval(outerRect, trackPaint);

            canvas.save();
            canvas.rotate(angle, cx, cy);
            canvas.drawArc(outerRect, 0f, 250f, false, outerPaint);
            canvas.restore();

            canvas.save();
            canvas.rotate(-angle * 1.4f, cx, cy);
            canvas.drawArc(innerRect, 20f, 120f, false, innerPaint);
            canvas.restore();
        }
    }

    // ---- Custom View: Barra de Progresso Neon Dusk com Shimmer ----

    private static final class ProgressTrackView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF fillRect = new RectF();
        private final ValueAnimator shimmerAnim;
        private ValueAnimator progressAnim;
        private float progress = 12f;
        private float shimmerPos = -0.3f;

        ProgressTrackView(Context ctx) {
            super(ctx);
            trackPaint.setColor(0xFF232336);
            shimmerAnim = ValueAnimator.ofFloat(-0.25f, 1.25f);
            shimmerAnim.setDuration(1500);
            shimmerAnim.setRepeatCount(ValueAnimator.INFINITE);
            shimmerAnim.setInterpolator(new LinearInterpolator());
            shimmerAnim.addUpdateListener(a -> {
                shimmerPos = (float) a.getAnimatedValue();
                invalidate();
            });
            shimmerAnim.start();
        }

        void animateTo(int target) {
            if (progressAnim != null) progressAnim.cancel();
            progressAnim = ValueAnimator.ofFloat(progress, Math.max(0f, Math.min(100f, target)));
            progressAnim.setDuration(420);
            progressAnim.setInterpolator(new DecelerateInterpolator());
            progressAnim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            progressAnim.start();
        }

        void setProgressImmediate(int value) {
            if (progressAnim != null) progressAnim.cancel();
            progress = Math.max(0f, Math.min(100f, value));
            invalidate();
        }

        void stop() {
            shimmerAnim.cancel();
            if (progressAnim != null) progressAnim.cancel();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            fillPaint.setShader(new LinearGradient(
                    0, 0, w, 0,
                    new int[]{0xFFFFB867, 0xFFFF5C8A, 0xFF8B5CF6},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h * 0.5f;
            trackRect.set(0, 0, w, h);
            canvas.drawRoundRect(trackRect, r, r, trackPaint);

            float fw = Math.max(h, w * (progress / 100f));
            fillRect.set(0, 0, Math.min(w, fw), h);
            canvas.drawRoundRect(fillRect, r, r, fillPaint);

            // Shimmer glint restrito a area preenchida
            float sx = shimmerPos * fw;
            float sw = Math.max(h * 3f, fw * 0.25f);
            shimmerPaint.setShader(new LinearGradient(
                    sx - sw, 0, sx + sw, 0,
                    new int[]{0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.save();
            canvas.clipRect(0, 0, Math.min(w, fw), h);
            canvas.drawRoundRect(fillRect, r, r, shimmerPaint);
            canvas.restore();
        }
    }
}
