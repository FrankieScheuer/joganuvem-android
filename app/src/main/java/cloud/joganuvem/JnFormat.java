package cloud.joganuvem;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Formatadores puros (pt-BR) de tempo, moeda, CPF e datas, sem dependencia de Android.
 */
public final class JnFormat {
    private static final Locale PT_BR = new Locale("pt", "BR");

    private JnFormat() {}

    public static String balanceText(int totalSeconds) {
        if (totalSeconds <= 0) {
            return "Sem horas";
        }
        int hours = totalSeconds / 3600;
        int mins = (totalSeconds % 3600) / 60;
        int secs = totalSeconds % 60;
        if (hours > 0 && mins > 0) {
            return hours + "h " + mins + "min";
        }
        if (hours > 0) {
            return hours + (hours == 1 ? " hora" : " horas");
        }
        if (mins > 0) {
            return mins + " min";
        }
        return secs + " s";
    }

    public static String countdownText(int totalSeconds) {
        int s = Math.max(0, totalSeconds);
        int h = s / 3600;
        int m = (s % 3600) / 60;
        int sec = s % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        }
        return String.format(Locale.US, "%02d:%02d", m, sec);
    }

    public static String signedDuration(int seconds) {
        if (seconds == 0) return "0 min";
        String sign = seconds > 0 ? "+" : "-";
        return sign + balanceText(Math.abs(seconds));
    }

    public static String brl(double value) {
        NumberFormat nf = NumberFormat.getCurrencyInstance(PT_BR);
        return nf.format(value);
    }

    public static String dateTime(long epochSeconds) {
        if (epochSeconds <= 0) return "";
        SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm", PT_BR);
        return sdf.format(new Date(epochSeconds * 1000L));
    }

    public static String digitsOnly(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
        }
        return sb.toString();
    }

    public static boolean isValidCpf(String raw) {
        String d = digitsOnly(raw);
        if (d.length() != 11) return false;
        boolean allSame = true;
        for (int i = 1; i < 11; i++) {
            if (d.charAt(i) != d.charAt(0)) {
                allSame = false;
                break;
            }
        }
        if (allSame) return false;
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (d.charAt(i) - '0') * (10 - i);
        }
        int d1 = 11 - (sum % 11);
        if (d1 >= 10) d1 = 0;
        if (d1 != (d.charAt(9) - '0')) return false;

        sum = 0;
        for (int i = 0; i < 10; i++) {
            sum += (d.charAt(i) - '0') * (11 - i);
        }
        int d2 = 11 - (sum % 11);
        if (d2 >= 10) d2 = 0;
        return d2 == (d.charAt(10) - '0');
    }
}
