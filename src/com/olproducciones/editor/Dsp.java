package com.olproducciones.editor;

import java.util.*;

/** Efectos de audio. Todo en mono, 44100 Hz, float entre -1 y 1. */
public class Dsp {
  public static final int SR = 44100;
  /** Canal que se esta procesando (0 izquierdo, 1 derecho); da un poco de amplitud a reverb, coro y flanger. */
  public static final ThreadLocal<Integer> CH = new ThreadLocal<Integer>() { protected Integer initialValue() { return 0; } };

  public static class P {
    public final String name, unit; public final double min, max, def, step;
    P(String name, double min, double max, double def, double step, String unit) {
      this.name = name; this.min = min; this.max = max; this.def = def; this.step = step; this.unit = unit;
    }
  }

  public static abstract class Fx {
    public String name, help;
    public P[] ps;
    public String[] presetNames = new String[0];
    public double[][] presets = new double[0][];
    /** true: lo que sobra al final (cola) se mezcla sobre el audio siguiente. false: reemplaza el tramo. */
    public boolean mixTail;
    /** true: el efecto usa los dos canales a la vez (run2). */
    public boolean stereo;
    public float[][] run2(float[] l, float[] r, double[] v) { return null; }
    public abstract float[] run(float[] x, double[] v);
    public double[] defaults() { double[] d = new double[ps.length]; for (int i = 0; i < d.length; i++) d[i] = ps[i].def; return d; }
  }

  static double db(double d) { return Math.pow(10, d / 20.0); }
  static float clip(double v) { return v > 1 ? 1f : (v < -1 ? -1f : (float) v); }

