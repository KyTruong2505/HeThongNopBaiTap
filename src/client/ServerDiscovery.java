package client;

import common.Protocol;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Gửi UDP broadcast trong mạng LAN để tìm các server nộp bài đang chạy. */
public final class ServerDiscovery {
    private ServerDiscovery() {}

    public record Found(String host, int port, String name, boolean tls) {
        @Override
        public String toString() {
            return name + "  (" + host + ":" + port + (tls ? ", TLS" : ", không mã hóa") + ")";
        }
    }

    public static List<Found> discover(int timeoutMs) throws IOException {
        Map<String, Found> found = new LinkedHashMap<>();
        byte[] req = Protocol.DISCOVERY_REQUEST.getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setBroadcast(true);
            for (InetAddress target : broadcastAddresses()) {
                try {
                    ds.send(new DatagramPacket(req, req.length, target, Protocol.DISCOVERY_PORT));
                } catch (IOException ignored) {
                    // một số card mạng không cho broadcast, bỏ qua
                }
            }
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[512];
            while (true) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                ds.setSoTimeout((int) left);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    ds.receive(p);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String[] parts = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).split("\\|", 4);
                if (parts.length >= 3 && Protocol.DISCOVERY_RESPONSE.equals(parts[0])) {
                    try {
                        String host = p.getAddress().getHostAddress();
                        int port = Integer.parseInt(parts[1]);
                        boolean tls = parts.length < 4 || !"0".equals(parts[3].strip());
                        found.putIfAbsent(host + ":" + port, new Found(host, port, parts[2], tls));
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        return List.copyOf(found.values());
    }

    private static Set<InetAddress> broadcastAddresses() throws IOException {
        Set<InetAddress> result = new LinkedHashSet<>();
        result.add(InetAddress.getByName("255.255.255.255"));
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp()) continue;
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (ia.getBroadcast() != null) result.add(ia.getBroadcast());
            }
            if (ni.isLoopback()) result.add(InetAddress.getLoopbackAddress()); // server chạy cùng máy
        }
        return result;
    }
}
