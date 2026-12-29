package cloud.joganuvem;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.preference.PreferenceManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Armazena o token Bearer cifrado (Android Keystore AES-GCM) e sincroniza as
 * preferencias de stream e controle do Joga Nuvem para o engine Moonlight.
 */
public final class JnPrefs implements JnApi.TokenCallback {
    public static final String DEFAULT_HOST = "152.67.54.174";
    public static final String QUALITY_AUTO = "auto";
    public static final String QUALITY_1080P60 = "1080p60";
    public static final String QUALITY_720P60 = "720p60";
    public static final String QUALITY_720P30 = "720p30";

    public static final String CODEC_H264 = "h264";
    public static final String CODEC_HEVC = "hevc";
    public static final String CODEC_AUTO = "auto";

    public static final String OSC_AUTO = "auto";
    public static final String OSC_ALWAYS = "always";
    public static final String OSC_OFF = "off";

    private static final String PREF_FILE = "joganuvem_prefs";
    private static final String KEY_TOKEN_ENC = "token_enc";
    private static final String KEY_TOKEN_PLAIN = "token_plain";
    private static final String KEY_HOST = "last_host";
    private static final String KEY_QUALITY = "quality_preset";
    private static final String KEY_CODEC = "video_codec";
    private static final String KEY_OSC_MODE = "osc_mode";
    private static final String KEY_OSC_OPACITY = "osc_opacity";
    private static final String KEY_VIBRATE_OSC = "vibrate_osc";
    private static final String KEY_PERF_OVERLAY = "perf_overlay";
    private static final String KEY_ALIAS = "joganuvem_token_aes_v1";

    public static final class ResolvedStream {
        public final String resolution;
        public final String fps;
        public final int bitrateKbps;
        public final String videoFormatPref;

        public ResolvedStream(String resolution, String fps, int bitrateKbps, String videoFormatPref) {
            this.resolution = resolution;
            this.fps = fps;
            this.bitrateKbps = bitrateKbps;
            this.videoFormatPref = videoFormatPref;
        }
    }

    private final Context appContext;
    private final SharedPreferences prefs;

    public JnPrefs(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
    }

    @Override
    public synchronized String getToken() {
        String enc = prefs.getString(KEY_TOKEN_ENC, null);
        if (enc != null && !enc.isEmpty()) {
            String dec = decryptToken(enc);
            if (dec != null && !dec.isEmpty()) {
                return dec;
            }
        }
        String legacy = prefs.getString(KEY_TOKEN_PLAIN, null);
        return (legacy != null && !legacy.isEmpty()) ? legacy : null;
    }

    @Override
    public synchronized void saveToken(String token) {
        if (token == null || token.isEmpty()) {
            clearToken();
            return;
        }
        String enc = encryptToken(token);
        SharedPreferences.Editor ed = prefs.edit();
        if (enc != null) {
            ed.putString(KEY_TOKEN_ENC, enc).remove(KEY_TOKEN_PLAIN);
        } else {
            // Fallback apenas em Android 5 (API 21-22) sem AES-GCM no AndroidKeyStore.
            ed.putString(KEY_TOKEN_PLAIN, token).remove(KEY_TOKEN_ENC);
        }
        ed.apply();
    }

    @Override
    public synchronized void clearToken() {
        prefs.edit().remove(KEY_TOKEN_ENC).remove(KEY_TOKEN_PLAIN).apply();
    }

