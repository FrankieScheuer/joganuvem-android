package cloud.joganuvem;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ImageSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.R;

/**
 * Sistema de componentes visuais "Neon Dusk" do Joga Nuvem Android.
 */
final class JnUi {
    private JnUi() {}

    static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    static LinearLayout.LayoutParams lpMatchWrap(int topDp, int bottomDp, Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topDp);
        lp.bottomMargin = dp(ctx, bottomDp);
        return lp;
    }

    static void clipRounded(View v, final int radiusPx) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        v.setClipToOutline(true);
    }

    static GradientDrawable roundRect(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    static GradientDrawable gradientRect(int[] colors, GradientDrawable.Orientation orientation,
                                         int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable(orientation, colors);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    static LinearLayout card(Context ctx, boolean hero) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(hero ? R.drawable.jn_hero_bg : R.drawable.jn_card_bg);
        int p = dp(ctx, 18);
        box.setPadding(p, p, p, p);
        return box;
    }

    static TextView text(Context ctx, String s, float sp, int colorRes, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(ctx.getResources().getColor(colorRes));
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    static TextView eyebrow(Context ctx, String s) {
        TextView tv = text(ctx, s.toUpperCase(), 10.5f, R.color.jn_c1, true);
        tv.setLetterSpacing(0.14f);
        return tv;
    }

    static TextView chip(Context ctx, String s, boolean ok) {
        TextView tv = text(ctx, s, 11.5f, ok ? R.color.jn_ok : R.color.jn_c1, true);
        tv.setBackgroundResource(ok ? R.drawable.jn_chip_ok : R.drawable.jn_chip_brand);
        tv.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        return tv;
    }

    static TextView glassBadge(Context ctx, String s, int textColor, int dotColor) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setBackground(roundRect(0xB8090910, dotColor != 0 ? (0x66000000 | (dotColor & 0x00FFFFFF)) : 0x44FFFFFF,
                dp(ctx, 1), dp(ctx, 999)));
        tv.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    static ImageView tintedIcon(Context ctx, int drawableRes, int sizeDp, int tintColor) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(drawableRes);
        iv.setColorFilter(tintColor, PorterDuff.Mode.SRC_IN);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp)));
        return iv;
    }

    static LinearLayout sectionHeader(Context ctx, int iconRes, int iconTint, String title, String subtitle) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout iconWrap = new LinearLayout(ctx);
        iconWrap.setGravity(Gravity.CENTER);
        iconWrap.setBackground(roundRect(0x22000000 | (iconTint & 0x00FFFFFF),
                0x55000000 | (iconTint & 0x00FFFFFF), dp(ctx, 1), dp(ctx, 11)));
        int boxSz = dp(ctx, 36);
        iconWrap.addView(tintedIcon(ctx, iconRes, 18, iconTint));
        row.addView(iconWrap, new LinearLayout.LayoutParams(boxSz, boxSz));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(ctx, 12), 0, 0, 0);
        col.addView(text(ctx, title, 15.5f, R.color.jn_text, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            col.addView(text(ctx, subtitle, 12f, R.color.jn_text_2, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    static LinearLayout settingRow(Context ctx, String label, String value, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundRect(0xFF1A1A2B, 0xFF2A2C44, dp(ctx, 1), dp(ctx, 13)));
        row.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(onClick);

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(ctx, label, 13.5f, R.color.jn_text, true));
        left.addView(text(ctx, value, 12f, R.color.jn_c1, false));
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = text(ctx, "›", 20f, R.color.jn_text_3, true);
        chev.setPadding(dp(ctx, 8), 0, 0, 0);
        row.addView(chev);
        return row;
    }

    static EditText input(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextColor(ctx.getResources().getColor(R.color.jn_text));
        et.setHintTextColor(ctx.getResources().getColor(R.color.jn_text_3));
        et.setBackgroundResource(R.drawable.jn_input_bg);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        int h = dp(ctx, 14);
        int v = dp(ctx, 12);
        et.setPadding(h, v, h, v);
        et.setMinHeight(dp(ctx, 48));
        et.setSingleLine(true);
        return et;
    }

    static Button button(Context ctx, String label, int bgRes, int textColorRes) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(ctx.getResources().getColor(textColorRes));
        b.setBackgroundResource(bgRes);
        b.setMinHeight(dp(ctx, 50));
        b.setPadding(dp(ctx, 18), dp(ctx, 11), dp(ctx, 18), dp(ctx, 11));
        b.setGravity(Gravity.CENTER);
        b.setStateListAnimator(null);
        return b;
    }

    static Button primaryButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_brand, R.color.jn_white);
    }

    static Button brandButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_brand, R.color.jn_white);
    }

    static Button brandIconButton(Context ctx, String label, int iconRes) {
        Button b = brandButton(ctx, label);
        b.setMinHeight(dp(ctx, 52));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        Drawable d = ctx.getResources().getDrawable(iconRes);
        if (d != null) {
            d = d.mutate();
            int sz = dp(ctx, 18);
            d.setBounds(0, 0, sz, sz);
            d.setColorFilter(0xFFFFFFFF, PorterDuff.Mode.SRC_IN);
            SpannableStringBuilder ssb = new SpannableStringBuilder("   " + label);
            int align = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ImageSpan.ALIGN_CENTER
                    : ImageSpan.ALIGN_BASELINE;
            ssb.setSpan(new ImageSpan(d, align), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setText(ssb);
        }
        return b;
    }

    static Button secondaryButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_secondary, R.color.jn_text);
    }

    static Button dangerButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_danger, R.color.jn_err);
    }

    static View spacer(Context ctx, int dpHeight) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(ctx, dpHeight)));
        return v;
    }

    static void copyToClipboard(Context ctx, String label, String text) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(ctx, "Copiado para a área de transferência.", Toast.LENGTH_SHORT).show();
        }
    }

    static void openUrl(Context ctx, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            ctx.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(ctx, "Não foi possível abrir o link.", Toast.LENGTH_SHORT).show();
        }
    }

    static int passwordInputType(boolean visible) {
        return InputType.TYPE_CLASS_TEXT | (visible
                ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_PASSWORD);
    }
}