  // ---------- biquad ----------
  static class Bq {
    double b0, b1, b2, a1, a2, x1, x2, y1, y2;
    void set(double nb0, double nb1, double nb2, double a0, double na1, double na2) {
      b0 = nb0 / a0; b1 = nb1 / a0; b2 = nb2 / a0; a1 = na1 / a0; a2 = na2 / a0;
    }
    double p(double x) {
      double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
      x2 = x1; x1 = x; y2 = y1; y1 = y; return y;
    }
    static Bq peak(double f, double g, double q) {
      Bq b = new Bq(); double A = Math.pow(10, g / 40), w = 2 * Math.PI * f / SR, c = Math.cos(w), al = Math.sin(w) / (2 * q);
      b.set(1 + al * A, -2 * c, 1 - al * A, 1 + al / A, -2 * c, 1 - al / A); return b;
    }
    static Bq lowShelf(double f, double g) {
      Bq b = new Bq(); double A = Math.pow(10, g / 40), w = 2 * Math.PI * f / SR, c = Math.cos(w);
      double al = Math.sin(w) / 2 * Math.sqrt(2), be = 2 * Math.sqrt(A) * al;
      b.set(A * ((A + 1) - (A - 1) * c + be), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - be),
          (A + 1) + (A - 1) * c + be, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - be); return b;
    }
    static Bq highShelf(double f, double g) {
      Bq b = new Bq(); double A = Math.pow(10, g / 40), w = 2 * Math.PI * f / SR, c = Math.cos(w);
      double al = Math.sin(w) / 2 * Math.sqrt(2), be = 2 * Math.sqrt(A) * al;
      b.set(A * ((A + 1) + (A - 1) * c + be), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - be),
          (A + 1) - (A - 1) * c + be, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - be); return b;
    }
    static Bq lp(double f) {
      Bq b = new Bq(); double w = 2 * Math.PI * Math.min(f, SR * 0.45) / SR, c = Math.cos(w), al = Math.sin(w) / (2 * 0.7071);
      b.set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al); return b;
    }
    static Bq hp(double f) {
      Bq b = new Bq(); double w = 2 * Math.PI * f / SR, c = Math.cos(w), al = Math.sin(w) / (2 * 0.7071);
      b.set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al); return b;
    }
  }

  static float[] through(float[] x, Bq[] fs) {
    float[] y = new float[x.length];
    for (int i = 0; i < x.length; i++) { double s = x[i]; for (Bq b : fs) s = b.p(s); y[i] = (float) s; }
    return y;
  }

  // ---------- reverb ----------
  static class Comb {
    final float[] buf; int idx; float store, damp, fb;
    Comb(int n, float fb, float damp) { buf = new float[n]; this.fb = fb; this.damp = damp; }
    float p(float in) {
      float o = buf[idx]; store = o * (1 - damp) + store * damp; buf[idx] = in + store * fb;
      if (++idx >= buf.length) idx = 0; return o;
    }
  }
  static class Allp {
    final float[] buf; int idx;
    Allp(int n) { buf = new float[n]; }
    float p(float in) {
      float b = buf[idx]; float o = -in + b; buf[idx] = in + b * 0.5f;
      if (++idx >= buf.length) idx = 0; return o;
    }
  }

  static float[] reverb(float[] x, double size, double damping, double mix, double tailS, double pre) {
    int n = x.length, tail = (int) (tailS * SR), tot = n + tail;
    int[] ct = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617}, at = {556, 441, 225, 341};
    float fb = (float) (0.70 + 0.28 * size / 100.0), dp = (float) (0.4 * damping / 100.0);
    double sc = 0.6 + 0.8 * size / 100.0; // salas mas grandes: lineas mas largas
    int off = CH.get() * 23;
    Comb[] cs = new Comb[8]; for (int i = 0; i < 8; i++) cs[i] = new Comb((int) (ct[i] * sc) + off, fb, dp);
    Allp[] as = new Allp[4]; for (int i = 0; i < 4; i++) as[i] = new Allp(at[i] + off / 2);
    int pd = (int) (pre * SR / 1000.0);
    float[] y = new float[tot]; float m = (float) (mix / 100.0);
    for (int i = 0; i < tot; i++) {
      int j = i - pd; float in = (j >= 0 && j < n) ? x[j] : 0f;
      float s = 0, inp = in * 0.015f;
      for (Comb c : cs) s += c.p(inp);
      for (Allp a : as) s = a.p(s);
      float dry = i < n ? x[i] : 0f;
      y[i] = dry * (1 - m) + s * 3.2f * m;
    }
    return y;
  }

  static float[] echo(float[] x, double ms, double rep, double mix, double dark, double tailS) {
    int n = x.length, D = Math.max(1, (int) (ms * SR / 1000.0)), tot = n + (int) (tailS * SR);
    float[] w = new float[tot]; float fb = (float) (rep / 100.0), m = (float) (mix / 100.0);
    float lpc = (float) (dark / 100.0 * 0.9), st = 0;
    float[] y = new float[tot];
    for (int i = 0; i < tot; i++) {
      float in = (i - D >= 0 && i - D < n) ? x[i - D] : 0f;
      float prev = i - D >= 0 ? w[i - D] : 0f;
      st = st * lpc + prev * (1 - lpc);
      w[i] = in + fb * st;
      y[i] = (i < n ? x[i] : 0f) + m * w[i];
    }
    return y;
  }

  static float[] compressor(float[] x, double thr, double ratio, double atk, double rel, double mk) {
    float[] y = new float[x.length];
    double ac = Math.exp(-1.0 / (atk * 0.001 * SR)), rc = Math.exp(-1.0 / (rel * 0.001 * SR)), env = 0;
    for (int i = 0; i < x.length; i++) {
      double a = Math.abs(x[i]);
      env = a > env ? ac * env + (1 - ac) * a : rc * env + (1 - rc) * a;
      double lv = 20 * Math.log10(env + 1e-9), over = lv - thr, g = over > 0 ? -over * (1 - 1 / ratio) : 0;
      y[i] = clip(x[i] * db(g + mk));
    }
    return y;
  }

  static float[] limiter(float[] x, double ceil, double rel) {
    float[] y = new float[x.length]; double c = db(ceil), g = 1, rc = Math.exp(-1.0 / (rel * 0.001 * SR));
    for (int i = 0; i < x.length; i++) {
      double a = Math.abs(x[i]), t = a * g > c ? c / a : 1;
      if (t < g) g = t; else g = 1 - (1 - g) * rc;
      y[i] = clip(x[i] * g);
    }
    return y;
  }

  static float[] gate(float[] x, double thr, double atk, double rel, double att) {
    float[] y = new float[x.length]; double th = db(thr), floor = db(-att), g = floor, env = 0;
    double ac = Math.exp(-1.0 / (atk * 0.001 * SR)), rc = Math.exp(-1.0 / (rel * 0.001 * SR)), ec = Math.exp(-1.0 / (0.005 * SR));
    for (int i = 0; i < x.length; i++) {
      double a = Math.abs(x[i]); env = a > env ? a : ec * env + (1 - ec) * a;
      double target = env > th ? 1 : floor;
      g = target > g ? ac * g + (1 - ac) * target : rc * g + (1 - rc) * target;
      y[i] = (float) (x[i] * g);
    }
    return y;
  }

  /** Puerta de ruido profesional: detector enlazado (estereo), histeresis, anticipacion, mantener. */
  static float[][] proGate(float[] l, float[] r, double thr, double hyst, double atk, double hold, double rel, double depth, double look, double scHz) {
    int n = l.length; float[] a = new float[n], b = new float[n];
    int la = (int) (look * 0.001 * SR), holdN = (int) (hold * 0.001 * SR);
    double open = db(thr), close = db(thr - hyst), floor = db(-depth), g = floor, env = 0;
    double ac = Math.exp(-1.0 / (Math.max(0.2, atk) * 0.001 * SR)), rc = Math.exp(-1.0 / (rel * 0.001 * SR)), ec = Math.exp(-1.0 / (0.008 * SR)), ea = Math.exp(-1.0 / (0.004 * SR));
    Bq hl = Bq.hp(scHz), hr = Bq.hp(scHz); boolean isOpen = false; int hc = 0;
    // detector adelantado: el audio sale con retardo la
    double[] det = new double[n];
    for (int i = 0; i < n; i++) {
      double x = Math.max(Math.abs(hl.p(l[i])), Math.abs(hr.p(r[i]))); double c = x > env ? ea : ec; env = c * env + (1 - c) * x; det[i] = env;
    }
    double[] gain = new double[n];
    for (int i = 0; i < n; i++) {
      double e = det[i];
      if (isOpen) { if (e < close) { if (hc <= 0) isOpen = false; else hc--; } else hc = holdN; }
      else if (e > open) { isOpen = true; hc = holdN; }
      double target = isOpen ? 1 : floor;
      g = target > g ? ac * g + (1 - ac) * target : rc * g + (1 - rc) * target;
      gain[i] = g;
    }
    // aplicar la ganancia de la posicion i al audio retardado de i-la: equivale a anticipar
    for (int i = 0; i < n; i++) { int j = Math.min(n - 1, i + la); a[i] = (float) (l[i] * gain[j]); b[i] = (float) (r[i] * gain[j]); }
    return new float[][]{a, b};
  }

  // ---------- compresor profesional, limitador y excitador (estereo enlazado) ----------
  static float[][] comp2(float[] l, float[] r, double thr, double ratio, double atk, double rel, double knee, double makeup, double mix) {
    int n = l.length; float[] a = new float[n], b = new float[n];
    double ac = Math.exp(-1.0 / (Math.max(0.1, atk) * 0.001 * SR)), rc = Math.exp(-1.0 / (Math.max(5, rel) * 0.001 * SR));
    double dc = Math.exp(-1.0 / (0.005 * SR)), env = 1e-6, gr = 0, mk = db(makeup), m = mix / 100.0, slope = 1.0 / ratio - 1;
    for (int i = 0; i < n; i++) {
      double x = Math.max(Math.abs(l[i]), Math.abs(r[i])); env = x > env ? 0.5 * env + 0.5 * x : dc * env + (1 - dc) * x;
      double lv = 20 * Math.log10(env + 1e-9), over = lv - thr, t;
      if (2 * over < -knee) t = 0;
      else if (knee > 0 && 2 * Math.abs(over) <= knee) t = slope * (over + knee / 2) * (over + knee / 2) / (2 * knee);
      else t = slope * over;
      gr = t < gr ? ac * gr + (1 - ac) * t : rc * gr + (1 - rc) * t;
      double g = db(gr) * mk;
      a[i] = (float) (l[i] * (g * m + (1 - m))); b[i] = (float) (r[i] * (g * m + (1 - m)));
    }
    return new float[][]{a, b};
  }
  /** Limitador con anticipacion: nunca pasa del techo (en dB). */
  static float[][] limit2(float[] l, float[] r, double ceilDb, double rel, double lookMs) {
    int n = l.length, la = Math.max(1, (int) (lookMs * 0.001 * SR)); double ceil = db(ceilDb);
    double[] need = new double[n];
    for (int i = 0; i < n; i++) { double p = Math.max(Math.abs(l[i]), Math.abs(r[i])); need[i] = p > ceil ? ceil / p : 1; }
    // minimo en ventana [i, i+la] con cola monotona
    double[] mn = new double[n]; int[] dq = new int[n + 1]; int h = 0, t = 0;
    for (int i = n - 1; i >= 0; i--) {
      while (t > h && need[dq[t - 1]] >= need[i]) t--;
      dq[t++] = i;
      while (dq[h] > i + la) h++;
      mn[i] = need[dq[h]];
    }
    // suavizado: media movil de longitud la (mantiene garantia) y liberacion lenta
    double rc = Math.exp(-1.0 / (Math.max(5, rel) * 0.001 * SR)), g = 1; double[] sm = new double[n]; double acc = 0;
    for (int i = 0; i < n; i++) { acc += mn[i]; if (i >= la) acc -= mn[i - la]; sm[i] = acc / Math.min(i + 1, la); }
    float[] a = new float[n], b = new float[n];
    for (int i = 0; i < n; i++) {
      double tgt = Math.min(sm[i], mn[i]);
      g = tgt < g ? tgt : rc * g + (1 - rc) * tgt;
      double k = Math.min(g, mn[i] <= 1 ? Math.max(mn[i], 0) : 1); if (k > tgt && tgt < 1) k = Math.min(k, mn[i]);
      a[i] = (float) Math.max(-1, Math.min(1, l[i] * k)); b[i] = (float) Math.max(-1, Math.min(1, r[i] * k));
    }
    return new float[][]{a, b};
  }
  static float[] excite(float[] x, double amt, double fHz) {
    if (amt <= 0) return x; Bq h1 = Bq.hp(fHz), h2 = Bq.hp(fHz); float[] y = new float[x.length]; double drive = 4;
    for (int i = 0; i < x.length; i++) { double hf = h1.p(x[i]); double sat = Math.tanh(drive * hf) / drive * 1.0; y[i] = clip(x[i] + amt * h2.p(sat) * 2.0); }
    return y;
  }
  static float[] peq(float[] x, double[] v) {
    // v: [hp, lsF, lsG, f1,g1,q1, f2,g2,q2, f3,g3,q3, hsF, hsG]
    java.util.ArrayList<Bq> L = new java.util.ArrayList<>();
    if (v[0] > 20) L.add(Bq.hp(v[0]));
    if (v[2] != 0) L.add(Bq.lowShelf(v[1], v[2]));
    for (int k = 0; k < 3; k++) if (v[4 + 3 * k] != 0) L.add(Bq.peak(v[3 + 3 * k], v[4 + 3 * k], v[5 + 3 * k]));
    if (v[13] != 0) L.add(Bq.highShelf(v[12], v[13]));
    return through(x, L.toArray(new Bq[0]));
  }
  /** Cadena de remasterizacion: graves, presencia, brillo, compresion, excitador, ancho y limitador. */
  static float[][] remaster(float[] l, float[] r, double[] v) {
    // v: graves, presencia, brillo, compresion%, excitador%, ancho%, techo dB, volumen final dB
    double[] e = {30, 100, v[0], 3000, v[1], 0.8, 250, 0, 1, 7000, 0, 1, 10000, v[2]};
    float[] a = peq(l, e), b = peq(r, e);
    double comp = v[3] / 100.0;
    if (comp > 0) { float[][] c = comp2(a, b, -12 - 10 * comp, 1.5 + 3 * comp, 15, 150, 6, 2 + 6 * comp, 100); a = c[0]; b = c[1]; }
    a = excite(a, v[4] / 100.0 * 0.5, 3500); b = excite(b, v[4] / 100.0 * 0.5, 3500);
    double w = v[5] / 100.0, vol = db(v[7]);
    for (int i = 0; i < a.length; i++) { double m = (a[i] + b[i]) / 2, sd = (a[i] - b[i]) / 2 * w; a[i] = (float) ((m + sd) * vol); b[i] = (float) ((m - sd) * vol); }
    return limit2(a, b, v[6], 80, 5);
  }

  // ---------- repetir, voz de telefono/radio, ardilla ----------
  static float[] repeatSeg(float[] x, double times, double gapMs, double fadePct, double speedPct) {
    int n = (int) Math.round(times), gap = (int) (gapMs * 0.001 * SR);
    if (n < 2 || x.length == 0) return x.clone();
    java.util.ArrayList<float[]> parts = new java.util.ArrayList<>(); int total = 0;
    for (int i = 0; i < n; i++) {
      double rate = 1 + speedPct / 100.0 * i; float[] seg = i == 0 || speedPct == 0 ? x : resample(x, rate);
      double amp = Math.max(0, 1 - fadePct / 100.0 * i); float[] c = new float[seg.length];
      for (int k = 0; k < c.length; k++) c[k] = (float) (seg[k] * amp);
      // microfundido en los bordes para evitar clics
      int f = Math.min(c.length / 2, (int) (0.002 * SR));
      for (int k = 0; k < f; k++) { float g = (float) k / f; c[k] *= g; c[c.length - 1 - k] *= g; }
      parts.add(c); total += c.length + (i < n - 1 ? gap : 0);
    }
    float[] y = new float[total]; int o = 0;
    for (int i = 0; i < n; i++) { float[] c = parts.get(i); System.arraycopy(c, 0, y, o, c.length); o += c.length + gap; }
    return y;
  }
  static float[] telefono(float[] x, double hp, double lp, double dist, double noise, double res, double comp) {
    Bq[] fs = {Bq.hp(hp), Bq.hp(hp), Bq.lp(lp), Bq.lp(lp), Bq.peak(1500, res, 1.5)};
    float[] y = through(x, fs); double drive = 1 + dist / 100.0 * 12, tn = Math.tanh(drive), nz = db(-60 + noise * 0.45);
    java.util.Random rn = new java.util.Random(7 + CH.get()); Bq nf = Bq.lp(Math.min(lp, 6000));
    for (int i = 0; i < y.length; i++) {
      double v = y[i] * (1 + comp / 100.0 * 3); v = dist > 0 ? Math.tanh(drive * v) / tn : v;
      if (noise > 0) v += nf.p(rn.nextGaussian()) * nz * 1.5 * (0.5 + Math.min(1, Math.abs(y[i]) * 2) * 0.5);
      y[i] = clip(v * (comp > 0 ? 0.8 : 1));
    }
    return y;
  }
  static float[] voiceTone(float[] x, double st, double keep, double ring, double ringHz) {
    float[] y = x;
    if (Math.abs(st) > 1e-6) { double r = Math.pow(2, st / 12.0); y = keep >= 0.5 ? stretch(resample(x, r), r) : resample(x, r); }
    else y = x.clone();
    if (ring > 0) { double m = ring / 100.0; for (int i = 0; i < y.length; i++) y[i] = clip(y[i] * (1 - m) + y[i] * Math.sin(2 * Math.PI * ringHz * i / SR) * m * 1.4); }
    return y;
  }

  static float[] tapeStop(float[] x, double durS, double minRate) {
    int n = x.length, D = Math.min(n, (int) (durS * SR)); float[] y = new float[n]; double pos = 0;
    for (int i = 0; i < n; i++) {
      double rate = i < n - D ? 1 : 1 - (1 - minRate) * Math.pow((double) (i - (n - D)) / Math.max(1, D), 1.5);
      y[i] = (float) (frac(x, pos) * (i < n - D ? 1 : Math.max(0, 1 - (double) (i - (n - D)) / Math.max(1, D) * 0.7))); pos += rate;
    }
    return y;
  }
  static float[] bitcrush(float[] x, double bits, double hold, double mix) {
    float[] y = new float[x.length]; double lv = Math.pow(2, bits - 1), m = mix / 100.0; int h = (int) Math.max(1, hold); float last = 0;
    for (int i = 0; i < x.length; i++) {
      if (i % h == 0) last = (float) (Math.round(x[i] * lv) / lv);
      y[i] = (float) (last * m + x[i] * (1 - m));
    }
    return y;
  }
  static float[] vibrato(float[] x, double depthMs, double rate) {
    float[] y = new float[x.length]; double base = depthMs * SR / 1000.0 + 2;
    for (int i = 0; i < x.length; i++) y[i] = (float) frac(x, i - base * (1 + Math.sin(2 * Math.PI * rate * i / SR + CH.get() * 1.3)) / 2 * 2 + base);
    return y;
  }

  static float[] chorus(float[] x, double depth, double rate, double base, double mix) {
    int n = x.length; float[] y = new float[n]; double m = mix / 100.0;
    for (int i = 0; i < n; i++) {
      double wet = 0;
      for (int v = 0; v < 2; v++) {
        double d = (base + depth * Math.sin(2 * Math.PI * rate * i / SR + v * Math.PI + CH.get() * Math.PI / 2)) * SR / 1000.0;
        wet += frac(x, i - d) * 0.5;
      }
      y[i] = clip(x[i] * (1 - m * 0.5) + wet * m);
    }
    return y;
  }

  static float[] flanger(float[] x, double depth, double rate, double fb, double mix, double base) {
    int n = x.length; float[] y = new float[n], w = new float[n]; double m = mix / 100.0, f = fb / 100.0;
    for (int i = 0; i < n; i++) {
      double d = (base + depth * (1 + Math.sin(2 * Math.PI * rate * i / SR + CH.get() * Math.PI / 2)) / 2) * SR / 1000.0;
      double dl = frac(w, i - d);
      w[i] = (float) (x[i] + f * dl);
      y[i] = clip(x[i] * (1 - m * 0.5) + (w[i]) * m * 0.6);
    }
    return y;
  }

  static double frac(float[] a, double pos) {
    if (pos < 0) return 0;
    int i = (int) pos; double f = pos - i;
    double a0 = i < a.length ? a[i] : 0, a1 = i + 1 < a.length ? a[i + 1] : 0;
    return a0 + (a1 - a0) * f;
  }

  static float[] resample(float[] x, double rate) {
    int m = (int) (x.length / rate); float[] y = new float[m];
    for (int i = 0; i < m; i++) y[i] = (float) frac(x, i * rate);
    return y;
  }

  /** Cambia la duracion sin cambiar el tono (WSOLA). Salida = x.length * ratio. */
  static float[] stretch(float[] x, double ratio) {
    int N = 2048, Hs = N / 2, tol = 400, n = x.length;
    if (n < N * 2) return resample(x, 1.0 / ratio);
    int outLen = (int) (n * ratio);
    float[] y = new float[outLen + N], nm = new float[outLen + N], w = new float[N];
    for (int i = 0; i < N; i++) w[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
    double Ha = Hs / ratio; int prev = 0;
    for (int k = 0; ; k++) {
      int out = k * Hs; if (out >= outLen) break;
      int nom = (int) Math.round(k * Ha), pos = nom;
      if (k > 0) {
        int tgt = prev + Hs; double best = -1e30;
        for (int d = -tol; d <= tol; d += 2) {
          int c = nom + d; if (c < 0 || c + 256 >= n || tgt + 256 >= n) continue;
          double s = 0; for (int i = 0; i < 256; i += 2) s += x[tgt + i] * x[c + i];
          if (s > best) { best = s; pos = c; }
        }
      }
      if (pos < 0) pos = 0;
      for (int i = 0; i < N; i++) {
        int s = pos + i; float v = s < n ? x[s] : 0f;
        y[out + i] += v * w[i]; nm[out + i] += w[i];
      }
      prev = pos;
    }
    float[] r = new float[outLen];
    for (int i = 0; i < outLen; i++) r[i] = nm[i] > 1e-4f ? y[i] / nm[i] : 0f;
    return r;
  }

  // ---------- lista de efectos ----------
  public static Fx[] all() {
    List<Fx> L = new ArrayList<>();

    Fx f = new Fx() { public float[] run(float[] x, double[] v) { return reverb(x, v[0], v[1], v[2], v[3], v[4]); } };
    f.name = "Reverberación"; f.mixTail = true;
    f.help = "Añade el eco natural de un espacio: habitación, sala, iglesia o cueva.";
    f.ps = new P[]{new P("Tamaño del espacio", 0, 100, 50, 5, "%"), new P("Amortiguación de agudos", 0, 100, 40, 5, "%"),
        new P("Mezcla del efecto", 0, 100, 30, 5, "%"), new P("Cola extra al final", 0, 6, 1.5, 0.5, " s"), new P("Pre-retardo", 0, 200, 20, 5, " ms")};
    f.presetNames = new String[]{"Habitación pequeña", "Sala", "Iglesia", "Cueva", "Estudio brillante"};
    f.presets = new double[][]{{25, 50, 20, 0.5, 5}, {50, 40, 30, 1.5, 20}, {90, 25, 40, 4, 40}, {100, 10, 50, 5, 80}, {60, 15, 35, 2, 10}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return echo(x, v[0], v[1], v[2], v[3], v[4]); } };
    f.name = "Eco / Delay"; f.mixTail = true;
    f.help = "Repite el sonido una y otra vez, cada vez más bajo.";
    f.ps = new P[]{new P("Tiempo entre ecos", 50, 1500, 350, 50, " ms"), new P("Repeticiones", 0, 95, 40, 5, "%"),
        new P("Volumen del eco", 0, 100, 40, 5, "%"), new P("Oscurecer repeticiones", 0, 100, 30, 10, "%"), new P("Cola extra al final", 0, 8, 2, 0.5, " s")};
    f.presetNames = new String[]{"Rebote corto", "Pasillo", "Eco largo", "Slapback"};
    f.presets = new double[][]{{120, 30, 30, 20, 0.5}, {350, 45, 40, 30, 2}, {700, 60, 45, 50, 4}, {90, 15, 35, 0, 0.5}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      Bq[] b = {Bq.lowShelf(80, v[0]), Bq.peak(250, v[1], 1), Bq.peak(1000, v[2], 1), Bq.peak(4000, v[3], 1), Bq.highShelf(12000, v[4])};
      return through(x, b); } };
    f.name = "Ecualizador de 5 bandas"; f.help = "Sube o baja graves, medios y agudos.";
    f.ps = new P[]{new P("Graves 80 Hz", -15, 15, 0, 1, " dB"), new P("Medios bajos 250 Hz", -15, 15, 0, 1, " dB"),
        new P("Medios 1000 Hz", -15, 15, 0, 1, " dB"), new P("Medios altos 4000 Hz", -15, 15, 0, 1, " dB"), new P("Agudos 12000 Hz", -15, 15, 0, 1, " dB")};
    f.presetNames = new String[]{"Voz clara", "Más graves", "Más brillo", "Radio / teléfono", "Cálido"};
    f.presets = new double[][]{{-4, -2, 2, 4, 2}, {8, 4, 0, 0, 0}, {0, 0, 0, 3, 7}, {-15, -8, 6, 4, -15}, {3, 2, 0, -2, -4}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      Bq[] b = v[1] > 1 ? new Bq[]{Bq.hp(v[0]), Bq.hp(v[0])} : new Bq[]{Bq.hp(v[0])}; return through(x, b); } };
    f.name = "Filtro paso alto (quita graves)"; f.help = "Elimina ruidos graves, golpes de micrófono y zumbidos.";
    f.ps = new P[]{new P("Frecuencia de corte", 20, 1000, 80, 10, " Hz"), new P("Pendiente (1 suave, 2 fuerte)", 1, 2, 1, 1, "")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      Bq[] b = v[1] > 1 ? new Bq[]{Bq.lp(v[0]), Bq.lp(v[0])} : new Bq[]{Bq.lp(v[0])}; return through(x, b); } };
    f.name = "Filtro paso bajo (quita agudos)"; f.help = "Elimina siseos y agudos molestos.";
    f.ps = new P[]{new P("Frecuencia de corte", 1000, 20000, 8000, 500, " Hz"), new P("Pendiente (1 suave, 2 fuerte)", 1, 2, 1, 1, "")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return compressor(x, v[0], v[1], v[2], v[3], v[4]); } };
    f.name = "Compresor"; f.help = "Hace más parejo el volumen: baja lo fuerte y sube lo suave.";
    f.ps = new P[]{new P("Umbral", -60, 0, -18, 1, " dB"), new P("Relación", 1, 20, 3, 0.5, ":1"), new P("Ataque", 1, 200, 10, 1, " ms"),
        new P("Liberación", 20, 1000, 150, 10, " ms"), new P("Ganancia de salida", 0, 24, 3, 1, " dB")};
    f.presetNames = new String[]{"Suave", "Voz de radio", "Fuerte"};
    f.presets = new double[][]{{-15, 2, 20, 200, 2}, {-20, 4, 5, 120, 6}, {-30, 8, 3, 80, 8}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return limiter(x, v[0], v[1]); } };
    f.name = "Limitador"; f.help = "Evita que el sonido pase de un nivel máximo y distorsione.";
    f.ps = new P[]{new P("Nivel máximo", -20, 0, -1, 1, " dB"), new P("Liberación", 10, 500, 80, 10, " ms")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return gate(x, v[0], v[1], v[2], v[3]); } };
    f.name = "Puerta de ruido"; f.help = "Silencia el ruido de fondo cuando no hay voz.";
    f.ps = new P[]{new P("Umbral", -80, -10, -50, 1, " dB"), new P("Ataque", 1, 50, 5, 1, " ms"), new P("Liberación", 10, 500, 120, 10, " ms"), new P("Reducción", 10, 80, 60, 5, " dB")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return chorus(x, v[0], v[1], v[2], v[3]); } };
    f.name = "Coro (Chorus)"; f.help = "Hace que el sonido parezca varias voces a la vez.";
    f.ps = new P[]{new P("Profundidad", 1, 15, 6, 1, " ms"), new P("Velocidad", 0.1, 5, 0.8, 0.1, " Hz"), new P("Retardo base", 15, 40, 25, 1, " ms"), new P("Mezcla", 0, 100, 50, 5, "%")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return flanger(x, v[0], v[1], v[2], v[3], v[4]); } };
    f.name = "Flanger"; f.help = "Efecto de barrido tipo avión a reacción.";
    f.ps = new P[]{new P("Profundidad", 0.5, 8, 3, 0.5, " ms"), new P("Velocidad", 0.05, 3, 0.3, 0.05, " Hz"), new P("Realimentación (negativa = más metálico)", -90, 90, 50, 5, "%"), new P("Mezcla", 0, 100, 50, 5, "%"), new P("Retardo base", 0.2, 5, 1, 0.1, " ms")};
    f.help = "Efecto de barrido tipo avión a reacción. Profundidad: cuánto se mueve. Velocidad: cuántas veces por segundo. Realimentación: más da un sonido más marcado; en negativo suena más hueco y metálico. Hay ajustes ya preparados.";
    f.presetNames = new String[]{"Avión a reacción", "Suave y sutil", "Metálico (realimentación negativa)", "Ciencia ficción lento", "Barrido rápido", "Guitarra clásica"};
    f.presets = new double[][]{{4, 0.25, 70, 60, 1}, {2, 0.2, 25, 35, 1}, {3, 0.35, -75, 55, 0.8}, {7, 0.07, 60, 60, 1.5}, {2.5, 1.6, 40, 50, 0.6}, {3, 0.5, 55, 50, 1}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      float[] y = new float[x.length];
      for (int i = 0; i < y.length; i++) y[i] = clip(x[i] * (1 - v[1] / 100.0 * (0.5 + 0.5 * Math.sin(2 * Math.PI * v[0] * i / SR))));
      return y; } };
    f.name = "Trémolo"; f.help = "El volumen sube y baja rápidamente.";
    f.ps = new P[]{new P("Velocidad", 0.5, 20, 5, 0.5, " Hz"), new P("Profundidad", 0, 100, 50, 5, "%")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      double g = db(v[0]), out = db(v[3]), m = v[2] / 100.0; Bq[] t = {Bq.lp(1000 + v[1] / 100.0 * 11000)};
      float[] y = new float[x.length];
      for (int i = 0; i < y.length; i++) { double d = Math.tanh(x[i] * g); d = t[0].p(d); y[i] = clip((x[i] * (1 - m) + d * m) * out); }
      return y; } };
    f.name = "Distorsión"; f.help = "Sonido saturado tipo guitarra eléctrica o radio vieja.";
    f.ps = new P[]{new P("Cantidad", 0, 40, 12, 1, " dB"), new P("Brillo", 0, 100, 50, 5, "%"), new P("Mezcla", 0, 100, 100, 5, "%"), new P("Volumen de salida", -20, 0, -6, 1, " dB")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      float[] y = new float[x.length]; double m = v[1] / 100.0;
      for (int i = 0; i < y.length; i++) y[i] = clip(x[i] * (1 - m) + x[i] * Math.sin(2 * Math.PI * v[0] * i / SR) * m);
      return y; } };
    f.name = "Voz de robot"; f.help = "Convierte la voz en un sonido metálico de robot.";
    f.ps = new P[]{new P("Frecuencia", 20, 2000, 200, 10, " Hz"), new P("Mezcla", 0, 100, 100, 5, "%")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return resample(x, v[0]); } };
    f.name = "Velocidad y tono juntos"; f.help = "Como un disco: más rápido es más agudo, más lento es más grave.";
    f.ps = new P[]{new P("Factor de velocidad", 0.5, 2, 1, 0.05, " x")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return Math.abs(v[0] - 1) < 1e-6 ? x.clone() : stretch(x, 1.0 / v[0]); } };
    f.name = "Velocidad sin cambiar el tono"; f.help = "Acelera o frena el audio, la voz mantiene su tono.";
    f.ps = new P[]{new P("Factor de velocidad", 0.5, 2, 1, 0.05, " x")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) {
      if (Math.abs(v[0]) < 1e-6) return x.clone();
      double r = Math.pow(2, v[0] / 12.0); return stretch(resample(x, r), r); } };
    f.name = "Tono sin cambiar la velocidad"; f.help = "Sube o baja el tono de la voz sin cambiar su duración.";
    f.ps = new P[]{new P("Semitonos", -12, 12, 0, 1, " st")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) {
        int n = l.length, dl = (int) (v[1] * SR / 1000.0); double w = v[0] / 100.0;
        float[] m = new float[n], dm = new float[n];
        for (int i = 0; i < n; i++) m[i] = (l[i] + r[i]) / 2f;
        for (int i = dl; i < n; i++) dm[i] = m[i - dl];
        Bq hp = Bq.hp(v[2]); float[] a = new float[n], b = new float[n]; double g = 1.0 / (1 + 0.5 * w);
        for (int i = 0; i < n; i++) { double s = hp.p(dm[i]) * w * 0.9; a[i] = clip((m[i] + s) * g); b[i] = clip((m[i] - s) * g); }
        return new float[][]{a, b}; } };
    f.name = "Mono a estéreo (ensanchar)"; f.stereo = true;
    f.help = "Convierte un audio mono en estéreo ancho. Crea un lado derecho distinto al izquierdo sin perder claridad; si se oye en mono suena igual que el original.";
    f.ps = new P[]{new P("Ancho", 0, 100, 60, 5, "%"), new P("Retardo entre lados", 5, 40, 18, 1, " ms"), new P("Graves al centro hasta", 100, 500, 200, 25, " Hz")};
    f.presetNames = new String[]{"Suave", "Normal", "Muy ancho"};
    f.presets = new double[][]{{30, 12, 200}, {60, 18, 200}, {90, 28, 250}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) {
        double p = v[0] / 100.0, gl = p > 0 ? 1 - p : 1, gr = p < 0 ? 1 + p : 1;
        float[] a = new float[l.length], b = new float[r.length];
        for (int i = 0; i < a.length; i++) { a[i] = clip(l[i] * gl); b[i] = clip(r[i] * gr); }
        return new float[][]{a, b}; } };
    f.name = "Balance izquierda y derecha"; f.stereo = true; f.help = "Mueve el sonido hacia el lado izquierdo (negativo) o derecho (positivo).";
    f.ps = new P[]{new P("Balance (menos = izquierda, más = derecha)", -100, 100, 0, 5, "")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) {
        double w = v[0] / 100.0; float[] a = new float[l.length], b = new float[r.length];
        for (int i = 0; i < a.length; i++) { double m = (l[i] + r[i]) / 2, s = (l[i] - r[i]) / 2 * w; a[i] = clip(m + s); b[i] = clip(m - s); }
        return new float[][]{a, b}; } };
    f.name = "Ancho estéreo"; f.stereo = true; f.help = "0 es mono, 100 es el original, 200 es el doble de ancho.";
    f.ps = new P[]{new P("Ancho", 0, 200, 100, 10, "%")};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) { return proGate(l, r, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7]); } };
    f.name = "Puerta de ruido profesional"; f.stereo = true;
    f.help = "Silencia el ruido de fondo cuando no hay voz, sin cortar el inicio de las palabras. Los dos lados se abren y cierran juntos, así el estéreo no se mueve. Umbral: nivel por debajo del cual se cierra. Histéresis: evita que tiemble abierto y cerrado. Mantener: tiempo que sigue abierta tras la voz. Reducción: cuánto baja el ruido. Anticipación: abre un poco antes de la voz. Filtro de detección: ignora graves para que no la abran golpes o zumbidos.";
    f.ps = new P[]{new P("Umbral", -80, -10, -48, 1, " dB"), new P("Histéresis", 0, 12, 4, 1, " dB"), new P("Ataque", 0.5, 50, 3, 0.5, " ms"),
        new P("Mantener abierta", 0, 1000, 150, 10, " ms"), new P("Liberación", 10, 1500, 250, 10, " ms"), new P("Reducción", 6, 90, 40, 1, " dB"),
        new P("Anticipación", 0, 20, 5, 1, " ms"), new P("Filtro de detección (quita graves)", 20, 400, 100, 10, " Hz")};
    f.presetNames = new String[]{"Voz hablada (suave)", "Locución limpia", "Entorno muy ruidoso"};
    f.presets = new double[][]{{-50, 4, 3, 200, 300, 25, 5, 100}, {-45, 5, 2, 150, 250, 45, 5, 100}, {-35, 6, 2, 100, 150, 60, 8, 150}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) { return Spectral.denoise(l, r, v[0], v[1], v[2]); } };
    f.name = "Reducción de ruido (con perfil de ruido)"; f.stereo = true;
    f.help = "Quita ruido constante como soplido, ventilador o zumbido. Para mejor resultado: selecciona un tramo de solo ruido (sin voz, al menos medio segundo), toca Aprender ruido de la selección, y luego aplica el efecto a todo el audio. Si no aprendes un perfil, usa las partes más silenciosas del audio como ruido.";
    f.ps = new P[]{new P("Reducción máxima", 3, 40, 15, 1, " dB"), new P("Agresividad", 1, 4, 2, 0.5, ""), new P("Suavizado en el tiempo", 0, 100, 50, 10, "%")};
    f.presetNames = new String[]{"Suave (voz natural)", "Normal", "Fuerte (puede sonar metálico)"};
    f.presets = new double[][]{{9, 1.5, 60}, {15, 2, 50}, {25, 3, 40}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) { return comp2(l, r, v[0], v[1], v[2], v[3], v[4], v[5], v[6]); } };
    f.name = "Compresor profesional"; f.stereo = true;
    f.help = "Baja los golpes fuertes para que el volumen sea más parejo, y luego sube todo con la ganancia de compensación. Umbral: nivel desde el que baja. Razón: cuánto baja (4 a 1 es fuerte). Ataque y liberación: velocidad. Codo: suaviza el comienzo. Mezcla: 100% es compresión normal; menos mezcla el audio original con el comprimido (compresión paralela). Los dos lados se comprimen juntos.";
    f.ps = new P[]{new P("Umbral", -60, 0, -20, 1, " dB"), new P("Razón", 1, 20, 3, 0.5, " a 1"), new P("Ataque", 0.1, 100, 10, 0.5, " ms"),
        new P("Liberación", 10, 1000, 150, 10, " ms"), new P("Codo suave", 0, 24, 6, 1, " dB"), new P("Ganancia de compensación", 0, 24, 4, 0.5, " dB"), new P("Mezcla", 0, 100, 100, 5, "%")};
    f.presetNames = new String[]{"Suave", "Voz hablada", "Radio fuerte", "Compresión paralela (música)", "Domar picos"};
    f.presets = new double[][]{{-18, 2, 20, 200, 10, 2, 100}, {-22, 3, 8, 150, 6, 5, 100}, {-28, 5, 4, 100, 4, 10, 100}, {-30, 8, 10, 120, 6, 12, 40}, {-12, 8, 1, 80, 2, 1, 100}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return peq(x, v); } };
    f.name = "Ecualizador paramétrico (5 bandas)";
    f.help = "Control fino del tono. Filtro de graves quita el rumor. Graves y agudos son estantes. Las tres bandas centrales tienen frecuencia, ganancia y ancho (Q: más alto es más estrecho). Una ganancia de 0 deja la banda desactivada.";
    f.ps = new P[]{new P("Filtro de graves", 20, 200, 20, 5, " Hz"),
        new P("Graves: frecuencia", 40, 400, 100, 10, " Hz"), new P("Graves: ganancia", -15, 15, 0, 0.5, " dB"),
        new P("Banda 1: frecuencia", 100, 1000, 300, 10, " Hz"), new P("Banda 1: ganancia", -15, 15, 0, 0.5, " dB"), new P("Banda 1: Q", 0.3, 8, 1, 0.1, ""),
        new P("Banda 2: frecuencia", 500, 5000, 1500, 50, " Hz"), new P("Banda 2: ganancia", -15, 15, 0, 0.5, " dB"), new P("Banda 2: Q", 0.3, 8, 1, 0.1, ""),
        new P("Banda 3: frecuencia", 2000, 12000, 5000, 100, " Hz"), new P("Banda 3: ganancia", -15, 15, 0, 0.5, " dB"), new P("Banda 3: Q", 0.3, 8, 1, 0.1, ""),
        new P("Agudos: frecuencia", 4000, 16000, 10000, 500, " Hz"), new P("Agudos: ganancia", -15, 15, 0, 0.5, " dB")};
    f.presetNames = new String[]{"Voz de radio", "Brillo y presencia", "Quitar nasal", "Calidez", "Teléfono"};
    f.presets = new double[][]{{80, 120, 3, 300, -2, 1, 3000, 3, 1, 6000, 2, 1, 10000, 3},
        {40, 100, 1, 300, -1, 1, 3500, 2.5, 1, 7000, 2, 1, 11000, 4}, {60, 100, 0, 800, -4, 2.5, 1500, 0, 1, 5000, 0, 1, 10000, 0},
        {40, 150, 3, 300, 2, 0.8, 1500, -1, 1, 5000, -2, 1, 8000, -3}, {300, 100, 0, 500, 3, 1, 1500, 4, 1, 4000, -3, 1, 4000, -15}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return x; }
      public float[][] run2(float[] l, float[] r, double[] v) { return remaster(l, r, v); } };
    f.name = "Remasterizar (brillo y presencia)"; f.stereo = true;
    f.help = "Cadena lista para dar brillo y cuerpo al audio: filtro de rumor, graves, presencia (3 kHz), brillo (aire en agudos), compresor, excitador de armónicos agudos, ancho estéreo y limitador con techo. El limitador evita que pase del techo. Empieza por un ajuste ya preparado y escucha la vista previa; con material ya masterizado usa poco.";
    f.ps = new P[]{new P("Graves", -6, 6, 0, 0.5, " dB"), new P("Presencia", -6, 8, 2, 0.5, " dB"), new P("Brillo", -6, 10, 3, 0.5, " dB"),
        new P("Compresión", 0, 100, 40, 5, "%"), new P("Excitador de agudos", 0, 100, 25, 5, "%"), new P("Ancho estéreo", 50, 150, 100, 5, "%"),
        new P("Techo del limitador", -6, 0, -1, 0.5, " dB"), new P("Volumen final", -6, 6, 0, 0.5, " dB")};
    f.presetNames = new String[]{"Remasterizar", "Brillo", "Voz de radio", "Música con cuerpo", "Podcast limpio"};
    f.presets = new double[][]{{1, 2, 3, 40, 25, 105, -1, 1}, {0, 1, 6, 20, 40, 100, -1, 0}, {2, 3, 2, 70, 15, 100, -1, 2}, {2, 1, 2, 30, 20, 115, -1, 1}, {-1, 2, 1, 55, 10, 100, -1.5, 2}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return repeatSeg(x, v[0], v[1], v[2], v[3]); } };
    f.name = "Repetir (tartamudeo)";
    f.help = "Repite un trozo pequeño, como la palabra DJ o una sílaba. Selecciona solo ese trozo antes de abrir este efecto. Veces: cuántas veces suena en total. Pausa: silencio entre repeticiones. Bajar volumen: cuánto baja cada repetición. Acelerar: cuánto más rápida y aguda es cada repetición. El trozo seleccionado se reemplaza por las repeticiones.";
    f.ps = new P[]{new P("Veces que suena en total", 2, 16, 3, 1, ""), new P("Pausa entre repeticiones", 0, 500, 0, 10, " ms"),
        new P("Bajar volumen en cada repetición", 0, 40, 0, 5, "%"), new P("Acelerar en cada repetición", 0, 30, 0, 5, "%")};
    f.presetNames = new String[]{"Dos veces", "Tres veces seguidas", "Tartamudeo", "Eco que se apaga", "DJ acelerando"};
    f.presets = new double[][]{{2, 0, 0, 0}, {3, 0, 0, 0}, {4, 40, 0, 0}, {5, 60, 15, 0}, {4, 0, 0, 15}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return telefono(x, v[0], v[1], v[2], v[3], v[4], v[5]); } };
    f.name = "Voz de teléfono y radio";
    f.help = "Hace sonar la voz como por teléfono, radio AM, walkie-talkie o megáfono: corta graves y agudos, añade distorsión, ruido de estática y resonancia en los medios. Empieza por un ajuste ya preparado.";
    f.ps = new P[]{new P("Cortar graves por debajo de", 100, 800, 300, 10, " Hz"), new P("Cortar agudos por encima de", 1500, 8000, 3400, 100, " Hz"),
        new P("Distorsión", 0, 100, 0, 5, "%"), new P("Ruido de estática", 0, 100, 0, 5, "%"), new P("Resonancia de medios", 0, 12, 3, 1, " dB"), new P("Compresión", 0, 100, 30, 5, "%")};
    f.presetNames = new String[]{"Teléfono", "Radio AM", "Walkie-talkie", "Megáfono", "Radio antigua", "Altavoz de coche", "Intercomunicador"};
    f.presets = new double[][]{{300, 3400, 5, 5, 4, 30}, {250, 4500, 10, 12, 3, 50}, {450, 2800, 35, 18, 6, 70}, {500, 4000, 45, 5, 8, 60}, {350, 3000, 25, 35, 5, 40}, {150, 6000, 15, 3, 2, 40}, {400, 3200, 20, 10, 5, 60}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return voiceTone(x, v[0], v[1], v[2], v[3]); } };
    f.name = "Ardilla y voces de tono";
    f.help = "Cambia el tono de la voz. Positivo la hace aguda, como ardilla; negativo la hace grave. Mantener duración: con 1 el audio dura lo mismo; con 0 funciona como un disco (más agudo y más corto, o más grave y más largo), que suena más caricaturesco. Robot mezcla un zumbido metálico.";
    f.ps = new P[]{new P("Semitonos (positivo agudo, negativo grave)", -12, 12, 7, 1, " st"), new P("Mantener duración (1 sí, 0 no)", 0, 1, 1, 1, ""),
        new P("Robot (mezcla)", 0, 100, 0, 5, "%"), new P("Robot: frecuencia", 20, 400, 80, 10, " Hz")};
    f.presetNames = new String[]{"Ardilla", "Ardilla extrema", "Duende", "Bebé", "Voz grave", "Monstruo", "Robot", "Gigante lento"};
    f.presets = new double[][]{{8, 1, 0, 80}, {12, 0, 0, 80}, {5, 1, 0, 80}, {6, 1, 0, 80}, {-5, 1, 0, 80}, {-10, 1, 25, 40}, {0, 1, 100, 90}, {-8, 0, 0, 80}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return tapeStop(x, v[0], v[1]); } };
    f.name = "Cinta que se frena";
    f.help = "El final del audio se va frenando y poniendo grave, como una cinta o un disco que se apaga. Selecciona el final del audio o aplícalo a todo. Duración del frenado: cuánto dura la caída. Velocidad final: a cuánta velocidad llega al final.";
    f.ps = new P[]{new P("Duración del frenado", 0.2, 6, 1.5, 0.1, " s"), new P("Velocidad final", 0.05, 0.8, 0.1, 0.05, " x")};
    f.presetNames = new String[]{"Frenazo rápido", "Se apaga lento", "Disco que se detiene"};
    f.presets = new double[][]{{0.6, 0.05}, {3, 0.1}, {1.5, 0.05}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return bitcrush(x, v[0], v[1], v[2]); } };
    f.name = "Sonido retro (8 bits)";
    f.help = "Hace sonar el audio como un videojuego antiguo o una radio digital mala. Bits: menos bits es más ruido de cuantización. Retención: baja la calidad de muestreo, más es más metálico.";
    f.ps = new P[]{new P("Bits", 2, 16, 8, 1, ""), new P("Retención de muestras", 1, 40, 4, 1, ""), new P("Mezcla", 0, 100, 100, 5, "%")};
    f.presetNames = new String[]{"Videojuego 8 bits", "Consola antigua", "Muy destruido", "Toque sutil"};
    f.presets = new double[][]{{8, 4, 100}, {6, 8, 100}, {3, 20, 100}, {10, 2, 40}};
    L.add(f);

    f = new Fx() { public float[] run(float[] x, double[] v) { return vibrato(x, v[0], v[1]); } };
    f.name = "Vibrato (voz temblorosa)";
    f.help = "El tono sube y baja rápidamente, como una voz temblorosa o de cantante de ópera. Profundidad: cuánto tiembla. Velocidad: cuántas veces por segundo.";
    f.ps = new P[]{new P("Profundidad", 0.2, 8, 2, 0.2, " ms"), new P("Velocidad", 0.5, 12, 5.5, 0.5, " Hz")};
    f.presetNames = new String[]{"Ópera", "Voz temblorosa", "Vibración rápida"};
    f.presets = new double[][]{{2.5, 5.5}, {5, 7}, {1.5, 11}};
    L.add(f);

    return L.toArray(new Fx[0]);
  }
}
