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
    static android.content.Context context;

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
        context = app;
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
    static double inLevel, outLevel;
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
        boolean old = android.os.Build.VERSION.SDK_INT == 30;
        if (old) sh("am start -W -n com.android.shell/com.android.shell.HeapDumpActivity");
        AudioRecord rec = null;
        for (int i = 1; i <= 10 && rec == null; i++) {
            Thread.sleep(100);
            AudioRecord r = new AudioRecord(8 /* REMOTE_SUBMIX */, RATE, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, RATE);
            r.startRecording();
            if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) rec = r;
            else r.release();
        }
        if (old) sh("am force-stop com.android.shell");
        return rec;
    }

    /** The calibration tone can only be measured when nothing else is playing. */
    static double measure(AudioRecord rec) throws Exception {
        boolean busy = (Boolean) Class.forName("android.media.AudioSystem")
                .getMethod("isStreamActive", int.class, int.class).invoke(null, AudioManager.STREAM_MUSIC, 0);
        double gain = busy ? 1 : gain(rec);
        System.out.println("measured gain=" + gain + " busy=" + busy);
        return gain < 0.5 || gain > 30 ? 1 : gain;
    }

    /** The app writes this: "local" is always on, "auto" is on inside the listed apps. No file means off. */
    static final File FLAG = new File("/sdcard/Android/data/com.aboumarai.naqi/files/naqi.on");
    static final String[] APPS = {"com.google.android.youtube", "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill", "com.instagram.android"};
    static volatile boolean wanted;
    static volatile long watched, worked;                 // last sign of life of each loop

    /* What the app shows comes from here, never from the saved choice: "filtering" is only said once the
     * speaker has really moved on with filtered sound. The app reads it through Shizuku (Starter.STATUS). */
    static final File STATUS = new File("/data/local/tmp/naqi-status");
    static final int UNTOUCHED = 2, RESTORED = 1, NOT_RESTORED = 0, RAISED = -1;
    static volatile String stage = "idle";                // idle, opening, filtering
    static volatile boolean failed;                       // the last try to take the sound did not work
    static volatile long played;                          // when filtered sound last left for the speaker
    static volatile int alarm = UNTOUCHED, alarmWas = -1;

    /** A thread of its own, so that writing the file never holds up the sound. */
    static void tell() {
        Thread t = new Thread(() -> {
            File next = new File(STATUS + ".new");
            while (true) {
                try {
                    long now = android.os.SystemClock.elapsedRealtime();
                    try (FileWriter w = new FileWriter(next)) {
                        w.write(now + " " + stage + " " + (failed ? 1 : 0) + " " + (played == 0 ? -1 : now - played)
                                + " " + alarm + " " + alarmWas);
                    }
                    next.renameTo(STATUS);
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                } catch (IOException e) {
                    say("status: " + e);
                    android.os.SystemClock.sleep(1000);
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    static void say(String what) {
        System.out.println(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + what);
        System.out.flush();
    }

    /** A loop that stops moving ends the process; the shell loop that started it brings it back. */
    static void guard() {
        watched = worked = android.os.SystemClock.uptimeMillis();
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    return;
                }
                long now = android.os.SystemClock.uptimeMillis();
                if (now - watched > 15000 || now - worked > 15000) {
                    say("stuck: watch " + (now - watched) + " ms, sound " + (now - worked) + " ms, wanted=" + wanted);
                    System.exit(3);
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** A thread of its own: asking who is on screen is too slow for the sound loop. */
    static void watch() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    String mode = null;
                    try (BufferedReader r = new BufferedReader(new FileReader(FLAG))) {
                        mode = r.readLine();
                    } catch (IOException e) {
                    }
                    boolean now = "local".equals(mode) || ("auto".equals(mode) && inListedApp());
                    if (now != wanted) say("wanted=" + now);
                    wanted = now;
                    if (mode == null) failed = false;     // switched off: an old failure no longer matters
                    watched = android.os.SystemClock.uptimeMillis();
                    Thread.sleep(700);
                } catch (Throwable e) {
                    say("watch: " + e);
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    static boolean inListedApp() throws Exception {
        Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c",
                "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'"});
        if (!p.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("dumpsys did not answer");
        }
        String line = new BufferedReader(new InputStreamReader(p.getInputStream())).readLine();
        p.destroy();
        if (line == null) return false;
        if (line.contains(" com.android.shell/")) return wanted;      // our own Android 11 helper screen
        for (String app : APPS) if (line.contains(" " + app + "/")) return true;
        return false;
    }

    static boolean wantsTv() {
        return wanted;
    }

    /* The filtered sound plays on the alarm channel, and every device keeps that volume somewhere else.
     * While filtering it is set to sound like the media volume did, and put back afterwards. */
    static final File ALARM_BEFORE = new File("/data/local/tmp/naqi-alarm-before");
    static final File ALARM_CHOSEN = new File("/data/local/tmp/naqi-alarm-chosen");
    static int alarmSet = -1;

    /** The system's volume control, asked in the shell's name (under "android" a change is silently dropped). */
    static AudioManager audio() throws Exception {
        java.lang.reflect.Constructor<AudioManager> c = AudioManager.class.getDeclaredConstructor(android.content.Context.class);
        c.setAccessible(true);
        return c.newInstance(context);
    }

    /** {now, lowest, highest} of a stream. */
    static int[] volume(int stream) throws Exception {
        AudioManager am = audio();
        return new int[]{am.getStreamVolume(stream), am.getStreamMinVolume(stream), am.getStreamMaxVolume(stream)};
    }

    static void setAlarm(int index) throws Exception {
        audio().setStreamVolume(AudioManager.STREAM_ALARM, index, 0);
    }

    static int number(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return Integer.parseInt(r.readLine().trim());
        } catch (Exception e) {
            return -1;
        }
    }

    static void write(File f, int n) throws IOException {
        try (FileWriter w = new FileWriter(f)) {
            w.write("" + n);
        }
    }

    /** The alarm step that is about as loud on this speaker as the media volume is, never below 40%. */
    static int matching(int[] media, int[] alarm) {
        int best = alarm[1] + Math.round((alarm[2] - alarm[1]) * 0.4f);
        try {
            AudioManager am = audio();
            int speaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
            float want = am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, media[0], speaker);
            float off = Math.abs(am.getStreamVolumeDb(AudioManager.STREAM_ALARM, best, speaker) - want);
            for (int i = best + 1; i <= alarm[2]; i++) {
                float d = Math.abs(am.getStreamVolumeDb(AudioManager.STREAM_ALARM, i, speaker) - want);
                if (d < off) {
                    best = i;
                    off = d;
                }
            }
        } catch (Throwable e) {
            // no loudness table on this device: the same share of the range
            float share = (media[0] - media[1]) / (float) Math.max(1, media[2] - media[1]);
            best = Math.max(best, alarm[1] + Math.round((alarm[2] - alarm[1]) * share));
        }
        return best;
    }

    /** media is read before the capture starts: after it the number belongs to the capture, not the speaker. */
    static void calibrate(int[] media) {
        try {
            int[] alarm = volume(AudioManager.STREAM_ALARM);
            int chosen = number(ALARM_CHOSEN);
            int to = chosen > alarm[1] && chosen <= alarm[2] ? chosen : matching(media, alarm);
            if (number(ALARM_BEFORE) < 0) write(ALARM_BEFORE, alarm[0]);
            alarmWas = number(ALARM_BEFORE);
            Helper.alarm = RAISED;
            setAlarm(to);
            alarmSet = to;
            say("volume: media=" + media[0] + "/" + media[2] + " alarm " + alarm[0] + " -> " + to + "/" + alarm[2]);
        } catch (Exception e) {
            say("volume: " + e);
        }
    }

    /** Remembers a level the user picked while listening, then gives the alarm clock its own back. */
    static void restoreAlarm() {
        try {
            int before = number(ALARM_BEFORE);
            if (before < 0) return;
            if (alarmSet >= 0) {
                int now = volume(AudioManager.STREAM_ALARM)[0];
                if (now != alarmSet) write(ALARM_CHOSEN, now);
                alarmSet = -1;
            }
            setAlarm(before);
            ALARM_BEFORE.delete();
            alarmWas = before;
            alarm = volume(AudioManager.STREAM_ALARM)[0] == before ? RESTORED : NOT_RESTORED;
        } catch (Exception e) {
            alarm = NOT_RESTORED;
            say("volume: " + e);
        }
    }

    /** Waits on the TV for the button: filters while it says "local", and needs no PC to do it. */
    static void stayOnTv(Gtcrn filter) throws Exception {
        restoreAlarm();                                        // left over if the last run was killed
        guard();
        watch();
        tell();
        while (true) {
            worked = android.os.SystemClock.uptimeMillis();
            Thread.sleep(300);
            if (!wantsTv()) continue;
            stage = "opening";
            try {
                int[] media = null;
                try {
                    media = volume(AudioManager.STREAM_MUSIC);
                } catch (Exception e) {
                    say("volume: " + e);
                }
                AudioRecord mic = openCapture();
                if (mic == null) { failed = true; System.out.println("capture refused"); continue; }
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                try {
                    float gain = (float) measure(mic);
                    if (media != null) calibrate(media);
                    local(mic, filter, gain);
                    if (wantsTv()) failed = true;           // the recorder gave up, nobody asked to stop
                } finally {
                    mic.release();
                    restoreAlarm();
                }
            } catch (Exception e) {
                failed = true;
                System.out.println("local: " + e);
            } finally {
                stage = "idle";
            }
            System.out.flush();
        }
    }

    /** Speech comes out of the model much quieter than the app's own sound: raise it, and pull the
     *  gain down at once on a peak so that nothing clips. Returns the gain to carry on with. */
    static final float BOOST = 2.8f;                  // about +9 dB

    static float loud(float[] block, float level) {
        float peak = 0;
        for (float x : block) peak = Math.max(peak, Math.abs(x));
        float target = Math.min(BOOST, 0.97f / Math.max(peak, 1e-6f));
        float next = target < level ? target : level + (target - level) * 0.03f;
        float from = Math.min(level, target);
        for (int i = 0; i < block.length; i++) block[i] *= from + (next - from) * i / block.length;
        return next;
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
            int queued = 0, dropped = 0, head = out.getPlaybackHeadPosition();
            float[] block = new float[FRAMES];
            float level = 1;
            while (mic.read(b, 0, BYTES, AudioRecord.READ_NON_BLOCKING) > 0) { }
            long told = System.currentTimeMillis(), checked = told;
            while (true) {
                worked = android.os.SystemClock.uptimeMillis();
                if (System.currentTimeMillis() - checked > 1000) {
                    checked = System.currentTimeMillis();
                    if (!wantsTv()) return;
                    int at = out.getPlaybackHeadPosition();
                    if (at != head) {                     // the speaker is taking the filtered sound
                        head = at;
                        played = android.os.SystemClock.elapsedRealtime();
                        failed = false;
                        stage = "filtering";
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
                inLevel = Math.max(inLevel, rms(b, BYTES));
                queued -= BYTES;
                System.arraycopy(queue, BYTES, queue, 0, queued);
                for (int i = 0; i < FRAMES; i++) {
                    int l = (short) ((b[4 * i] & 255) | (b[4 * i + 1] << 8));
                    int r = (short) ((b[4 * i + 2] & 255) | (b[4 * i + 3] << 8));
                    block[i] = Math.max(-1, Math.min(1, (l + r) * gain / 65536f));
                }
                filter.process(block);
                level = loud(block, level);
                for (int i = 0; i < FRAMES; i++) {
                    short v = (short) (Math.max(-1, Math.min(1, block[i])) * 32767);
                    b[4 * i] = b[4 * i + 2] = (byte) v;
                    b[4 * i + 1] = b[4 * i + 3] = (byte) (v >> 8);
                }
                outLevel = Math.max(outLevel, rms(b, BYTES));
                out.write(b, 0, BYTES);
                if (System.currentTimeMillis() - told > 3000) {
                    told = System.currentTimeMillis();
                    System.out.println("local: model_ms_per_16ms="
                            + filter.busyNanos / Math.max(1, filter.hops) / 100000 / 10.0
                            + " in_level=" + (int) inLevel + " out_level=" + (int) outLevel + " underruns=" + out.getUnderrunCount()
                            + " waiting_ms=" + queued / 4 * 1000 / RATE + " dropped_ms=" + dropped);
                    inLevel = outLevel = 0;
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