    private static SecretKey getOrCreateKey() throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return null;
        }
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    private static String encryptToken(String plain) {
        try {
            SecretKey key = getOrCreateKey();
            if (key == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String decryptToken(String encoded) {
        try {
            int sep = encoded.indexOf(':');
            if (sep <= 0) return null;
            SecretKey key = getOrCreateKey();
            if (key == null) return null;
            byte[] iv = Base64.decode(encoded.substring(0, sep), Base64.NO_WRAP);
            byte[] ct = Base64.decode(encoded.substring(sep + 1), Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    public String getLastHost() {
        String h = prefs.getString(KEY_HOST, DEFAULT_HOST);
        return JnApi.isValidHost(h) ? h : DEFAULT_HOST;
    }

    public void setLastHost(String host) {
        if (JnApi.isValidHost(host)) {
            prefs.edit().putString(KEY_HOST, host).apply();
        }
    }

    public String getQualityPreset() {
        return prefs.getString(KEY_QUALITY, QUALITY_AUTO);
    }

    public void setQualityPreset(String preset) {
        prefs.edit().putString(KEY_QUALITY, preset).apply();
    }

    public String getVideoCodec() {
        return prefs.getString(KEY_CODEC, CODEC_H264);
    }

    public void setVideoCodec(String codec) {
        prefs.edit().putString(KEY_CODEC, codec).apply();
    }

    public String getOscMode() {
        return prefs.getString(KEY_OSC_MODE, OSC_AUTO);
    }

    public void setOscMode(String mode) {
        prefs.edit().putString(KEY_OSC_MODE, mode).apply();
    }

    public int getOscOpacity() {
        return Math.max(30, Math.min(100, prefs.getInt(KEY_OSC_OPACITY, 75)));
    }

    public void setOscOpacity(int opacity) {
        prefs.edit().putInt(KEY_OSC_OPACITY, Math.max(30, Math.min(100, opacity))).apply();
    }

    public boolean isVibrateOsc() {
        return prefs.getBoolean(KEY_VIBRATE_OSC, true);
    }

    public void setVibrateOsc(boolean vibrate) {
        prefs.edit().putBoolean(KEY_VIBRATE_OSC, vibrate).apply();
    }

    public boolean isPerfOverlay() {
        return prefs.getBoolean(KEY_PERF_OVERLAY, false);
    }

    public void setPerfOverlay(boolean enabled) {
        prefs.edit().putBoolean(KEY_PERF_OVERLAY, enabled).apply();
    }

    public static ResolvedStream resolveStreamParams(String qualityPreset, String codecPref,
                                                     boolean onUnmeteredWifi, JnApi.StreamSpec serverStream) {
        String res;
        String fps;
        int bitrate;

        if (QUALITY_1080P60.equals(qualityPreset)) {
            res = "1920x1080";
            fps = "60";
            bitrate = 20000;
        } else if (QUALITY_720P60.equals(qualityPreset)) {
            res = "1280x720";
            fps = "60";
            bitrate = 8000;
        } else if (QUALITY_720P30.equals(qualityPreset)) {
            res = "1280x720";
            fps = "30";
            bitrate = 4000;
        } else {
            // AUTO: 1080p60 no Wi-Fi/cabo (ou o que o servidor anunciar), 720p60 em 4G/5G medido.
            if (onUnmeteredWifi) {
                if (serverStream != null && serverStream.width >= 1280 && serverStream.height >= 720) {
                    res = serverStream.width + "x" + serverStream.height;
                    fps = String.valueOf(Math.max(30, Math.min(60, serverStream.fps)));
                    bitrate = Math.max(4000, Math.min(20000, serverStream.bitrate));
                } else {
                    res = "1920x1080";
                    fps = "60";
                    bitrate = 20000;
                }
            } else {
                res = "1280x720";
                fps = "60";
                bitrate = 8000;
            }
        }

        String videoFormat;
        if (CODEC_HEVC.equals(codecPref)) {
            videoFormat = "forceh265";
        } else if (CODEC_AUTO.equals(codecPref)) {
            videoFormat = "auto";
        } else {
            videoFormat = "neverh265";
        }

        return new ResolvedStream(res, fps, bitrate, videoFormat);
    }

    public static boolean resolveOscEnabled(String oscMode, boolean hasPhysicalGamepad) {
        if (OSC_ALWAYS.equals(oscMode)) return true;
        if (OSC_OFF.equals(oscMode)) return false;
        return !hasPhysicalGamepad;
    }

    public boolean isOnUnmeteredWifi() {
        ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network active = cm.getActiveNetwork();
            if (active == null) return true;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return true;
            boolean wifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            return wifiOrEth && !cm.isActiveNetworkMetered();
        }
        return !cm.isActiveNetworkMetered();
    }

    /**
     * Aplica qualidade, codec e controle virtual/fisico nas SharedPreferences
     * consumidas por com.limelight.Game / PreferenceConfiguration.
     */
    public void syncToMoonlightPrefs(JnApi.StreamSpec serverStream, boolean hasPhysicalGamepad) {
        ResolvedStream resolved = resolveStreamParams(
                getQualityPreset(),
                getVideoCodec(),
                isOnUnmeteredWifi(),
                serverStream
        );
        boolean showOsc = resolveOscEnabled(getOscMode(), hasPhysicalGamepad);

        SharedPreferences ml = PreferenceManager.getDefaultSharedPreferences(appContext);
        ml.edit()
                .putString("list_resolution", resolved.resolution)
                .putString("list_fps", resolved.fps)
                .putInt("seekbar_bitrate_kbps", resolved.bitrateKbps)
                .putString("video_format", resolved.videoFormatPref)
                .putString("list_audio_config", "2")
                .putString("frame_pacing", "latency")
                .putBoolean("checkbox_enable_sops", false)
                .putBoolean("checkbox_show_onscreen_controls", showOsc)
                .putInt("seekbar_osc_opacity", getOscOpacity())
                .putBoolean("checkbox_vibrate_osc", isVibrateOsc())
                .putBoolean("checkbox_enable_perf_overlay", isPerfOverlay())
                // Mantem o gamepad 1 persistente (evita perder controle ao reconectar Bluetooth).
                .putBoolean("checkbox_multi_controller", false)
                .putBoolean("checkbox_usb_driver", true)
                .putBoolean("checkbox_touchscreen_trackpad", true)
                .putBoolean("checkbox_enable_hdr", false)
                .commit();
    }
}
