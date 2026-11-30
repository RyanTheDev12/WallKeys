package com.wallkeys;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/** Sends Wake-on-LAN magic packets (6 x 0xFF followed by the MAC repeated 16 times). */
final class WakeOnLan {
    private WakeOnLan() {}

    static void send(String mac, String pcIp) throws Exception {
        String hex = mac.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() != 12) throw new IllegalArgumentException("bad MAC " + mac);
        byte[] m = new byte[6];
        for (int i = 0; i < 6; i++) m[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        byte[] pkt = new byte[6 + 16 * 6];
        for (int i = 0; i < 6; i++) pkt[i] = (byte) 0xFF;
        for (int i = 6; i < pkt.length; i += 6) System.arraycopy(m, 0, pkt, i, 6);

        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            String[] targets = {"255.255.255.255", subnetBroadcast(pcIp)};
            for (String t : targets) {
                if (t == null) continue;
                for (int port : new int[]{9, 7}) {
                    s.send(new DatagramPacket(pkt, pkt.length, InetAddress.getByName(t), port));
                }
            }
        }
    }

    private static String subnetBroadcast(String ip) {
        if (ip == null || !ip.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) return null;
        return ip.substring(0, ip.lastIndexOf('.') + 1) + "255";
    }
}
