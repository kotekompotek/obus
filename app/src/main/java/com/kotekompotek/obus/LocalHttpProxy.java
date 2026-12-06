package com.kotekompotek.obus;

import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class LocalHttpProxy {
    private final int port;
    private final DebugLogger logger;
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private static final String TARGET_HOST = "eta.api.2gis.ru";
    private static final int TARGET_PORT = 443;
    private static final String ONAY_PROXY = "127.0.0.1";
    private static final int ONAY_PORT = 8903;

    public LocalHttpProxy(int port, DebugLogger logger) {
        this.port = port;
        this.logger = logger;
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;
        logger.log("HTTP proxy started on port " + port);
        new Thread(this::acceptLoop, "proxy-accept").start();
    }

    public void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        executor.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                executor.submit(() -> handleClient(client));
            } catch (IOException e) {
                if (running) logger.logError("Proxy accept error", e);
            }
        }
    }

    private void handleClient(Socket client) {
        try {
            client.setSoTimeout(30000);
            BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), "ISO-8859-1"));
            String requestLine = reader.readLine();
            if (requestLine == null) { client.close(); return; }

            if (requestLine.toUpperCase().startsWith("CONNECT")) {
                handleConnect(client, requestLine, reader);
            } else {
                handleHttp(client, requestLine, reader);
            }
        } catch (Exception e) {
            logger.logError("Proxy client error", e);
        } finally {
            try { client.close(); } catch (Exception ignored) {}
        }
    }

    private void handleConnect(Socket client, String requestLine, BufferedReader reader) throws Exception {
        String host;
        int port;
        String[] parts = requestLine.split(" ")[1].split(":");
        host = parts[0];
        port = parts.length > 1 ? Integer.parseInt(parts[1]) : 443;

        while (true) {
            String header = reader.readLine();
            if (header == null || header.isEmpty()) break;
        }

        logger.log("CONNECT " + host + ":" + port);

        if (TARGET_HOST.equals(host)) {
            handleInterceptedConnect(client, host);
        } else {
            tunnel(client, host, port);
        }
    }

    private void handleInterceptedConnect(Socket client, String host) throws Exception {
        OutputStream clientOut = client.getOutputStream();

        byte[] resp = "HTTP/1.1 200 Connection Established\r\n\r\n".getBytes();
        clientOut.write(resp);
        clientOut.flush();

        logger.log("Sending 200 to client, starting SSL handshake for " + host);

        SSLContext sslContext = CertManager.getInstance().createSSLContext(host);
        SSLSocketFactory ssf = sslContext.getSocketFactory();

        SSLSocket sslSocket = (SSLSocket) ssf.createSocket(
            client, client.getInetAddress().getHostAddress(), client.getPort(), true);

        sslSocket.setEnabledProtocols(new String[]{"TLSv1.2", "TLSv1.3"});
        sslSocket.setUseClientMode(false);

        sslSocket.startHandshake();
        logger.log("SSL handshake completed for " + host);

        try {
            processInterceptedRequest(sslSocket, host);
        } finally {
            try { sslSocket.close(); } catch (Exception ignored) {}
        }
    }

    private void processInterceptedRequest(SSLSocket sslSocket, String host) throws Exception {
        BufferedReader sslReader = new BufferedReader(
            new InputStreamReader(sslSocket.getInputStream(), "ISO-8859-1"));
        OutputStream sslOut = sslSocket.getOutputStream();

        String requestLine = sslReader.readLine();
        if (requestLine == null) return;

        String[] reqParts = requestLine.split(" ");
        String method = reqParts[0];
        String path = reqParts[1];

        int contentLength = 0;
        String contentType = "";
        while (true) {
            String header = sslReader.readLine();
            if (header == null || header.isEmpty()) break;
            if (header.toLowerCase().startsWith("content-length:")) {
                contentLength = Integer.parseInt(header.split(":")[1].trim());
            }
            if (header.toLowerCase().startsWith("content-type:")) {
                contentType = header.split(":", 2)[1].trim();
            }
        }

        byte[] body = null;
        if (contentLength > 0) {
            body = new byte[contentLength];
            int totalRead = 0;
            InputStream is = sslSocket.getInputStream();
            while (totalRead < contentLength) {
                int n = is.read(body, totalRead, contentLength - totalRead);
                if (n < 0) break;
                totalRead += n;
            }
        }

        String bodyStr = body != null ? new String(body, "ISO-8859-1") : "";
        logger.log("HTTPS " + method + " " + host + path +
            (body != null ? " (" + body.length + " bytes)" : ""));

        if (path.contains("/v2/points/")) {
            handleOnayRequest(sslSocket, method, path, contentType, body);
        } else {
            forwardToReal(sslSocket, host, method, path, contentType, body);
        }
    }

    private void handleOnayRequest(SSLSocket client, String method, String path,
                                    String contentType, byte[] body) throws Exception {
        logger.log("-> OBus: " + path);

        Socket onaySocket = new Socket();
        onaySocket.connect(new InetSocketAddress(ONAY_PROXY, ONAY_PORT), 5000);
        onaySocket.setSoTimeout(10000);

        OutputStream out = onaySocket.getOutputStream();
        InputStream in = onaySocket.getInputStream();

        StringBuilder req = new StringBuilder();
        req.append(method).append(" ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(TARGET_HOST).append("\r\n");
        if (contentType != null && !contentType.isEmpty()) {
            req.append("Content-Type: ").append(contentType).append("\r\n");
        }
        if (body != null && body.length > 0) {
            req.append("Content-Length: ").append(body.length).append("\r\n");
        }
        req.append("Connection: close\r\n");
        req.append("\r\n");

        out.write(req.toString().getBytes("ISO-8859-1"));
        if (body != null && body.length > 0) {
            out.write(body);
        }
        out.flush();

        ByteArrayOutputStream responseBytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int totalRead = 0;
        try {
            while (true) {
                int n = in.read(buf);
                if (n < 0) break;
                responseBytes.write(buf, 0, n);
                totalRead += n;
                if (totalRead > 1024 * 1024) break;
            }
        } catch (SocketTimeoutException ignored) {}

        byte[] response = responseBytes.toByteArray();
        logger.log("OBus response: " + response.length + " bytes");

        OutputStream clientOut = client.getOutputStream();
        clientOut.write(("HTTP/1.1 200 OK\r\n").getBytes());
        clientOut.write(("Content-Type: application/x-protobuf\r\n").getBytes());
        clientOut.write(("Content-Length: " + response.length + "\r\n").getBytes());
        clientOut.write(("Connection: close\r\n").getBytes());
        clientOut.write(("\r\n").getBytes());
        clientOut.write(response);
        clientOut.flush();

        try { onaySocket.close(); } catch (Exception ignored) {}
    }

    private void forwardToReal(SSLSocket client, String host, String method, String path,
                                String contentType, byte[] body) throws Exception {
        Socket realSocket = new Socket();
        realSocket.connect(new InetSocketAddress(host, TARGET_PORT), 10000);
        realSocket.setSoTimeout(10000);

        OutputStream realOut = realSocket.getOutputStream();

        StringBuilder req = new StringBuilder();
        req.append(method).append(" ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host).append("\r\n");
        if (contentType != null && !contentType.isEmpty()) {
            req.append("Content-Type: ").append(contentType).append("\r\n");
        }
        if (body != null && body.length > 0) {
            req.append("Content-Length: ").append(body.length).append("\r\n");
        }
        req.append("Connection: close\r\n");
        req.append("\r\n");

        realOut.write(req.toString().getBytes("ISO-8859-1"));
        if (body != null && body.length > 0) {
            realOut.write(body);
        }
        realOut.flush();

        InputStream realIn = realSocket.getInputStream();
        OutputStream clientOut = client.getOutputStream();

        byte[] buf = new byte[8192];
        int n;
        while ((n = realIn.read(buf)) >= 0) {
            clientOut.write(buf, 0, n);
        }
        clientOut.flush();

        try { realSocket.close(); } catch (Exception ignored) {}
    }

    private void tunnel(Socket client, String host, int port) throws Exception {
        Socket realSocket = new Socket();
        realSocket.connect(new InetSocketAddress(host, port), 10000);

        client.getOutputStream().write(
            "HTTP/1.1 200 Connection Established\r\n\r\n".getBytes());
        client.getOutputStream().flush();

        final Socket a = client, b = realSocket;
        Thread t1 = new Thread(() -> relay(a, b));
        Thread t2 = new Thread(() -> relay(b, a));
        t1.start();
        t2.start();
        t1.join();
        t2.join();

        try { realSocket.close(); } catch (Exception ignored) {}
    }

    private void relay(Socket from, Socket to) {
        try {
            byte[] buf = new byte[8192];
            int n;
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (Exception ignored) {}
        try { to.shutdownOutput(); } catch (Exception ignored) {}
    }

    private void handleHttp(Socket client, String requestLine, BufferedReader reader) throws Exception {
        while (true) {
            String header = reader.readLine();
            if (header == null || header.isEmpty()) break;
        }
        client.getOutputStream().write(
            "HTTP/1.1 404 Not Found\r\n\r\n".getBytes());
    }
}
