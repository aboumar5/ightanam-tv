package com.aboumarai.ightanam;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * Just enough of the adb protocol to run a shell command on this same TV (127.0.0.1:5555), which is how
 * the music filter is started without a computer. The TV asks its owner to allow this app's key once;
 * the key is kept in the app's private storage.
 */
final class Adb implements Closeable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;

    /** The TV has not allowed this app's key. */
    static final class NotAllowed extends IOException {}

    private final Socket socket = new Socket();
    private DataInputStream in;
    private OutputStream out;
    private int streams;

    private static final class Message {
        int command, arg0, arg1;
        byte[] data;
    }

    /** @param mayAsk show the TV's "allow debugging?" box when the key is not known yet, and wait for it */
    static Adb connect(Context c, boolean mayAsk) throws Exception {
        Adb adb = new Adb();
        try {
            adb.socket.connect(new InetSocketAddress("127.0.0.1", 5555), 3000);
            adb.socket.setSoTimeout(10_000);
            adb.in = new DataInputStream(adb.socket.getInputStream());
            adb.out = adb.socket.getOutputStream();
            adb.handshake(key(c), mayAsk);
            return adb;
        } catch (Exception e) {
            adb.close();
            throw e;
        }
    }

    private void handshake(KeyPair key, boolean mayAsk) throws Exception {
        send(CNXN, 0x01000000, 4096, "host::\0".getBytes(StandardCharsets.UTF_8));
        Message m = receive();
        if (m.command == AUTH) {
            send(AUTH, 2, 0, sign(key.getPrivate(), m.data));
            m = receive();
        }
        if (m.command == AUTH) {
            if (!mayAsk) throw new NotAllowed();
            send(AUTH, 3, 0, publicKey((RSAPublicKey) key.getPublic()));
            socket.setSoTimeout(60_000);                 // someone has to press OK with the remote
            try {
                m = receive();
            } catch (IOException e) {
                throw new NotAllowed();
            }
            socket.setSoTimeout(10_000);
        }
        if (m.command != CNXN) throw new IOException("adb refused the connection");
    }

    /** Runs a shell command and returns what it printed. */
    String shell(String command) throws IOException {
        int mine = ++streams;
        send(OPEN, mine, 0, ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        while (true) {
            Message m = receive();
            if (m.arg1 != mine) continue;                // left over from an earlier command
            if (m.command == WRTE) {
                said.write(m.data);
                send(OKAY, mine, m.arg0, new byte[0]);
            } else if (m.command == CLSE) {
                send(CLSE, mine, m.arg0, new byte[0]);
                return new String(said.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    private void send(int command, int arg0, int arg1, byte[] data) throws IOException {
        int sum = 0;
        for (byte b : data) sum += b & 255;
        ByteBuffer m = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        m.putInt(command).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~command).put(data);
        out.write(m.array());
        out.flush();
    }

    private Message receive() throws IOException {
        byte[] head = new byte[24];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        Message m = new Message();
        m.command = h.getInt();
        m.arg0 = h.getInt();
        m.arg1 = h.getInt();
        int length = h.getInt();
        if (length < 0 || length > 1 << 20) throw new IOException("bad adb message");
        m.data = new byte[length];
        in.readFully(m.data);
        return m;
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) { }
    }

    /** Both halves are saved: the public one cannot be rebuilt from Android's private key object. */
    private static KeyPair key(Context c) throws Exception {
        java.io.File secret = new java.io.File(c.getFilesDir(), "adb.key");
        java.io.File open = new java.io.File(c.getFilesDir(), "adb.pub");
        if (secret.exists() && open.exists()) {
            KeyFactory f = KeyFactory.getInstance("RSA");
            return new KeyPair(f.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(open.toPath()))),
                    f.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(secret.toPath()))));
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair pair = g.generateKeyPair();
        Files.write(secret.toPath(), pair.getPrivate().getEncoded());
        Files.write(open.toPath(), pair.getPublic().getEncoded());
        return pair;
    }

    /** adb signs the TV's 20-byte token as if it were already a SHA-1 digest. */
    private static byte[] sign(PrivateKey key, byte[] token) throws Exception {
        byte[] sha1 = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(key);
        s.update(sha1);
        s.update(token);
        return s.sign();
    }

    /** Android's own public key layout: word count, -1/n mod 2^32, n, R^2 mod n, exponent. */
    private static byte[] publicKey(RSAPublicKey key) {
        BigInteger n = key.getModulus();
        BigInteger word = BigInteger.ONE.shiftLeft(32);
        ByteBuffer b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64);
        b.putInt(n.mod(word).modInverse(word).negate().mod(word).intValue());
        words(b, n);
        words(b, BigInteger.ONE.shiftLeft(4096).mod(n));
        b.putInt(key.getPublicExponent().intValue());
        return (Base64.encodeToString(b.array(), Base64.NO_WRAP) + " ightanam@tv\0")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void words(ByteBuffer b, BigInteger value) {
        for (int i = 0; i < 64; i++) b.putInt(value.shiftRight(32 * i).intValue());
    }
}
