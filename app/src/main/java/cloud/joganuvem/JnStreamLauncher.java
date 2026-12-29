package cloud.joganuvem;

import android.content.Context;
import android.content.Intent;

import com.limelight.Game;
import com.limelight.LimeLog;
import com.limelight.binding.PlatformBinding;
import com.limelight.binding.input.ControllerHandler;
import com.limelight.computers.IdentityManager;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.LimelightCryptoProvider;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.LinkedList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executa o pareamento automatico por certificado com a API do Joga Nuvem,
 * confirma o acesso TLS mutuo no Sunshine via NvHTTP e monta o Intent para
 * abrir com.limelight.Game diretamente em "GTA VI".
 */
public final class JnStreamLauncher {
    public static final int DEFAULT_HTTP_PORT = 47989;
    public static final int DEFAULT_HTTPS_PORT = 47984;
    private static final long PAIR_TIMEOUT_MS = 90_000L;
    private static final long PAIR_POLL_MS = 2_000L;

    public interface ProgressListener {
        void onProgress(String message);
    }

    public static final class PairException extends Exception {
        public final boolean manual;

        public PairException(String message) {
            this(message, false);
        }

        public PairException(String message, boolean manual) {
            super(message);
            this.manual = manual;
        }
    }

    private JnStreamLauncher() {}

    public static String buildDeviceName(int userId, int ticketId) {
        if (userId > 0) {
            return "jn-u" + userId + "-t" + ticketId;
        }
        return "jn-a0-t" + ticketId;
    }

    public static String normalizePem(String raw) {
        if (raw == null) return null;
        String clean = raw.replace("\r\n", "\n").replace("\\n", "\n").trim();
        if (clean.startsWith("-----BEGIN CERTIFICATE-----")
                && clean.endsWith("-----END CERTIFICATE-----")
                && clean.length() <= 20000) {
            return clean + "\n";
        }
        return null;
    }

    public static X509Certificate parseCertificate(String pem) throws CertificateException {
        String normalized = normalizePem(pem);
        if (normalized == null) {
            throw new CertificateException("Certificado PEM inválido");
        }
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(
                new ByteArrayInputStream(normalized.getBytes(StandardCharsets.UTF_8)));
    }

    public static NvApp findTargetApp(LinkedList<NvApp> apps, String preferredName) {
        if (apps == null || apps.isEmpty()) return null;
        if (preferredName != null && !preferredName.isEmpty()) {
            for (NvApp app : apps) {
                if (preferredName.equalsIgnoreCase(app.getAppName())) {
                    return app;
                }
            }
        }
        for (NvApp app : apps) {
            if (app.getAppName() != null && app.getAppName().toLowerCase().contains("gta")) {
                return app;
            }
        }
        return apps.getFirst();
    }

