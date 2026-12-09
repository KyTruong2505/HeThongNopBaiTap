package server;

import common.Protocol;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

/**
 * Trả lời gói UDP broadcast của client để client tự tìm thấy server trong mạng LAN
 * mà sinh viên không cần gõ địa chỉ IP.
 */
final class DiscoveryResponder implements Runnable {
    private final int tcpPort;
    private final boolean tls;
    private final String serverName;

    DiscoveryResponder(int tcpPort, boolean tls) {
        this.tcpPort = tcpPort;
        this.tls = tls;
        String name;
        try {
            name = InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            name = "server";
        }
        this.serverName = name.replace("|", "_");
    }

    @Override
    public void run() {
        try (DatagramSocket ds = new DatagramSocket(Protocol.DISCOVERY_PORT)) {
            byte[] buf = new byte[256];
            byte[] reply = (Protocol.DISCOVERY_RESPONSE + "|" + tcpPort + "|" + serverName + "|" + (tls ? "1" : "0"))
                    .getBytes(StandardCharsets.UTF_8);
            while (!Thread.currentThread().isInterrupted()) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                ds.receive(p);
                String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).strip();
                if (Protocol.DISCOVERY_REQUEST.equals(msg)) {
                    ds.send(new DatagramPacket(reply, reply.length, p.getAddress(), p.getPort()));
                }
            }
        } catch (IOException e) {
            Log.warn("Không mở được cổng UDP " + Protocol.DISCOVERY_PORT
                    + " cho chức năng tìm server (" + e.getMessage() + "). Client vẫn kết nối được bằng IP.");
        }
    }
}
