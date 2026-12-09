package server;

import common.HashUtil;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocketFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.List;

/**
 * Chuẩn bị TLS cho server. Lần chạy đầu tiên tự tạo cặp khóa RSA + chứng chỉ tự ký
 * (data/server.p12) bằng công cụ keytool có sẵn trong JDK.
 */
final class TlsSupport {
    private TlsSupport() {}

    record Result(SSLServerSocketFactory factory, String fingerprint) {}

    private static final String ALIAS = "nopbai";

    static Result load(Path keystoreFile, char[] password) throws IOException, GeneralSecurityException {
        if (!Files.exists(keystoreFile)) generate(keystoreFile, password);

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystoreFile)) {
            ks.load(in, password);
        }
        Certificate cert = ks.getCertificate(ALIAS);
        if (cert == null) throw new GeneralSecurityException("Không có chứng chỉ '" + ALIAS + "' trong " + keystoreFile);

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return new Result(ctx.getServerSocketFactory(), HashUtil.fingerprint(cert.getEncoded()));
    }

    private static void generate(Path keystoreFile, char[] password) throws IOException {
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", windows ? "keytool.exe" : "keytool");
        String pass = new String(password);
        List<String> cmd = List.of(keytool.toString(), "-genkeypair", "-alias", ALIAS,
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650", "-storetype", "PKCS12",
                "-keystore", keystoreFile.toString(), "-storepass", pass, "-keypass", pass,
                "-dname", "CN=NopBai Server, OU=Lap trinh mang, O=LAN");
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        try {
            if (p.waitFor() != 0) throw new IOException("keytool lỗi: " + output.strip());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Bị ngắt khi tạo chứng chỉ");
        }
        Log.info("Đã tạo chứng chỉ TLS mới: " + keystoreFile);
    }
}