    public static boolean hasPhysicalGamepad(Context context) {
        try {
            return ControllerHandler.getAttachedControllerMask(context) != 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static Intent authorizeAndPrepare(
            Context context,
            JnApi api,
            JnPrefs prefs,
            int userId,
            int ticketId,
            ProgressListener progress,
            AtomicBoolean cancelled
    ) throws PairException, JnApi.SessionExpiredException, JnApi.ApiException {
        notifyProgress(progress, "Gerando identidade segura do celular…");
        LimelightCryptoProvider crypto = PlatformBinding.getCryptoProvider(context);
        byte[] certBytes = crypto.getPemEncodedClientCertificate();
        String clientCertPem = certBytes != null ? normalizePem(new String(certBytes, StandardCharsets.UTF_8)) : null;
        if (clientCertPem == null) {
            throw new PairException("Não foi possível criar o certificado deste aparelho.");
        }

        String deviceName = buildDeviceName(userId, ticketId);
        String host = prefs.getLastHost();
        String appName = "GTA VI";
        JnApi.StreamSpec streamSpec = null;

        notifyProgress(progress, "Autorizando este celular na GPU…");
        try {
            JnApi.PairReply reg = api.pairRegister(ticketId, deviceName, clientCertPem);
            if (reg.host != null) {
                host = reg.host;
                prefs.setLastHost(host);
            }
            if (reg.app != null && !reg.app.isEmpty()) {
                appName = reg.app;
            }
            if (reg.stream != null) {
                streamSpec = reg.stream;
            }
        } catch (JnApi.ApiException e) {
            if (e.isManual()) {
                throw new PairException("O pareamento automático está desligado no servidor. Fale com o suporte.", true);
            }
            throw e;
        }

        String serverCertPem = null;
        long startedAt = System.currentTimeMillis();
        int netErrors = 0;

        while (!cancelled.get()) {
            try {
                JnApi.PairReply st = api.pairStatus(ticketId);
                netErrors = 0;
                if (st.host != null) {
                    host = st.host;
                    prefs.setLastHost(host);
                }
                if (st.stream != null) {
                    streamSpec = st.stream;
                }
                if ("paired".equals(st.state)) {
                    serverCertPem = normalizePem(st.serverCert);
                    break;
                }
                if ("manual".equals(st.state)) {
                    throw new PairException("O pareamento automático está desligado no servidor.", true);
                }
                if ("error".equals(st.state)) {
                    String msg = (st.detail != null && !st.detail.isEmpty() && st.detail.length() <= 300)
                            ? st.detail
                            : "O servidor recusou a autorização deste celular.";
                    throw new PairException(msg);
                }
            } catch (JnApi.ApiException e) {
                if (e.isManual()) {
                    throw new PairException("O pareamento automático está desligado no servidor.", true);
                }
                if (++netErrors >= 4) {
                    throw e;
                }
            }

            if (System.currentTimeMillis() - startedAt >= PAIR_TIMEOUT_MS) {
                throw new PairException("O servidor demorou para autorizar este celular. Tente de novo.");
            }
            sleepInterruptible(PAIR_POLL_MS, cancelled);
        }

        if (cancelled.get()) {
            throw new PairException("Conexão cancelada.");
        }
        if (serverCertPem == null) {
            throw new PairException("A GPU não enviou o certificado de segurança. Tente novamente.");
        }

        X509Certificate serverCert;
        try {
            serverCert = parseCertificate(serverCertPem);
        } catch (CertificateException e) {
            throw new PairException("Certificado da GPU inválido. Tente novamente.");
        }

        notifyProgress(progress, "Sincronizando com a GPU…");
        String uniqueId = new IdentityManager(context).getUniqueId();
        ComputerDetails details = null;
        NvApp targetApp = null;
        Exception lastErr = null;

        // O Sunshine reinicia logo apos gravar o certificado; tenta ate 5 vezes com folga.
        for (int attempt = 0; attempt < 5 && !cancelled.get(); attempt++) {
            try {
                NvHTTP http = new NvHTTP(
                        new ComputerDetails.AddressTuple(host, DEFAULT_HTTP_PORT),
                        DEFAULT_HTTPS_PORT,
                        uniqueId,
                        serverCert,
                        crypto,
                        false
                );
                String serverInfo = http.getServerInfo(true);
                details = http.getComputerDetails(serverInfo);
                if (details.pairState != PairingManager.PairState.PAIRED) {
                    lastErr = new PairException("GPU ainda não reconheceu o pareamento.");
                    sleepInterruptible(2000, cancelled);
                    continue;
                }
                LinkedList<NvApp> apps = http.getAppList();
                targetApp = findTargetApp(apps, appName);
                if (targetApp != null) {
                    break;
                }
                lastErr = new PairException("Aplicativo GTA VI não encontrado na GPU.");
            } catch (Exception e) {
                lastErr = e;
                LimeLog.warning("JnStreamLauncher attempt " + (attempt + 1) + " failed: " + e.getMessage());
            }
            sleepInterruptible(2000, cancelled);
        }

        if (cancelled.get()) {
            throw new PairException("Conexão cancelada.");
        }
        if (details == null || targetApp == null) {
            String detail = lastErr != null && lastErr.getMessage() != null ? " (" + lastErr.getMessage() + ")" : "";
            throw new PairException("Não foi possível conectar à GPU" + detail + ". Tente de novo em instantes.");
        }

        boolean physicalPad = hasPhysicalGamepad(context);
        prefs.syncToMoonlightPrefs(streamSpec, physicalPad);

        Intent intent = new Intent(context, Game.class);
        intent.putExtra(Game.EXTRA_HOST, host);
        intent.putExtra(Game.EXTRA_PORT, DEFAULT_HTTP_PORT);
        intent.putExtra(Game.EXTRA_HTTPS_PORT, details.httpsPort > 0 ? details.httpsPort : DEFAULT_HTTPS_PORT);
        intent.putExtra(Game.EXTRA_APP_NAME, targetApp.getAppName());
        intent.putExtra(Game.EXTRA_APP_ID, targetApp.getAppId());
        intent.putExtra(Game.EXTRA_APP_HDR, targetApp.isHdrSupported());
        intent.putExtra(Game.EXTRA_UNIQUEID, uniqueId);
        intent.putExtra(Game.EXTRA_PC_UUID, details.uuid != null ? details.uuid : "joganuvem-gpu");
        intent.putExtra(Game.EXTRA_PC_NAME, "Joga Nuvem");
        intent.putExtra(Game.EXTRA_PREFER_HTTPS, false);
        try {
            intent.putExtra(Game.EXTRA_SERVER_CERT, serverCert.getEncoded());
        } catch (CertificateException e) {
            throw new PairException("Erro ao codificar certificado da GPU.");
        }

        notifyProgress(progress, "Abrindo " + targetApp.getAppName() + "…");
        return intent;
    }

    private static void notifyProgress(ProgressListener listener, String msg) {
        if (listener != null) {
            listener.onProgress(msg);
        }
    }

    private static void sleepInterruptible(long ms, AtomicBoolean cancelled) {
        long end = System.currentTimeMillis() + ms;
        while (!cancelled.get() && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(200, Math.max(10, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
