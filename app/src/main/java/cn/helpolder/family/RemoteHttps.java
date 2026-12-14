package cn.helpolder.family;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.security.auth.x500.X500Principal;

final class RemoteHttps implements AutoCloseable {
    interface Handler {
        Reply handle(String method, String path, String authorization, String client, String args, String host);
    }

    static final class Reply {
        final int status;
        final String type, metadata;
        final byte[] body;

        Reply(int status, String type, byte[] body, String metadata) {
            this.status = status;
            this.type = type;
            this.body = body;
            this.metadata = metadata;
        }

        static Reply text(int status, String body) {
            return new Reply(status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8), "");
        }
    }

    private final String alias = "remote_" + UUID.randomUUID();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4));
    private final java.util.Set<SSLSocket> connections = new java.util.HashSet<>();
    private final Handler handler;
    private KeyStore store;
    private SSLServerSocket server;
    private boolean closed;
    final String fingerprint;
    final String authority;

    RemoteHttps(InetAddress address, Handler handler) throws Exception {
        this.handler = handler;
        try {
            store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new java.security.spec.ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(new X500Principal("CN=" + address.getHostAddress())).build());
            generator.generateKeyPair();
            Certificate cert = store.getCertificate(alias);
            fingerprint = hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
            java.security.PrivateKey key = (java.security.PrivateKey) store.getKey(alias, null);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(new javax.net.ssl.KeyManager[]{new SessionKeyManager(key, (java.security.cert.X509Certificate) cert)}, null, null);
            server = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
            server.setEnabledProtocols(Arrays.stream(server.getSupportedProtocols())
                    .filter(protocol -> protocol.equals("TLSv1.2") || protocol.equals("TLSv1.3")).toArray(String[]::new));
            server.bind(new InetSocketAddress(address, 0), 8);
            authority = address.getHostAddress() + ":" + server.getLocalPort();
        } catch (Exception error) {
            close();
            throw error;
        }
    }

    void listen(Runnable onFailure) {
        new Thread(() -> accept(onFailure), "family-https").start();
    }

    private void accept(Runnable onFailure) {
        try {
            while (true) {
                SSLSocket client = (SSLSocket) server.accept();
                synchronized (this) {
                    if (closed) { client.close(); return; }
                    connections.add(client);
                    try { workers.execute(() -> serve(client)); }
                    catch (java.util.concurrent.RejectedExecutionException busy) {
                        connections.remove(client);
                        client.close();
                    }
                }
            }
        } catch (IOException | RuntimeException stopped) {
            synchronized (this) { if (closed) return; }
            onFailure.run();
            close();
        }
    }

    private void serve(SSLSocket socket) {
        try (SSLSocket client = socket) {
            client.setSoTimeout(2500);
            client.startHandshake();
            BufferedInputStream input = new BufferedInputStream(client.getInputStream());
            String[] request = line(input).split(" ");
            if (request.length != 3 || !request[2].equals("HTTP/1.1")) return;
            String auth = "", id = "", args = "", origin = "", host = "";
            for (int i = 0; ; i++) {
                if (i >= 32) return;
                String header = line(input);
                if (header.isEmpty()) break;
                int colon = header.indexOf(':');
                if (colon < 1) return;
                String value = header.substring(colon + 1).trim();
                switch (header.substring(0, colon).toLowerCase(Locale.ROOT)) {
                    case "authorization": auth = value; break;
                    case "x-family-client": id = value; break;
                    case "x-family-gesture": args = value; break;
                    case "origin": origin = value; break;
                    case "host": host = value; break;
                    case "content-length": if (!value.equals("0")) return; break;
                    case "transfer-encoding": return;
                    default: break;
                }
            }
            if (!authority.equals(host) || (!origin.isEmpty() && !origin.equals("https://" + authority))) return;
            Reply reply = handler.handle(request[0], request[1], auth, id, args, client.getInetAddress().getHostAddress());
            OutputStream out = client.getOutputStream();
            String headers = "HTTP/1.1 " + reply.status + " Result\r\nConnection: close\r\nContent-Type: " + reply.type
                    + "\r\nContent-Length: " + reply.body.length + "\r\nCache-Control: no-store\r\n"
                    + "X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n"
                    + "Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; img-src blob:; connect-src 'self'; frame-ancestors 'none'\r\n"
                    + reply.metadata + "\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            out.write(reply.body);
            out.flush();
        } catch (javax.net.ssl.SSLHandshakeException failed) {
            android.util.Log.w("FamilyRemoteTls", "TLS handshake failed", failed);
        } catch (IOException ignored) {
            // A disconnected client or malformed HTTP request is local to that connection.
        } finally {
            synchronized (this) { connections.remove(socket); }
        }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        long until = android.os.SystemClock.elapsedRealtime() + 3000;
        for (int i = 0; i < 2048 && android.os.SystemClock.elapsedRealtime() < until; i++) {
            int ch = input.read();
            if (ch == '\r') {
                if (input.read() != '\n') break;
                return line.toString("US-ASCII");
            }
            if (ch < 32 || ch > 126) break;
            line.write(ch);
        }
        throw new IOException("Invalid request line");
    }

    static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] output = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            output[i * 2] = digits[(bytes[i] & 255) >>> 4];
            output[i * 2 + 1] = digits[bytes[i] & 15];
        }
        return new String(output);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (server != null) try { server.close(); } catch (IOException ignored) { }
        for (SSLSocket socket : connections) try { socket.close(); } catch (IOException ignored) { }
        connections.clear();
        workers.shutdownNow();
        if (store != null) try { store.deleteEntry(alias); } catch (java.security.KeyStoreException ignored) { }
    }

    private static final class SessionKeyManager extends javax.net.ssl.X509ExtendedKeyManager {
        private final java.security.PrivateKey privateKey;
        private final java.security.cert.X509Certificate certificate;
        SessionKeyManager(java.security.PrivateKey key, java.security.cert.X509Certificate cert) { privateKey = key; certificate = cert; }
        @Override public String[] getClientAliases(String key, java.security.Principal[] issuers) { return null; }
        @Override public String chooseClientAlias(String[] keys, java.security.Principal[] issuers, java.net.Socket socket) { return null; }
        @Override public String[] getServerAliases(String key, java.security.Principal[] issuers) { return "EC".equals(key) ? new String[]{"session"} : null; }
        @Override public String chooseServerAlias(String key, java.security.Principal[] issuers, java.net.Socket socket) { return "EC".equals(key) ? "session" : null; }
        @Override public java.security.cert.X509Certificate[] getCertificateChain(String key) { return "session".equals(key) ? new java.security.cert.X509Certificate[]{certificate} : null; }
        @Override public java.security.PrivateKey getPrivateKey(String key) { return "session".equals(key) ? privateKey : null; }
    }
}
