package cloud.joganuvem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Cliente HTTPS da API /api/v1/app/* do Joga Nuvem (mesmo contrato de desktop/Cloud.cs).
 * Autenticacao por Bearer token, timeouts de 15 s, limite de 2 MB e zero log de segredos.
 */
public final class JnApi {
    public static final String DEFAULT_SITE = "https://joganuvem.cloud";
    private static final String USER_AGENT = "JogaNuvemAndroid/1.0.3";
    private static final int MAX_BYTES = 2_000_000;
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern SAFE_HOST = Pattern.compile("^[A-Za-z0-9.-]{1,128}$");

    public static final class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        public boolean isManual() {
            return status == 409 && "manual".equals(getMessage());
        }

        public boolean isNoBalance() {
            return status == 402;
        }

        public boolean isMaintenance() {
            return status == 503;
        }
    }

    public static final class SessionExpiredException extends Exception {
        public SessionExpiredException() {
            super("Sua sessão expirou. Entre novamente.");
        }
    }

    public interface TokenCallback {
        String getToken();
        void saveToken(String token);
        void clearToken();
    }

    public static final class Pack {
        public final int hours;
        public final double price;
        public final double full;
        public final double save;
        public final int off;
        public final double perHour;
        public final String tag;

        public Pack(int hours, double price, double full, double save, int off, double perHour, String tag) {
            this.hours = hours;
            this.price = price;
            this.full = full;
            this.save = save;
            this.off = off;
            this.perHour = perHour;
            this.tag = tag;
        }

        public static Pack fromJson(JSONObject o) {
            return new Pack(
                    o.optInt("hours", 1),
                    o.optDouble("price", 0),
                    o.optDouble("full", 0),
                    o.optDouble("save", 0),
                    o.optInt("off", 0),
                    o.optDouble("per_hour", 0),
                    o.isNull("tag") ? "" : o.optString("tag", "")
            );
        }
    }

    public static final class MeState {
        public final int id;
        public final String email;
        public final int balance;
        public final boolean paused;
        public final boolean allowLive;
        public final boolean liveEnabled;
        public final double minPrice;
        public final List<Pack> packs;

        public MeState(int id, String email, int balance, boolean paused, boolean allowLive,
                       boolean liveEnabled, double minPrice, List<Pack> packs) {
            this.id = id;
            this.email = email;
            this.balance = balance;
            this.paused = paused;
            this.allowLive = allowLive;
            this.liveEnabled = liveEnabled;
            this.minPrice = minPrice;
            this.packs = packs;
        }

        public static MeState fromJson(JSONObject o) {
            List<Pack> list = new ArrayList<>();
            JSONArray arr = o.optJSONArray("packs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject p = arr.optJSONObject(i);
                    if (p != null) {
                        list.add(Pack.fromJson(p));
                    }
                }
            }
            return new MeState(
                    o.optInt("id", 0),
                    o.optString("email", ""),
                    Math.max(0, o.optInt("balance", 0)),
                    o.optBoolean("paused", false),
                    o.optBoolean("allow_live", false),
                    o.optBoolean("live_enabled", false),
                    o.optDouble("min_price", 0),
                    list
            );
        }
    }

    public static final class SessionState {
        public final Integer id;
        public final String state;
        public final boolean notify;
        public final int position;
        public final boolean maintenance;
        public final int seconds;

        public SessionState(Integer id, String state, boolean notify, int position, boolean maintenance, int seconds) {
            this.id = id;
            this.state = state;
            this.notify = notify;
            this.position = position;
            this.maintenance = maintenance;
            this.seconds = seconds;
        }

        public static SessionState fromJson(JSONObject o) {
            Integer id = (o.has("id") && !o.isNull("id")) ? o.optInt("id") : null;
            int sec = (o.has("seconds") && !o.isNull("seconds")) ? Math.max(0, o.optInt("seconds", 0)) : 0;
            return new SessionState(
                    id,
                    o.optString("state", "idle"),
                    o.optBoolean("notify", false),
                    Math.max(0, o.optInt("position", 0)),
                    o.optBoolean("maintenance", false),
                    sec
            );
        }
    }

    public static final class StreamSpec {
        public final int width;
        public final int height;
        public final int fps;
        public final int bitrate;
        public final String codec;

        public StreamSpec(int width, int height, int fps, int bitrate, String codec) {
            this.width = width;
            this.height = height;
            this.fps = fps;
            this.bitrate = bitrate;
            this.codec = codec;
        }

        public static StreamSpec fromJson(JSONObject o) {
            if (o == null) {
                return new StreamSpec(1920, 1080, 60, 20000, "H.264");
            }
            return new StreamSpec(
                    o.optInt("width", 1920),
                    o.optInt("height", 1080),
                    o.optInt("fps", 60),
                    o.optInt("bitrate", 20000),
                    o.optString("codec", "H.264")
            );
        }
    }

    public static final class PairReply {
        public final String state;
        public final String host;
        public final String app;
        public final String name;
        public final String serverCert;
        public final String detail;
        public final StreamSpec stream;

        public PairReply(String state, String host, String app, String name, String serverCert,
                         String detail, StreamSpec stream) {
            this.state = state;
            this.host = host;
            this.app = app;
            this.name = name;
            this.serverCert = serverCert;
            this.detail = detail;
            this.stream = stream;
        }

        public static PairReply fromJson(JSONObject o) {
            String host = o.isNull("host") ? null : o.optString("host", null);
            if (host != null && !isValidHost(host)) {
                host = null;
            }
            String cert = o.isNull("server_cert") ? null : o.optString("server_cert", null);
            JSONObject streamObj = o.optJSONObject("stream");
            return new PairReply(
                    o.optString("state", ""),
                    host,
                    o.optString("app", "GTA VI"),
                    o.optString("name", ""),
                    cert,
                    o.optString("detail", o.optString("error", "")),
                    streamObj != null ? StreamSpec.fromJson(streamObj) : null
            );
        }
    }

    public static final class CouponInfo {
        public final String code;
        public final int off;
        public final java.util.Map<Integer, Double> prices;

        public CouponInfo(String code, int off, java.util.Map<Integer, Double> prices) {
            this.code = code;
            this.off = off;
            this.prices = prices;
        }

        public double priceFor(int hours, double fallback) {
            Double v = prices.get(hours);
            return (v != null && v > 0) ? v : fallback;
        }

        public static CouponInfo fromJson(JSONObject o) {
            java.util.Map<Integer, Double> map = new java.util.HashMap<>();
            JSONObject p = o.optJSONObject("prices");
            if (p != null) {
                java.util.Iterator<String> keys = p.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    try {
                        map.put(Integer.parseInt(k), p.optDouble(k, 0));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return new CouponInfo(
                    o.optString("code", ""),
                    Math.max(0, o.optInt("off", 0)),
                    map
            );
        }
    }

    public static final class PixCharge {
        public final String id;
        public final String status;
        public final int hours;
        public final double amount;
        public final int expiresIn;
        public final String copyPaste;
        public final String qrPngBase64;
        public final String coupon;

        public PixCharge(String id, String status, int hours, double amount, int expiresIn,
                         String copyPaste, String qrPngBase64) {
            this(id, status, hours, amount, expiresIn, copyPaste, qrPngBase64, "");
        }

        public PixCharge(String id, String status, int hours, double amount, int expiresIn,
                         String copyPaste, String qrPngBase64, String coupon) {
            this.id = id;
            this.status = status;
            this.hours = hours;
            this.amount = amount;
            this.expiresIn = expiresIn;
            this.copyPaste = copyPaste;
            this.qrPngBase64 = qrPngBase64;
            this.coupon = coupon != null ? coupon : "";
        }

        public static PixCharge fromJson(JSONObject o) {
            return new PixCharge(
                    o.optString("id", ""),
                    o.optString("status", "pending"),
                    o.optInt("hours", 1),
                    o.optDouble("amount", 0),
                    Math.max(0, o.optInt("expires_in", 1800)),
                    o.optString("copy_paste", ""),
                    o.optString("qr_png_base64", ""),
                    o.isNull("coupon") ? "" : o.optString("coupon", "")
            );
        }
    }

    public static final class HistoryItem {
        public final long ts;
        public final String kind;
        public final int seconds;

        public HistoryItem(long ts, String kind, int seconds) {
            this.ts = ts;
            this.kind = kind;
            this.seconds = seconds;
        }

        public String description() {
            if ("purchase".equals(kind)) return "Compra por PIX";
            if ("play".equals(kind)) return "Tempo jogado";
            if ("refund".equals(kind)) return "Reembolso";
            if ("admin".equals(kind)) return "Ajuste do suporte";
            if ("referral".equals(kind)) return "Bônus de indicação";
            return "Movimento";
        }
    }

    public static final class AndroidRelease {
        public final String version;
        public final int versionCode;
        public final String apk;
        public final String size;
        public final String sha256;

        public AndroidRelease(String version, int versionCode, String apk, String size, String sha256) {
            this.version = version;
            this.versionCode = versionCode;
            this.apk = apk;
            this.size = size;
            this.sha256 = sha256;
        }

        public static AndroidRelease fromJson(JSONObject o) {
            if (o == null) return null;
            String ver = o.optString("version", "");
            String apk = o.optString("apk", "");
            int vc = o.optInt("version_code", 0);
            if (ver.isEmpty() || apk.isEmpty() || vc <= 0) return null;
            return new AndroidRelease(
                    ver,
                    vc,
                    apk,
                    o.optString("size", ""),
                    o.optString("sha256", "")
            );
        }
    }

    private final OkHttpClient client;
    private final String baseUrl;
    private final TokenCallback tokens;

    public JnApi(TokenCallback tokens) {
        this(DEFAULT_SITE, tokens, null);
    }

    public JnApi(String siteUrl, TokenCallback tokens, OkHttpClient customClient) {
        this.baseUrl = resolveSite(siteUrl);
        this.tokens = tokens;
        this.client = customClient != null ? customClient : new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public static String resolveSite(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_SITE;
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        HttpUrl parsed = HttpUrl.parse(trimmed);
        if (parsed == null) {
            return DEFAULT_SITE;
        }
        boolean https = "https".equalsIgnoreCase(parsed.scheme());
        boolean localHttp = "http".equalsIgnoreCase(parsed.scheme()) && "127.0.0.1".equals(parsed.host());
        if ((https || localHttp) && parsed.username().isEmpty() && parsed.password().isEmpty()) {
            return trimmed;
        }
        return DEFAULT_SITE;
    }

    public static boolean isValidHost(String host) {
        if (host == null || host.isEmpty() || host.startsWith("-")) {
            return false;
        }
        return SAFE_HOST.matcher(host).matches();
    }

    public boolean hasToken() {
        String t = tokens.getToken();
        return t != null && !t.isEmpty();
    }

    private String executeRaw(String method, String path, JSONObject body, boolean auth)
            throws ApiException, SessionExpiredException {
        Request.Builder rb = new Request.Builder()
                .url(baseUrl + path)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
        if (auth) {
            String tok = tokens.getToken();
            if (tok == null || tok.isEmpty()) {
                throw new SessionExpiredException();
            }
            rb.header("Authorization", "Bearer " + tok);
        }
        RequestBody reqBody = null;
        if (body != null) {
            reqBody = RequestBody.create(body.toString().getBytes(StandardCharsets.UTF_8), JSON_TYPE);
        } else if ("POST".equals(method)) {
            reqBody = RequestBody.create(new byte[0], null);
        }
        rb.method(method, reqBody);

        try (Response res = client.newCall(rb.build()).execute()) {
            byte[] bytes = readLimited(res.body());
            String text = new String(bytes, StandardCharsets.UTF_8);
            int code = res.code();
            if (res.isSuccessful()) {
                return text;
            }
            if (code == 401 && auth) {
                tokens.clearToken();
                throw new SessionExpiredException();
            }
            String detail = "";
            if (!text.isEmpty()) {
                try {
                    JSONObject obj = new JSONObject(text);
                    detail = obj.optString("detail", "");
                    if (detail.isEmpty() && code == 409) {
                        detail = obj.optString("state", "");
                    }
                } catch (JSONException ignored) {
                }
            }
            throw new ApiException(code, friendlyMessage(code, detail));
        } catch (ApiException | SessionExpiredException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(0, "Sem conexão com o servidor do Joga Nuvem. Confira a internet.");
        }
    }

    private static byte[] readLimited(ResponseBody body) throws IOException {
        if (body == null) return new byte[0];
        long cl = body.contentLength();
        if (cl > MAX_BYTES) {
            throw new IOException("Resposta muito grande");
        }
        try (InputStream is = body.byteStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (out.size() + n > MAX_BYTES) {
                    throw new IOException("Resposta muito grande");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    static String friendlyMessage(int code, String detail) {
        if (code == 409 && "manual".equals(detail)) return "manual";
        if (code == 429) return !detail.isEmpty() ? detail : "Muitas tentativas. Aguarde alguns minutos.";
        if (detail != null && !detail.isEmpty() && detail.length() <= 300) return detail;
        switch (code) {
            case 400:
            case 422:
                return "Confira os dados informados.";
            case 402:
                return "Você não tem horas. Compre horas para jogar.";
            case 404:
                return "Não encontrado.";
            case 409:
                return "Operação não disponível agora.";
            case 503:
                return "Serviço em manutenção. Tente mais tarde.";
            default:
                return "O servidor não conseguiu concluir. Tente de novo.";
        }
    }

    private JSONObject parseObj(String text) throws ApiException {
        try {
            return text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (JSONException e) {
            throw new ApiException(0, "Resposta inesperada do servidor.");
        }
    }

    // ---- Conta ----

    public void login(String email, String password) throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("email", email.trim());
            body.put("password", password);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        JSONObject res = parseObj(executeRaw("POST", "/api/v1/app/login", body, false));
        saveReceivedToken(res);
    }

    public void signup(String email, String password, boolean accept) throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("email", email.trim());
            body.put("password", password);
            body.put("accept", accept);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        JSONObject res = parseObj(executeRaw("POST", "/api/v1/app/signup", body, false));
        saveReceivedToken(res);
    }

    private void saveReceivedToken(JSONObject res) throws ApiException {
        String tok = res.optString("token", "");
        if (tok.isEmpty() || tok.length() > 512) {
            throw new ApiException(0, "Resposta inesperada do servidor.");
        }
        tokens.saveToken(tok);
    }

    public void logout() {
        try {
            if (hasToken()) {
                executeRaw("POST", "/api/v1/app/logout", null, true);
            }
        } catch (ApiException | SessionExpiredException ignored) {
        } finally {
            tokens.clearToken();
        }
    }

    public MeState me() throws ApiException, SessionExpiredException {
        return MeState.fromJson(parseObj(executeRaw("GET", "/api/v1/app/me", null, true)));
    }

    public boolean setAllowLive(boolean allow) throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("allow_live", allow);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        JSONObject res = parseObj(executeRaw("POST", "/api/v1/app/prefs", body, true));
        return res.optBoolean("allow_live", allow);
    }

    public List<HistoryItem> history() throws ApiException, SessionExpiredException {
        String raw = executeRaw("GET", "/api/v1/app/history", null, true);
        List<HistoryItem> items = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    items.add(new HistoryItem(
                            o.optLong("ts", 0),
                            o.optString("kind", ""),
                            o.optInt("seconds", 0)
                    ));
                }
            }
        } catch (JSONException e) {
            throw new ApiException(0, "Resposta inesperada do servidor.");
        }
        return items;
    }

    // ---- Fila e sessao ----

    public SessionState session() throws ApiException, SessionExpiredException {
        return SessionState.fromJson(parseObj(executeRaw("GET", "/api/v1/app/session", null, true)));
    }

    public SessionState join(boolean notify) throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("notify", notify);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        return SessionState.fromJson(parseObj(executeRaw("POST", "/api/v1/app/join", body, true)));
    }

    public SessionState setNotify(int tid, boolean on) throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("on", on);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        return SessionState.fromJson(parseObj(executeRaw("POST", "/api/v1/app/notify/" + tid, body, true)));
    }

    public SessionState accept(int tid) throws ApiException, SessionExpiredException {
        return SessionState.fromJson(parseObj(executeRaw("POST", "/api/v1/app/accept/" + tid, null, true)));
    }

    public SessionState stop(int tid) throws ApiException, SessionExpiredException {
        return SessionState.fromJson(parseObj(executeRaw("POST", "/api/v1/app/stop/" + tid, null, true)));
    }

    // ---- Pareamento automatico ----

    public PairReply pairRegister(int tid, String deviceName, String certPem)
            throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("device_name", deviceName);
            body.put("cert_pem", certPem);
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        return PairReply.fromJson(parseObj(executeRaw("POST", "/api/v1/app/pair/" + tid, body, true)));
    }

    public PairReply pairStatus(int tid) throws ApiException, SessionExpiredException {
        return PairReply.fromJson(parseObj(executeRaw("GET", "/api/v1/app/pair/" + tid, null, true)));
    }

    // ---- PIX e Cupons ----

    public CouponInfo checkCoupon(String rawCode)
            throws ApiException, SessionExpiredException {
        String code = rawCode == null ? "" : rawCode.trim();
        if (code.isEmpty()) {
            throw new ApiException(400, "Digite o código do cupom.");
        }
        String encoded;
        try {
            encoded = java.net.URLEncoder.encode(code, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            encoded = code;
        }
        return CouponInfo.fromJson(parseObj(executeRaw("GET", "/api/v1/app/coupon?code=" + encoded, null, true)));
    }

    public PixCharge createPix(int hours, String name, String cpf)
            throws ApiException, SessionExpiredException {
        return createPix(hours, name, cpf, null);
    }

    public PixCharge createPix(int hours, String name, String cpf, String coupon)
            throws ApiException, SessionExpiredException {
        JSONObject body = new JSONObject();
        try {
            body.put("hours", hours);
            body.put("name", name);
            body.put("cpf", cpf);
            if (coupon != null && !coupon.trim().isEmpty()) {
                body.put("coupon", coupon.trim());
            }
        } catch (JSONException e) {
            throw new ApiException(0, "Erro ao montar dados.");
        }
        return PixCharge.fromJson(parseObj(executeRaw("POST", "/api/v1/app/pix", body, true)));
    }

    public String pixStatus(String pixId) throws ApiException, SessionExpiredException {
        if (pixId == null || !SAFE_ID.matcher(pixId).matches()) {
            throw new ApiException(400, "Pagamento inválido.");
        }
        JSONObject o = parseObj(executeRaw("GET", "/api/v1/pix/" + pixId, null, true));
        return o.optString("status", "pending");
    }

    // ---- Atualizacao APK ----

    public AndroidRelease checkAndroidRelease() {
        try {
            String raw = executeRaw("GET", "/download/releases.android.json", null, false);
            return AndroidRelease.fromJson(new JSONObject(raw));
        } catch (Exception ignored) {
            return null;
        }
    }
}
