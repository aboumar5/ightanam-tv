import android.media.*;
import android.os.Looper;
import java.io.*;
import java.net.Socket;

/**
 * The TV half of the Naqi live filter, run with app_process as the adb shell user. It takes the TV's
 * media sound off the speaker, sends it to the PC (through "adb reverse"), and plays what comes back
 * on the alarm channel, which is not captured. Nothing is stored. When it exits, however it exits,
 * Android puts the sound back on the speaker.
 */
public class Helper {
    /** app_process has no package name; recording is checked against one (scrcpy fills it in the same way). */
    static void actAsShell() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        java.lang.reflect.Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        set(at, null, "sCurrentActivityThread", thread);
        android.app.Application app = new android.app.Application();
        java.lang.reflect.Method attach = android.content.ContextWrapper.class
                .getDeclaredMethod("attachBaseContext", android.content.Context.class);
        attach.setAccessible(true);
        attach.invoke(app, new android.content.ContextWrapper((android.content.Context) call(at, thread, "getSystemContext")) {
            public String getPackageName() { return "com.android.shell"; }
            public String getOpPackageName() { return "com.android.shell"; }
        });
        set(at, thread, "mInitialApplication", app);
    }

    static Object call(Class<?> type, Object on, String method) throws Exception {
        java.lang.reflect.Method m = type.getDeclaredMethod(method);
        m.setAccessible(true);
        return m.invoke(on);
    }

    static void set(Class<?> type, Object on, String field, Object value) throws Exception {
        java.lang.reflect.Field f = type.getDeclaredField(field);
        f.setAccessible(true);
        f.set(on, value);
    }

    static void sh(String cmd) throws Exception {
        Process p = Runtime.getRuntime().exec(cmd.split(" "));
        p.waitFor();
    }

    static final int RATE = 48000, FRAMES = 480, BYTES = FRAMES * 4;
    static volatile long sent, received;
    static final long[] sentAt = new long[1024];
    static final long[] heardAt = new long[1024];     // when the TV captured that block

    static AudioTrack track(int usage, int bytes) {
        AudioTrack.Builder b = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM);
        if (bytes > 0) b.setBufferSizeInBytes(bytes);
        return b.build();
    }

    static double rms(byte[] b, int n) {
        double sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (short) ((b[i] & 255) | (b[i + 1] << 8));
            sum += (double) v * v;
        }
        return Math.sqrt(sum / Math.max(1, n / 2));
    }

    /** The captured sound is quieter than what the app played; a known tone tells by how much. */
    static double gain(AudioRecord rec) throws Exception {
        AudioTrack t = track(AudioAttributes.USAGE_MEDIA, RATE * 4);
        byte[] tone = new byte[RATE * 4];                       // 1 s, 440 Hz
        for (int i = 0; i < RATE; i++) {
            short v = (short) (8000 * Math.sin(2 * Math.PI * 440 * i / RATE));
            tone[4 * i] = tone[4 * i + 2] = (byte) v;
            tone[4 * i + 1] = tone[4 * i + 3] = (byte) (v >> 8);
        }
        t.write(tone, 0, tone.length, AudioTrack.WRITE_NON_BLOCKING);
        t.play();
        byte[] b = new byte[BYTES];
        double best = 0;
        for (int i = 0; i < 150; i++) {
            int n = rec.read(b, 0, b.length);
            best = Math.max(best, rms(b, n));
        }
        t.release();
        return best < 1 ? 1 : (8000 / Math.sqrt(2)) / best;
    }

    /** Takes the TV's media sound off the speaker; releasing the recorder puts it back. */
    static AudioRecord openCapture() throws Exception {
        // Android 11: only a "foreground" caller may start recording (scrcpy does the same)
        sh("am start -W -n com.android.shell/com.android.shell.HeapDumpActivity");
        AudioRecord rec = null;
        for (int i = 1; i <= 10 && rec == null; i++) {
            Thread.sleep(100);
            AudioRecord r = new AudioRecord(8 /* REMOTE_SUBMIX */, RATE, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, RATE);
            r.startRecording();
            if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) rec = r;
            else r.release();
        }
        sh("am force-stop com.android.shell");
        return rec;
    }

    /** The calibration tone can only be measured when nothing else is playing. */
    static double measure(AudioRecord rec) throws Exception {
        boolean busy = (Boolean) Class.forName("android.media.AudioSystem")
                .getMethod("isStreamActive", int.class, int.class).invoke(null, AudioManager.STREAM_MUSIC, 0);
        double gain = busy ? 11.1 : gain(rec);       // 11.1: what this TV measured
        return gain < 2 || gain > 30 ? 11.1 : gain;
    }

    /** The TV's headphone button writes this: "pc" or "local". No file means off. */
    static final File FLAG = new File("/sdcard/Android/data/com.aboumarai.ightanam/files/naqi.on");

    /** False while the TV dozes. Its outputs stop then, and a filter still holding the sound would leave
     *  it silent afterwards. */
    static boolean awake() {
        try {
            Object binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "power");
            Object power = Class.forName("android.os.IPowerManager$Stub")
                    .getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            return (Boolean) Class.forName("android.os.IPowerManager").getMethod("isInteractive").invoke(power);
        } catch (Exception e) {
            return true;
        }
    }

    static boolean wantsTv() {
        try (BufferedReader r = new BufferedReader(new FileReader(FLAG))) {
            return "local".equals(r.readLine());
        } catch (IOException e) {
            return false;
        }
    }

    /** Waits on the TV for the button: filters while it says "local", and needs no PC to do it. */
    static void stayOnTv(Gtcrn filter) throws Exception {
        while (true) {
            Thread.sleep(1000);
            if (!wantsTv()) continue;
            if (!awake()) continue;
            Thread.sleep(3000);                      // let the PC filter, if it was on, let go first
            try {
                int speaker = mediaVolume();
                AudioRecord mic = openCapture();
                if (mic == null) { System.out.println("capture refused"); continue; }
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                try {
                    float gain = speaker > 0 ? undo(speaker) : (float) measure(mic);
                    System.out.println("local: speaker_volume=" + speaker + " gain=" + gain);
                    local(mic, filter, gain);
                } finally {
                    mic.release();
                }
            } catch (Exception e) {
                System.out.println("local: " + e);
            }
            System.out.flush();
        }
    }

    /** Speech comes out of the model much quieter than the app's own sound: raise it, and pull the
     *  gain down at once on a peak so that nothing clips. Returns the gain to carry on with. */
    static final float BOOST = 0.55f;                 // about -5 dB: the lowest remote step was too loud
    static final float CEILING = 0.65f;               // about -4 dB under full scale

    static float loud(float[] block, float level) {
        float peak = 0;
        for (float x : block) peak = Math.max(peak, Math.abs(x));
        float target = Math.min(BOOST, CEILING / Math.max(peak, 1e-6f));
        float next = target < level ? target : level + (target - level) * 0.03f;
        float from = Math.min(level, target);
        for (int i = 0; i < block.length; i++) block[i] *= from + (next - from) * i / block.length;
        return next;
    }

    /** The media volume in use now, or 0 if the TV will not say. Ask before the capture opens: then it is
     *  the speaker's, afterwards the captured sound's. */
    static int mediaVolume() {
        try {
            Object binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "audio");
            Object audio = Class.forName("android.media.IAudioService$Stub")
                    .getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            Class<?> service = Class.forName("android.media.IAudioService");
            // the curve below is a 100-step TV's; anywhere else the tone measures the level
            int steps = (Integer) service.getMethod("getStreamMaxVolume", int.class).invoke(audio, AudioManager.STREAM_MUSIC);
            if (steps != 100) return 0;
            return (Integer) service.getMethod("getStreamVolume", int.class).invoke(audio, AudioManager.STREAM_MUSIC);
        } catch (Exception e) {
            return 0;
        }
    }

    /** This TV's media volume curve in dB, from "dumpsys media.audio_policy": index, attenuation. */
    static final float[][] CURVE = {{1, -59}, {2, -56}, {3, -53}, {4, -50}, {12, -34}, {16, -30}, {27, -19},
            {33, -16}, {46, -9.5f}, {52, -8}, {68, -4}, {76, -3}, {92, -1}, {100, 0}};

    /** The amplifier stays at the speaker's volume while the remote moves the captured sound, so undoing
     *  the speaker's attenuation makes the filtered sound as loud as the remote says, whenever it started. */
    static float undo(int index) {
        int i = 1;
        while (i < CURVE.length - 1 && CURVE[i][0] < index) i++;
        float[] a = CURVE[i - 1], b = CURVE[i];
        float db = a[1] + (b[1] - a[1]) * (Math.max(1, Math.min(100, index)) - a[0]) / (b[0] - a[0]);
        return (float) Math.min(60, Math.pow(10, -db / 20));
    }

    /** Capture, filter and play, all on the TV. */
    static void local(AudioRecord mic, Gtcrn filter, float gain) throws Exception {
        AudioTrack out = track(AudioAttributes.USAGE_ALARM, Math.max(BYTES * 8,
                AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)));
        try {
            out.setBufferSizeInFrames(FRAMES * 5);
            out.play();
            byte[] b = new byte[BYTES];
            byte[] queue = new byte[BYTES * 32];              // captured and not yet filtered
            int queued = 0, dropped = 0;
            float[] block = new float[FRAMES];
            float level = 1;
            int stuck = 0, last = -1;
            double heardIn = 0, saidOut = 0;
            while (mic.read(b, 0, BYTES, AudioRecord.READ_NON_BLOCKING) > 0) { }
            long told = System.currentTimeMillis(), checked = told;
            while (true) {
                if (System.currentTimeMillis() - checked > 1000) {
                    checked = System.currentTimeMillis();
                    if (!wantsTv() || !awake()) return;
                    // a stopped output would leave the TV silent: give its sound back and start over
                    int now = out.getPlaybackHeadPosition();
                    stuck = out.getPlayState() == AudioTrack.PLAYSTATE_PLAYING && now != last ? 0 : stuck + 1;
                    last = now;
                    if (stuck >= 3) {
                        System.out.println("local: speaker stopped, starting over");
                        return;
                    }
                }
                while (queued < BYTES) {
                    int n = mic.read(queue, queued, BYTES - queued);
                    if (n <= 0) return;
                    queued += n;
                }
                // Whatever piled up in the recorder stays there for good, as delay. Take it all
                // out, and past 40 ms throw the oldest away.
                queued += Math.max(0, mic.read(queue, queued, queue.length - queued, AudioRecord.READ_NON_BLOCKING));
                if (queued > BYTES * 4) {
                    int skip = (queued - BYTES) / 4 * 4;
                    System.arraycopy(queue, skip, queue, 0, queued - skip);
                    queued -= skip;
                    dropped += skip / 4 * 1000 / RATE;
                }
                System.arraycopy(queue, 0, b, 0, BYTES);
                queued -= BYTES;
                System.arraycopy(queue, BYTES, queue, 0, queued);
                for (int i = 0; i < FRAMES; i++) {
                    int l = (short) ((b[4 * i] & 255) | (b[4 * i + 1] << 8));
                    int r = (short) ((b[4 * i + 2] & 255) | (b[4 * i + 3] << 8));
                    block[i] = (l + r) * gain / 65536f;
                }
                // a gain too big for what is playing is turned down for this block instead of clipping it
                float top = 1;
                for (float x : block) top = Math.max(top, Math.abs(x));
                if (top > 1) for (int i = 0; i < FRAMES; i++) block[i] /= top;
                for (float x : block) heardIn = Math.max(heardIn, Math.abs(x));
                filter.process(block);
                level = loud(block, level);
                for (float x : block) saidOut = Math.max(saidOut, Math.abs(x));
                for (int i = 0; i < FRAMES; i++) {
                    short v = (short) (Math.max(-1, Math.min(1, block[i])) * 32767);
                    b[4 * i] = b[4 * i + 2] = (byte) v;
                    b[4 * i + 1] = b[4 * i + 3] = (byte) (v >> 8);
                }
                out.write(b, 0, BYTES);
                if (System.currentTimeMillis() - told > 3000) {
                    told = System.currentTimeMillis();
                    System.out.println("local: model_ms_per_16ms="
                            + filter.busyNanos / Math.max(1, filter.hops) / 100000 / 10.0
                            + " underruns=" + out.getUnderrunCount()
                            + " waiting_ms=" + queued / 4 * 1000 / RATE + " dropped_ms=" + dropped
                            + " gain=" + Math.round(gain) + " in_peak=" + Math.round(heardIn * 1000)
                            + " out_peak=" + Math.round(saidOut * 1000));
                    heardIn = saidOut = 0;
                    System.out.flush();
                }
            }
        } finally {
            out.release();
        }
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        actAsShell();
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 3600;
        if (args.length > 1) stayOnTv(new Gtcrn(args[1]));   // second argument: the model; never returns
        AudioRecord rec = openCapture();
        if (rec == null) { System.out.println("capture refused"); System.exit(1); }
        double gain = measure(rec);
        System.out.println("gain=" + gain);
        Socket socket = new Socket("127.0.0.1", 7862);
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(5000);
        DataOutputStream up = new DataOutputStream(socket.getOutputStream());
        DataInputStream down = new DataInputStream(socket.getInputStream());
        up.writeFloat((float) gain);
        down.readByte();                                          // the model is loaded
        // a roomier buffer than the fast path's: that one saved 8 ms here and crackled under video
        AudioTrack out = track(AudioAttributes.USAGE_ALARM, Math.max(BYTES * 8,
                AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)));
        out.setBufferSizeInFrames(FRAMES * 4);
        out.play();

        AudioRecord mic = rec;
        Thread player = new Thread(() -> {
            byte[] b = new byte[BYTES];
            long counted = 0, through = 0, throughCount = 0, written = 0, told = System.currentTimeMillis(), trimmed = told, rtt = 0;
            int dry = 0;
            AudioTimestamp played = new AudioTimestamp();
            try {
                while (true) {
                    down.readFully(b);
                    rtt += System.nanoTime() - sentAt[(int) (received % sentAt.length)];
                    received++;
                    counted++;
                    long now = System.currentTimeMillis(), waiting = sent - received;
                    // a queue that built up once would stay for good: drop it, 10 ms at a time
                    if (waiting > 12 || (waiting > 4 && now - trimmed > 200)) {
                        trimmed = now;
                        continue;
                    }
                    if (out.getUnderrunCount() > dry) {
                        dry = out.getUnderrunCount();
                        out.setBufferSizeInFrames(out.getBufferSizeInFrames() + FRAMES / 2);
                    }
                    out.write(b, 0, b.length);
                    written += FRAMES;
                    long heard = heardAt[(int) ((received - 1) % heardAt.length)];
                    if (heard != 0 && out.getTimestamp(played)) {      // captured -> out of the speaker
                        through += played.nanoTime + (written - played.framePosition) * 1_000_000_000L / RATE - heard;
                        throughCount++;
                    }
                    if (System.currentTimeMillis() - told > 3000) {
                        told = System.currentTimeMillis();
                        long buffered = written - (out.getPlaybackHeadPosition() & 0xffffffffL);
                        System.out.println("delay_ms: queue=" + waiting * 10 + " round_trip=" + rtt / counted / 1000000
                                + " tv_path=" + through / Math.max(1, throughCount) / 1000000
                                + " speaker_buffer=" + buffered * 1000 / RATE + " underruns=" + out.getUnderrunCount());
                        System.out.flush();
                        rtt = 0;
                        counted = 0;
                        through = throughCount = 0;
                    }
                }
            } catch (IOException e) {
                System.out.println("pc gone: " + e.getMessage());
                System.exit(0);
            }
        });
        player.start();

        byte[] b = new byte[BYTES];
        while (mic.read(b, 0, BYTES, AudioRecord.READ_NON_BLOCKING) > 0) { }   // drop what queued while waiting
        long end = System.currentTimeMillis() + seconds * 1000L;
        AudioTimestamp stamp = new AudioTimestamp();
        // frames taken from the recorder so far, counted the way its timestamps count them
        long captured = mic.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                ? stamp.framePosition : 0;
        while (System.currentTimeMillis() < end) {
            int have = 0;
            while (have < BYTES) {
                int n = mic.read(b, have, BYTES - have);
                if (n <= 0) System.exit(1);
                have += n;
            }
            sentAt[(int) (sent % sentAt.length)] = System.nanoTime();
            captured += FRAMES;
            heardAt[(int) (sent % heardAt.length)] =
                    mic.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                            ? stamp.nanoTime + (captured - stamp.framePosition) * 1_000_000_000L / RATE : 0;
            up.write(b);
            sent++;
        }
        System.exit(0);
    }
}
