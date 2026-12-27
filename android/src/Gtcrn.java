import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.*;

/**
 * The speech filter that runs inside the TV: 48 kHz mono in, the same out. The model (GTCRN) works at
 * 16 kHz, so the sound is brought down, filtered in the frequency domain hop by hop, and brought up.
 */
public class Gtcrn {
    private static final int N = 512, HOP = 256, TAPS = 48;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession net;
    private final Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
    private final List<String> names = new ArrayList<>();
    private OrtSession.Result last;

    private final float[] window = new float[N], low = new float[TAPS * 3];
    private final float[] downHist = new float[TAPS * 3], upHist = new float[TAPS];
    private final float[] frame = new float[N], overlap = new float[N];
    private final float[] re = new float[N], im = new float[N], spec = new float[257 * 2];
    private int filled, phase;
    private float[] ready = new float[48000];          // 48 kHz output waiting to be taken
    private int readyCount;
    long hops, busyNanos;
    // The TV's processor cannot run the model on every hop while a video plays, so it runs on every
    // other one; the hop between keeps the same gain per frequency. Costs some voice quality.
    private static final int EVERY = 1;
    private final float[] gain = new float[257];

    Gtcrn(String model) throws Exception {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(1);
        net = env.createSession(model, o);
        for (Map.Entry<String, NodeInfo> e : net.getInputInfo().entrySet()) {
            long[] shape = ((TensorInfo) e.getValue().getInfo()).getShape();
            int n = 1;
            for (long d : shape) n *= d;
            names.add(e.getKey());
            inputs.put(e.getKey(), OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[n]), shape));
        }
        for (int i = 0; i < N; i++) window[i] = (float) Math.sin(Math.PI * i / N);   // sqrt of a Hann window
        // one low-pass for both directions: windowed sinc at 7.6 kHz of 48 kHz
        double sum = 0, centre = (low.length - 1) / 2.0, cut = 7600.0 / 48000;
        for (int i = 0; i < low.length; i++) {
            double x = i - centre;
            double v = x == 0 ? 2 * cut : Math.sin(2 * Math.PI * cut * x) / (Math.PI * x);
            v *= 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (low.length - 1));
            low[i] = (float) v;
            sum += v;
        }
        for (int i = 0; i < low.length; i++) low[i] /= sum;
        readyCount = 48 * 24;          // 24 ms of silence in front, so a whole hop is always ready
    }

    /** Takes a block at 48 kHz and fills it with the filtered sound (a few tens of ms behind). */
    void process(float[] block) throws Exception {
        for (float sample : block) {
            System.arraycopy(downHist, 1, downHist, 0, downHist.length - 1);
            downHist[downHist.length - 1] = sample;
            if (++phase == 3) {
                phase = 0;
                float v = 0;
                for (int k = 0; k < low.length; k++) v += low[k] * downHist[k];
                frame[N - HOP + filled++] = v;
                if (filled == HOP) {
                    hop();
                    filled = 0;
                }
            }
        }
        int take = Math.min(block.length, readyCount);
        Arrays.fill(block, 0);
        System.arraycopy(ready, 0, block, block.length - take, take);
        System.arraycopy(ready, take, ready, 0, readyCount - take);
        readyCount -= take;
    }

    private void hop() throws Exception {
        for (int i = 0; i < N; i++) {
            re[i] = frame[i] * window[i];
            im[i] = 0;
        }
        fft(re, im, false);
        for (int k = 0; k <= N / 2; k++) {
            spec[2 * k] = re[k];
            spec[2 * k + 1] = im[k];
        }
        float[] out = new float[257 * 2];
        if (hops++ % EVERY == 0) {
            long start = System.nanoTime();
            inputs.get(names.get(0)).close();
            inputs.put(names.get(0), OnnxTensor.createTensor(env, FloatBuffer.wrap(spec), new long[]{1, 257, 1, 2}));
            OrtSession.Result result = net.run(inputs);
            busyNanos += System.nanoTime() - start;
            ((OnnxTensor) result.get(0)).getFloatBuffer().get(out);
            for (int c = 1; c < names.size(); c++) {          // the model's memory goes back in next time
                if (last == null) inputs.get(names.get(c)).close();
                inputs.put(names.get(c), (OnnxTensor) result.get(c));
            }
            if (last != null) last.close();
            last = result;
            for (int k = 0; k <= N / 2; k++) {
                double was = Math.hypot(spec[2 * k], spec[2 * k + 1]);
                gain[k] = (float) Math.min(1, Math.hypot(out[2 * k], out[2 * k + 1]) / (was + 1e-9));
            }
        } else {
            for (int k = 0; k < out.length; k++) out[k] = spec[k] * gain[k / 2];
        }
        for (int k = 0; k <= N / 2; k++) {
            re[k] = out[2 * k];
            im[k] = out[2 * k + 1];
        }
        for (int k = 1; k < N / 2; k++) {
            re[N - k] = re[k];
            im[N - k] = -im[k];
        }
        fft(re, im, true);
        for (int i = 0; i < N; i++) overlap[i] += re[i] * window[i];
        for (int i = 0; i < HOP; i++) up(overlap[i]);
        System.arraycopy(overlap, HOP, overlap, 0, N - HOP);
        Arrays.fill(overlap, N - HOP, N, 0);
        System.arraycopy(frame, HOP, frame, 0, N - HOP);
    }

    private void up(float sample) {
        System.arraycopy(upHist, 1, upHist, 0, TAPS - 1);
        upHist[TAPS - 1] = sample;
        for (int p = 0; p < 3; p++) {
            float v = 0;
            for (int k = 0; k < TAPS; k++) v += upHist[TAPS - 1 - k] * low[k * 3 + p];
            if (readyCount < ready.length) ready[readyCount++] = 3 * v;
        }
    }

    private static void fft(float[] re, float[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j |= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double angle = 2 * Math.PI / len * (inverse ? 1 : -1);
            float wr = (float) Math.cos(angle), wi = (float) Math.sin(angle);
            for (int i = 0; i < n; i += len) {
                float cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    float tr = re[b] * cr - im[b] * ci, ti = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                    float next = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = next;
                }
            }
        }
        if (inverse) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
    }

    /** Test on a file: raw float32 mono 48 kHz in, the same out. Args: model input output. */
    public static void main(String[] args) throws Exception {
        Gtcrn g = new Gtcrn(args[0]);
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(args[1])));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(args[2])));
        byte[] raw = new byte[480 * 4];
        float[] block = new float[480];
        long start = System.nanoTime();
        int blocks = 0;
        while (in.available() >= raw.length) {
            in.readFully(raw);
            java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(block);
            g.process(block);
            java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(block);
            out.write(raw);
            blocks++;
        }
        out.close();
        System.out.printf("audio=%.1fs took=%.1fs model_ms_per_hop=%.1f%n", blocks / 100.0,
                (System.nanoTime() - start) / 1e9, g.busyNanos / 1e6 / Math.max(1, g.hops));
    }
}
