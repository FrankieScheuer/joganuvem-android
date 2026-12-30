package cloud.joganuvem;

import com.limelight.nvstream.http.NvApp;

import org.junit.Before;
import org.junit.Test;

import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/**
 * Testes unitarios JVM (sem emulador) do cliente API, presets de stream/controle,
 * formatadores e utilitarios de pareamento do Joga Nuvem Android.
 */
public class JnCoreTests {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final AtomicReference<String> storedToken = new AtomicReference<>(null);
    private final AtomicInteger pairPolls = new AtomicInteger(0);
    private JnApi api;

    private final JnApi.TokenCallback memTokens = new JnApi.TokenCallback() {
        @Override public String getToken() { return storedToken.get(); }
        @Override public void saveToken(String token) { storedToken.set(token); }
        @Override public void clearToken() { storedToken.set(null); }
    };

    private static Response jsonResponse(Request req, int code, String body) {
        return new Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(code >= 200 && code < 300 ? "OK" : "ERR")
                .body(ResponseBody.create(body, JSON))
                .build();
    }

    @Before
    public void setUp() {
        storedToken.set(null);
        pairPolls.set(0);
        OkHttpClient mockClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    String path = req.url().encodedPath();
                    String method = req.method();
                    String auth = req.header("Authorization");

                    if ("/api/v1/app/login".equals(path)) {
                        return jsonResponse(req, 200,
                                "{\"token\":\"tok_abc_123\",\"email\":\"u@t.com\",\"is_admin\":false,\"expires_in\":86400}");
                    }
                    if ("/api/v1/app/me".equals(path)) {
                        if (!"Bearer tok_abc_123".equals(auth)) {
                            return jsonResponse(req, 401, "{\"detail\":\"Sessão inválida.\"}");
                        }
                        return jsonResponse(req, 200,
                                "{\"id\":7,\"email\":\"u@t.com\",\"balance\":5400,\"paused\":false,"
                                + "\"allow_live\":true,\"live_enabled\":false,\"min_price\":12.9,"
                                + "\"packs\":[{\"hours\":1,\"price\":12.9,\"full\":14.9,\"save\":2.0,\"off\":13,\"per_hour\":12.9,\"tag\":\"\"},"
                                + "{\"hours\":3,\"price\":29.9,\"full\":44.7,\"save\":14.8,\"off\":33,\"per_hour\":9.97,\"tag\":\"Mais escolhido\"}]}");
                    }
                    if ("/api/v1/app/session".equals(path)) {
                        return jsonResponse(req, 200,
                                "{\"id\":42,\"state\":\"offered\",\"notify\":true,\"position\":1,\"maintenance\":false,\"seconds\":580}");
                    }
                    if ("/api/v1/app/join".equals(path)) {
                        return jsonResponse(req, 200,
                                "{\"id\":42,\"state\":\"waiting\",\"notify\":false,\"position\":2,\"maintenance\":false,\"seconds\":0}");
                    }
                    if ("/api/v1/app/pair/42".equals(path)) {
                        if ("POST".equals(method)) {
                            return jsonResponse(req, 202,
                                    "{\"state\":\"pending\",\"host\":\"152.67.54.174\",\"app\":\"GTA VI\",\"name\":\"jn-u7-t42\","
                                    + "\"stream\":{\"width\":1920,\"height\":1080,\"fps\":60,\"bitrate\":20000,\"codec\":\"H.264\"}}");
                        }
                        if (pairPolls.incrementAndGet() == 1) {
                            return jsonResponse(req, 200, "{\"state\":\"pending\",\"host\":\"152.67.54.174\"}");
                        }
                        return jsonResponse(req, 200,
                                "{\"state\":\"paired\",\"host\":\"152.67.54.174\","
                                + "\"server_cert\":\"-----BEGIN CERTIFICATE-----\\nTEST\\n-----END CERTIFICATE-----\\n\","
                                + "\"stream\":{\"width\":1920,\"height\":1080,\"fps\":60,\"bitrate\":20000,\"codec\":\"H.264\"}}");
                    }
                    if ("/api/v1/app/pair/99".equals(path)) {
                        return jsonResponse(req, 409, "{\"detail\":\"manual\"}");
                    }
                    if ("/api/v1/app/coupon".equals(path)) {
                        String code = req.url().queryParameter("code");
                        if ("PROMO20".equalsIgnoreCase(code)) {
                            return jsonResponse(req, 200,
                                    "{\"code\":\"PROMO20\",\"off\":20,\"prices\":{\"1\":10.32,\"3\":23.92}}");
                        }
                        return jsonResponse(req, 404, "{\"detail\":\"Cupom inválido ou expirado.\"}");
                    }
                    if ("/api/v1/app/pix".equals(path)) {
                        return jsonResponse(req, 200,
                                "{\"id\":\"ax-123\",\"status\":\"pending\",\"hours\":3,\"amount\":23.92,\"coupon\":\"PROMO20\","
                                + "\"expires_in\":1800,\"copy_paste\":\"000201PIX\",\"qr_png_base64\":\"iVBORw0K\"}");
                    }
                    if ("/api/v1/pix/ax-123".equals(path)) {
                        return jsonResponse(req, 200, "{\"status\":\"paid\"}");
                    }
                    if ("/api/v1/app/history".equals(path)) {
                        return jsonResponse(req, 200,
                                "[{\"ts\":1798500000,\"kind\":\"purchase\",\"seconds\":10800},"
                                + "{\"ts\":1798503600,\"kind\":\"play\",\"seconds\":-1800},"
                                + "{\"ts\":1798507200,\"kind\":\"refund\",\"seconds\":1800}]");
                    }
                    if ("/download/releases.android.json".equals(path)) {
                        return jsonResponse(req, 200,
                                "{\"version\":\"1.0.1\",\"version_code\":10001,\"apk\":\"JogaNuvem-1.0.1.apk\",\"size\":\"18 MB\",\"sha256\":\"ABCD\"}");
                    }
                    return jsonResponse(req, 404, "{\"detail\":\"not found\"}");
                })
                .build();
        api = new JnApi("https://joganuvem.cloud", memTokens, mockClient);
    }

    @Test
    public void testSiteAndHostValidation() {
        assertEquals("https://joganuvem.cloud", JnApi.resolveSite(null));
        assertEquals("https://joganuvem.cloud", JnApi.resolveSite("http://evil.com"));
        assertEquals("https://joganuvem.cloud", JnApi.resolveSite("https://user:pass@joganuvem.cloud"));
        assertEquals("http://127.0.0.1:8000", JnApi.resolveSite("http://127.0.0.1:8000/"));
        assertEquals("https://joganuvem.cloud", JnApi.resolveSite("https://joganuvem.cloud/"));

        assertTrue(JnApi.isValidHost("152.67.54.174"));
        assertTrue(JnApi.isValidHost("gpu.joganuvem.cloud"));
        assertFalse(JnApi.isValidHost("-evil"));
        assertFalse(JnApi.isValidHost("152.67.54.174; rm -rf /"));
    }

    @Test
    public void testFullApiFlow() throws Exception {
        api.login("u@t.com", "secret1234");
        assertEquals("tok_abc_123", storedToken.get());

        JnApi.MeState me = api.me();
        assertEquals(7, me.id);
        assertEquals(5400, me.balance);
        assertEquals(2, me.packs.size());
        assertEquals("Mais escolhido", me.packs.get(1).tag);

        JnApi.SessionState joined = api.join(false);
        assertEquals("waiting", joined.state);
        assertEquals(2, joined.position);

        JnApi.SessionState offered = api.session();
        assertEquals("offered", offered.state);
        assertTrue(offered.notify);
        assertEquals(580, offered.seconds);

        JnApi.PairReply reg = api.pairRegister(42, "jn-u7-t42", "-----BEGIN CERTIFICATE-----\nCLI\n-----END CERTIFICATE-----\n");
        assertEquals("pending", reg.state);
        assertEquals("152.67.54.174", reg.host);

        assertEquals("pending", api.pairStatus(42).state);
        JnApi.PairReply paired = api.pairStatus(42);
        assertEquals("paired", paired.state);
        assertNotNull(JnStreamLauncher.normalizePem(paired.serverCert));

        try {
            api.pairRegister(99, "jn-u7-t99", "cert");
            fail("expected manual 409");
        } catch (JnApi.ApiException e) {
            assertTrue(e.isManual());
        }

        JnApi.CouponInfo coupon = api.checkCoupon("PROMO20");
        assertEquals("PROMO20", coupon.code);
        assertEquals(20, coupon.off);
        assertEquals(23.92, coupon.priceFor(3, 29.9), 0.001);

        JnApi.PixCharge pix = api.createPix(3, "Maria Silva", "52998224725", "PROMO20");
        assertEquals("ax-123", pix.id);
        assertEquals("PROMO20", pix.coupon);
        assertEquals("000201PIX", pix.copyPaste);
        assertEquals("paid", api.pixStatus("ax-123"));

        List<JnApi.HistoryItem> hist = api.history();
        assertEquals(3, hist.size());
        assertEquals("Compra por PIX", hist.get(0).description());
        assertEquals(-1800, hist.get(1).seconds);
        assertEquals("Reembolso", hist.get(2).description());

        JnApi.AndroidRelease rel = api.checkAndroidRelease();
        assertNotNull(rel);
        assertEquals("1.0.1", rel.version);
        assertEquals(10001, rel.versionCode);
    }

    @Test
    public void test401ClearsToken() {
        storedToken.set("bad_token");
        try {
            api.me();
            fail("expected SessionExpiredException");
        } catch (JnApi.SessionExpiredException e) {
            assertNull(storedToken.get());
        } catch (Exception e) {
            fail("unexpected exception: " + e);
        }
    }

    @Test
    public void testStreamAndControllerPresets() {
        JnApi.StreamSpec srv = new JnApi.StreamSpec(1920, 1080, 60, 20000, "H.264");
        JnPrefs.ResolvedStream wifiAuto = JnPrefs.resolveStreamParams(JnPrefs.QUALITY_AUTO, JnPrefs.CODEC_H264, true, srv);
        assertEquals("1920x1080", wifiAuto.resolution);
        assertEquals("60", wifiAuto.fps);
        assertEquals(20000, wifiAuto.bitrateKbps);
        assertEquals("neverh265", wifiAuto.videoFormatPref);

        JnPrefs.ResolvedStream cellAuto = JnPrefs.resolveStreamParams(JnPrefs.QUALITY_AUTO, JnPrefs.CODEC_HEVC, false, srv);
        assertEquals("1280x720", cellAuto.resolution);
        assertEquals(8000, cellAuto.bitrateKbps);
        assertEquals("forceh265", cellAuto.videoFormatPref);

        assertTrue(JnPrefs.resolveOscEnabled(JnPrefs.OSC_AUTO, false));
        assertFalse(JnPrefs.resolveOscEnabled(JnPrefs.OSC_AUTO, true));
        assertTrue(JnPrefs.resolveOscEnabled(JnPrefs.OSC_ALWAYS, true));
        assertFalse(JnPrefs.resolveOscEnabled(JnPrefs.OSC_OFF, false));
    }

    @Test
    public void testHelpersAndFormatters() {
        assertEquals("jn-u12-t34", JnStreamLauncher.buildDeviceName(12, 34));
        assertNull(JnStreamLauncher.normalizePem("not-a-cert"));
        assertNotNull(JnStreamLauncher.normalizePem("-----BEGIN CERTIFICATE-----\\nABC\\n-----END CERTIFICATE-----"));

        LinkedList<NvApp> apps = new LinkedList<>();
        apps.add(new NvApp("Desktop", 1, false));
        apps.add(new NvApp("GTA VI", 42, false));
        assertEquals(42, JnStreamLauncher.findTargetApp(apps, "GTA VI").getAppId());

        assertEquals("Sem horas", JnFormat.balanceText(0));
        assertEquals("1h 30min", JnFormat.balanceText(5400));
        assertEquals("+3 horas", JnFormat.signedDuration(10800));
        assertEquals("09:40", JnFormat.countdownText(580));
        assertTrue(JnFormat.isValidCpf("529.982.247-25"));
        assertFalse(JnFormat.isValidCpf("111.111.111-11"));
        assertFalse(JnFormat.isValidCpf("529.982.247-00"));
    }

    @Test
    public void testLaunchOverlayStageMapping() {
        JnLaunchOverlay.StageInfo init = JnLaunchOverlay.StageInfo.fromMoonlightStage(null);
        assertEquals(0, init.stepIndex);
        assertTrue(init.label.contains("RTX 5080"));

        JnLaunchOverlay.StageInfo rtsp = JnLaunchOverlay.StageInfo.fromMoonlightStage("RTSP handshake");
        assertEquals(0, rtsp.stepIndex);
        assertTrue(rtsp.progress > init.progress);

        JnLaunchOverlay.StageInfo video = JnLaunchOverlay.StageInfo.fromMoonlightStage("video stream establishment");
        assertEquals(1, video.stepIndex);
        assertTrue(video.label.contains("vídeo"));

        JnLaunchOverlay.StageInfo audio = JnLaunchOverlay.StageInfo.fromMoonlightStage("audio stream");
        assertEquals(2, audio.stepIndex);

        JnLaunchOverlay.StageInfo input = JnLaunchOverlay.StageInfo.fromMoonlightStage("input stream");
        assertEquals(3, input.stepIndex);
        assertTrue(input.progress >= 90);
    }
}
