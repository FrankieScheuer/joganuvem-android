package cloud.joganuvem;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.R;

/**
 * Helpers de construcao da interface "Neon Dusk" do Joga Nuvem Android.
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
        TextView tv = text(ctx, s.toUpperCase(), 11f, R.color.jn_c2, true);
        tv.setLetterSpacing(0.12f);
        return tv;
    }

    static TextView chip(Context ctx, String s, boolean ok) {
        TextView tv = text(ctx, s, 12f, ok ? R.color.jn_ok : R.color.jn_c1, true);
        tv.setBackgroundResource(ok ? R.drawable.jn_chip_ok : R.drawable.jn_chip_brand);
        tv.setPadding(dp(ctx, 11), dp(ctx, 5), dp(ctx, 11), dp(ctx, 5));
        return tv;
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
        b.setMinHeight(dp(ctx, 48));
        b.setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10));
        b.setGravity(Gravity.CENTER);
        b.setStateListAnimator(null);
        return b;
    }

    static Button primaryButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_primary, R.color.jn_bg);
    }

    static Button brandButton(Context ctx, String label) {
        return button(ctx, label, R.drawable.jn_btn_brand, R.color.jn_white);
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
