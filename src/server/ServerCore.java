package server;

import javax.net.ServerSocketFactory;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Mở cổng TCP (thường hoặc TLS), nhận kết nối và giao mỗi client cho một luồng trong thread pool. */
final class ServerCore {
    private static final int MAX_CLIENTS = 100;

    final ServerContext ctx;
    private ServerSocket serverSocket;
    private ExecutorService pool;

    ServerCore(ServerContext ctx) {
        this.ctx = ctx;
    }

    void start(ServerSocketFactory factory) throws IOException {
        serverSocket = factory.createServerSocket(ctx.port, 50); // lắng nghe trên mọi card mạng
        pool = Executors.newFixedThreadPool(MAX_CLIENTS);

        Thread discovery = new Thread(new DiscoveryResponder(ctx.port, ctx.tls), "discovery");
        discovery.setDaemon(true);
        discovery.start();

        Thread acceptThread = new Thread(() -> {
            while (!serverSocket.isClosed()) {
                try {
                    Socket s = serverSocket.accept();
                    s.setTcpNoDelay(true);
                    pool.execute(new ClientHandler(s, ctx));
                } catch (SocketException e) {
                    break; // server đã đóng
                } catch (IOException e) {
                    Log.warn("Lỗi chấp nhận kết nối: " + e.getMessage());
                }
            }
        }, "accept");
        acceptThread.start();
    }

    void stop() {
        Log.info("Đang tắt server...");
        try {
            serverSocket.close();
        } catch (IOException ignored) { }
        pool.shutdownNow();
    }

    static List<String> lanAddresses() {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address) result.add(addr.getHostAddress() + " (" + ni.getDisplayName() + ")");
                }
            }
        } catch (SocketException ignored) { }
        if (result.isEmpty()) result.add("127.0.0.1 (chỉ máy này)");
        return result;
    }
}
