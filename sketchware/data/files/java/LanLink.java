package com.my.dial;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Collections;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * One phone to another over the same Wi-Fi. The first shows an address and a code; the second types them. Both
 * directions are encrypted with a key made from the code (AES-GCM), so nothing is readable on the network and a
 * wrong code gets nothing. One exchange, then the port closes. Plain Java, so it can be tested off the phone.
 */
final class LanLink {
    private LanLink() { }

    private static final int MAGIC = 0x4449414C;      // "DIAL"
    private static final int MAX = 48 * 1024 * 1024;
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O, 1/I

    static final int FIRST_PORT = 47821;

    /** What the showing side does with the other's data: merge it, keep it, and hand back the result. */
    interface Exchange { String apply(String theirs) throws Exception; }

    static String newCode() {
        SecureRandom r = new SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 8; i++) s.append(LETTERS.charAt(r.nextInt(LETTERS.length())));
        return s.toString();
    }

    static String cleanCode(String typed) {
        return typed == null ? "" : typed.toUpperCase(java.util.Locale.US).replaceAll("[^A-Z0-9]", "");
    }

    /** This phone's address on the local network, or null. */
    static String address() {
        String fallback = null;
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof java.net.Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String name = n.getName();
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) return a.getHostAddress();
                    if (!name.startsWith("rmnet") && !name.startsWith("tun")) fallback = a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    static ServerSocket open() throws Exception {
        for (int p = FIRST_PORT; p < FIRST_PORT + 8; p++) {
            try {
                return new ServerSocket(p);
            } catch (java.io.IOException busy) {
                // try the next one
            }
        }
        return new ServerSocket(0);
    }

    /** Waits for the other phone. Ends after one good exchange, five wrong codes, the time limit, or close(). */
    static void serve(ServerSocket server, String code, int timeoutMs, Exchange exchange) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        int wrong = 0;
        try {
            while (true) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) throw new java.net.SocketTimeoutException("time is up");
                server.setSoTimeout((int) left);
                Socket s = server.accept();
                String theirs;
                SecretKey key;
                DataOutputStream out;
                try {
                    s.setSoTimeout(30000);
                    byte[] salt = new byte[16];
                    new SecureRandom().nextBytes(salt);
                    out = new DataOutputStream(s.getOutputStream());
                    out.writeInt(MAGIC);
                    out.write(salt);
                    out.flush();
                    key = key(code, salt);
                    theirs = read(new DataInputStream(s.getInputStream()), key, "up");
                } catch (javax.crypto.AEADBadTagException bad) {
                    s.close();
                    if (++wrong >= 5) throw new Exception("too many wrong codes");
                    continue;
                } catch (java.io.IOException dropped) {
                    s.close();
                    continue;
                }
                try {
                    write(out, key, "down", exchange.apply(theirs));
                } finally {
                    s.close();
                }
                return;
            }
        } finally {
            server.close();
        }
    }

    /** The typing side: sends [mine] and gets the merged result back. */
    static String connect(String host, int port, String code, String mine) throws Exception {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), 8000);
            s.setSoTimeout(60000);
            DataInputStream in = new DataInputStream(s.getInputStream());
            if (in.readInt() != MAGIC) throw new Exception("not Dial");
            byte[] salt = new byte[16];
            in.readFully(salt);
            SecretKey key = key(code, salt);
            write(new DataOutputStream(s.getOutputStream()), key, "up", mine);
            try {
                return read(in, key, "down");
            } catch (java.io.EOFException closed) {
                throw new javax.crypto.AEADBadTagException("wrong code");
            }
        } finally {
            s.close();
        }
    }

    private static SecretKey key(String code, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), salt, 60000, 256);
        return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded(), "AES");
    }

    private static void write(DataOutputStream out, SecretKey key, String way, String text) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        c.updateAAD(way.getBytes("UTF-8"));
        byte[] data = c.doFinal(text.getBytes("UTF-8"));
        out.write(iv);
        out.writeInt(data.length);
        out.write(data);
        out.flush();
    }

    private static String read(DataInputStream in, SecretKey key, String way) throws Exception {
        byte[] iv = new byte[12];
        in.readFully(iv);
        int n = in.readInt();
        if (n < 16 || n > MAX) throw new java.io.IOException("bad size");
        byte[] data = new byte[n];
        in.readFully(data);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        c.updateAAD(way.getBytes("UTF-8"));
        return new String(c.doFinal(data), "UTF-8");
    }
}
