package org.telegram.messenger.shadservice.realtime;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shadservice.diag.ShadDiagnostics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * xA Sh — minimal, dependency-free RFC 6455 WebSocket client for the Shad
 * update sockets ({@code wss://shsocket*.iranlms.ir:80}).
 *
 * <p>Scope is deliberately small: text frames in/out, ping/pong, close, and
 * client-side masking. The opening handshake validates the server's
 * {@code Sec-WebSocket-Accept} value (SHA-1 of key + GUID) — verification is
 * never skipped. TLS is the platform default ({@link SSLSocketFactory}), so the
 * system trust store and hostname verification stay in force.</p>
 *
 * <p>This class performs no reconnection logic: {@link ShadRealtime} owns the
 * backoff policy so the behaviour stays observable in one place.</p>
 */
public final class ShadWebSocket {

    public interface Listener {
        void onOpen(@NonNull ShadWebSocket ws);

        void onText(@NonNull ShadWebSocket ws, @NonNull String text);

        void onClosed(@NonNull ShadWebSocket ws, @NonNull String reason);
    }

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int PING_IDLE_MS = 25_000;
    private static final int MAX_PAYLOAD = 4 * 1024 * 1024;
    private static final String ORIGIN = "https://web.shad.ir";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36";

    private final String url;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final Object writeLock = new Object();

    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile boolean open;
    private volatile boolean closed;
    private Thread thread;

    public ShadWebSocket(@NonNull String url, @NonNull Listener listener) {
        this.url = url;
        this.listener = listener;
    }

    @NonNull
    public String url() {
        return url;
    }

    public boolean isOpen() {
        return open && !closed;
    }

    /** Start connecting + reading on a daemon thread. Returns immediately. */
    public synchronized void connect() {
        if (thread != null) {
            return;
        }
        thread = new Thread(this::runLoop, "shad-ws");
        thread.setDaemon(true);
        thread.start();
    }

    public void close() {
        closed = true;
        open = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ loop

    private void runLoop() {
        String reason = "closed";
        try {
            Socket s = openSocket();
            socket = s;
            OutputStream os = s.getOutputStream();
            out = os;
            InputStream in = s.getInputStream();
            handshake(s, os, in);
            open = true;
            listener.onOpen(this);
            while (!closed) {
                Frame frame;
                try {
                    frame = readFrame(in);
                } catch (SocketTimeoutException idle) {
                    // Documented Shad keep-alive: a plain "{}" text message.
                    sendText("{}");
                    continue;
                }
                if (frame == null) {
                    reason = "server closed";
                    break;
                }
                switch (frame.opcode) {
                    case 0x1: // text
                        listener.onText(this, new String(frame.payload, StandardCharsets.UTF_8));
                        break;
                    case 0x8: // close
                        reason = "close frame";
                        writeFrame(0x8, new byte[0]);
                        closed = true;
                        break;
                    case 0x9: // ping
                        writeFrame(0xA, frame.payload);
                        break;
                    case 0xA: // pong
                    default:
                        break;
                }
            }
        } catch (Throwable t) {
            reason = t.getClass().getSimpleName() + (t.getMessage() != null ? ": " + t.getMessage() : "");
            ShadDiagnostics.log("ws", "url=" + url + " failure=" + t.getClass().getSimpleName());
        } finally {
            open = false;
            try {
                Socket s = socket;
                if (s != null) {
                    s.close();
                }
            } catch (Exception ignored) {
            }
            socket = null;
            out = null;
            if (!closed) {
                closed = true;
            }
            listener.onClosed(this, reason);
        }
    }

    @NonNull
    private Socket openSocket() throws IOException {
        String rest = url;
        boolean tls = true;
        if (rest.startsWith("wss://")) {
            rest = rest.substring(6);
            tls = true;
        } else if (rest.startsWith("ws://")) {
            rest = rest.substring(5);
            tls = false;
        } else if (rest.startsWith("https://")) {
            rest = rest.substring(8);
            tls = true;
        } else if (rest.startsWith("http://")) {
            rest = rest.substring(7);
            tls = false;
        }
        String path = "/";
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            path = rest.substring(slash);
            rest = rest.substring(0, slash);
        }
        String host = rest;
        int port = tls ? 443 : 80;
        int colon = rest.lastIndexOf(':');
        if (colon > 0) {
            host = rest.substring(0, colon);
            try {
                port = Integer.parseInt(rest.substring(colon + 1));
            } catch (NumberFormatException ignore) {
            }
        }
        if (tls && port == 80) {
            // Documented sockets are published as wss://host:80 — TLS on port 80
            // is unusual, so fall back to the plain ws scheme only when the
            // TLS handshake is impossible. Here we try TLS first, as published.
            port = 80;
        }
        this.requestPath = path;
        this.requestHost = host + (port == (tls ? 443 : 80) ? "" : ":" + port);

        if (!tls) {
            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(host, port), 15000);
            plain.setSoTimeout(PING_IDLE_MS);
            return plain;
        }
        SSLSocket ssl = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
        ssl.connect(new InetSocketAddress(host, port), 15000);
        ssl.setSoTimeout(PING_IDLE_MS);
        ssl.startHandshake();
        return ssl;
    }

    private volatile String requestPath = "/";
    private volatile String requestHost = "";

    private void handshake(@NonNull Socket s, @NonNull OutputStream os, @NonNull InputStream in)
            throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP);

        StringBuilder req = new StringBuilder();
        req.append("GET ").append(requestPath).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(requestHost).append("\r\n");
        req.append("Upgrade: websocket\r\n");
        req.append("Connection: Upgrade\r\n");
        req.append("Sec-WebSocket-Key: ").append(key).append("\r\n");
        req.append("Sec-WebSocket-Version: 13\r\n");
        req.append("Origin: ").append(ORIGIN).append("\r\n");
        req.append("User-Agent: ").append(USER_AGENT).append("\r\n");
        req.append("\r\n");
        os.write(req.toString().getBytes(StandardCharsets.UTF_8));
        os.flush();

        String head = readHeaders(in);
        if (head == null) {
            throw new IOException("empty handshake response");
        }
        String statusLine = head.substring(0, Math.max(0, head.indexOf('\r')));
        if (!statusLine.contains(" 101")) {
            throw new IOException("upgrade rejected: " + statusLine.trim());
        }
        Map<String, String> headers = parseHeaders(head);
        String accept = headers.get("sec-websocket-accept");
        String expected = expectedAccept(key);
        if (accept == null || !accept.trim().equalsIgnoreCase(expected)) {
            // Security: never accept an unverifiable handshake.
            throw new IOException("Sec-WebSocket-Accept mismatch");
        }
        ShadDiagnostics.log("ws", "url=" + url + " handshake=101");
    }

    @NonNull
    private static String expectedAccept(@NonNull String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    @Nullable
    private static String readHeaders(@NonNull InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int state = 0;
        while (bos.size() < 16384) {
            int b = in.read();
            if (b < 0) {
                return bos.size() > 0 ? bos.toString("ISO-8859-1") : null;
            }
            bos.write(b);
            if (state == 0 && b == '\r') {
                state = 1;
            } else if (state == 1 && b == '\n') {
                state = 2;
            } else if (state == 2 && b == '\r') {
                state = 3;
            } else if (state == 3 && b == '\n') {
                return bos.toString("ISO-8859-1");
            } else {
                state = 0;
            }
        }
        return null;
    }

    @NonNull
    private static Map<String, String> parseHeaders(@NonNull String head) {
        Map<String, String> map = new LinkedHashMap<>();
        String[] lines = head.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                String name = lines[i].substring(0, colon).trim().toLowerCase(Locale.US);
                String value = lines[i].substring(colon + 1).trim();
                map.put(name, value);
            }
        }
        return map;
    }

    // ---------------------------------------------------------------- framing

    private static final class Frame {
        final int opcode;
        final byte[] payload;

        Frame(int opcode, byte[] payload) {
            this.opcode = opcode;
            this.payload = payload;
        }
    }

    @Nullable
    private Frame readFrame(@NonNull InputStream in) throws IOException {
        int b0 = in.read();
        if (b0 < 0) {
            return null;
        }
        int b1 = in.read();
        if (b1 < 0) {
            return null;
        }
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
            len = ((long) in.read() << 8) | in.read();
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) {
                len = (len << 8) | in.read();
            }
        }
        if (len < 0 || len > MAX_PAYLOAD) {
            throw new IOException("frame too large: " + len);
        }
        byte[] mask = new byte[4];
        if (masked) {
            int read = 0;
            while (read < 4) {
                int r = in.read(mask, read, 4 - read);
                if (r < 0) {
                    throw new IOException("truncated mask");
                }
                read += r;
            }
        }
        byte[] payload = new byte[(int) len];
        int read = 0;
        while (read < payload.length) {
            int r = in.read(payload, read, payload.length - read);
            if (r < 0) {
                throw new IOException("truncated payload");
            }
            read += r;
        }
        if (masked) {
            for (int i = 0; i < payload.length; i++) {
                payload[i] ^= mask[i % 4];
            }
        }
        return new Frame(opcode, payload);
    }

    public boolean sendText(@NonNull String text) {
        return writeFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private boolean writeFrame(int opcode, @NonNull byte[] payload) {
        OutputStream os = out;
        if (os == null || !open) {
            return false;
        }
        synchronized (writeLock) {
            try {
                byte[] mask = new byte[4];
                random.nextBytes(mask);
                ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
                frame.write(0x80 | (opcode & 0x0F));
                if (payload.length < 126) {
                    frame.write(0x80 | payload.length);
                } else if (payload.length <= 0xFFFF) {
                    frame.write(0x80 | 126);
                    frame.write((payload.length >> 8) & 0xFF);
                    frame.write(payload.length & 0xFF);
                } else {
                    frame.write(0x80 | 127);
                    long len = payload.length;
                    for (int i = 7; i >= 0; i--) {
                        frame.write((int) ((len >> (8 * i)) & 0xFF));
                    }
                }
                frame.write(mask, 0, 4);
                byte[] outBytes = frame.toByteArray();
                os.write(outBytes);
                byte[] masked = new byte[payload.length];
                for (int i = 0; i < payload.length; i++) {
                    masked[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
                os.write(masked);
                os.flush();
                return true;
            } catch (Exception e) {
                ShadDiagnostics.log("ws", "url=" + url + " write-failed=" + e.getClass().getSimpleName());
                return false;
            }
        }
    }
}
