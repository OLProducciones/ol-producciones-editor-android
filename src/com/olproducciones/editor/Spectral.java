package com.olproducciones.editor;

/** Procesos espectrales (STFT en streaming): reduccion de ruido con perfil y separacion por centro estereo. */
public class Spectral {
  static final int SR = 44100;
  /** Perfil de ruido aprendido (potencia por bin, N=1024). null = sin perfil. */
  public static volatile double[] profile;
  public static final int NN = 1024;

  static void fft(double[] re, double[] im, boolean inv) {
    int n = re.length;
    for (int i = 1, j = 0; i < n; i++) {
      int bit = n >> 1; for (; (j & bit) != 0; bit >>= 1) j ^= bit; j ^= bit;
      if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
    }
    for (int len = 2; len <= n; len <<= 1) {
      double ang = 2 * Math.PI / len * (inv ? 1 : -1), wr = Math.cos(ang), wi = Math.sin(ang);
      for (int i = 0; i < n; i += len) {
        double cr = 1, ci = 0;
        for (int k = 0; k < len / 2; k++) {
          int a = i + k, b = i + k + len / 2;
          double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
          re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
          double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
        }
      }
    }
    if (inv) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
  }

  interface Op { void frame(double[] lr, double[] li, double[] rr, double[] ri); }

  /** Aplica op a cada bloque (ventana raiz de Hann, salto N/4) y reconstruye. Devuelve {l, r}. */
  static float[][] stream(float[] l, float[] r, int N, Op op) {
    int n = l.length, hop = N / 4; float[] ol = new float[n], or = new float[n];
    double[] w = new double[N]; for (int i = 0; i < N; i++) w[i] = Math.sqrt(0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
    double[] lr = new double[N], li = new double[N], rr = new double[N], ri = new double[N];
    for (int st = -N + hop; st < n; st += hop) {
      for (int i = 0; i < N; i++) {
        int p = st + i; boolean ok = p >= 0 && p < n;
        lr[i] = ok ? l[p] * w[i] : 0; rr[i] = ok ? r[p] * w[i] : 0; li[i] = 0; ri[i] = 0;
      }
      fft(lr, li, false); fft(rr, ri, false);
      op.frame(lr, li, rr, ri);
      fft(lr, li, true); fft(rr, ri, true);
      for (int i = 0; i < N; i++) { int p = st + i; if (p >= 0 && p < n) { ol[p] += (float) (lr[i] * w[i] / 2); or[p] += (float) (rr[i] * w[i] / 2); } }
    }
    return new float[][]{ol, or};
  }

  static double pw(double[] lr, double[] li, double[] rr, double[] ri, int k) {
    return (lr[k] * lr[k] + li[k] * li[k] + rr[k] * rr[k] + ri[k] * ri[k]) / 2;
  }

  /** Aprende el perfil de ruido: potencia media por bin del tramo. */
  public static boolean learn(float[] l, float[] r) {
    if (l.length < NN * 2) return false;
    final double[] acc = new double[NN / 2 + 1]; final int[] cnt = new int[1];
    stream(l, r, NN, new Op() { public void frame(double[] lr, double[] li, double[] rr, double[] ri) {
      for (int k = 0; k <= NN / 2; k++) acc[k] += pw(lr, li, rr, ri, k); cnt[0]++; } });
    for (int k = 0; k < acc.length; k++) acc[k] /= Math.max(1, cnt[0]);
    profile = acc; return true;
  }
  /** Perfil automatico: promedio de los bloques mas silenciosos (20 %). */
  static double[] autoProfile(float[] l, float[] r) {
    final java.util.ArrayList<Double> en = new java.util.ArrayList<>();
    stream(l, r, NN, new Op() { public void frame(double[] lr, double[] li, double[] rr, double[] ri) {
      double e = 0; for (int k = 1; k <= NN / 2; k++) e += pw(lr, li, rr, ri, k); en.add(e); } });
    if (en.isEmpty()) return new double[NN / 2 + 1];
    java.util.ArrayList<Double> sorted = new java.util.ArrayList<>(en); java.util.Collections.sort(sorted);
    final double lim = sorted.get(Math.max(0, Math.min(sorted.size() - 1, sorted.size() / 5)));
    final double[] acc = new double[NN / 2 + 1]; final int[] cnt = new int[2];
    stream(l, r, NN, new Op() { public void frame(double[] lr, double[] li, double[] rr, double[] ri) {
      double e = 0; for (int k = 1; k <= NN / 2; k++) e += pw(lr, li, rr, ri, k);
      if (e <= lim) { for (int k = 0; k <= NN / 2; k++) acc[k] += pw(lr, li, rr, ri, k); cnt[0]++; } } });
    for (int k = 0; k < acc.length; k++) acc[k] /= Math.max(1, cnt[0]);
    return acc;
  }

  /** Reduccion de ruido espectral. amountDb: reduccion maxima. aggr: 1 a 4. smooth 0 a 100. */
  public static float[][] denoise(float[] l, float[] r, double amountDb, final double aggr, double smooth) {
    final double[] prof = profile != null ? profile : autoProfile(l, r);
    final double floorG = Math.pow(10, -amountDb / 20.0), decay = 0.5 + 0.45 * smooth / 100.0;
    final double[] gs = new double[NN / 2 + 1]; java.util.Arrays.fill(gs, 1);
    final double[] g = new double[NN / 2 + 1]; final double fl = floorG, dc = decay;
    return stream(l, r, NN, new Op() { public void frame(double[] lr, double[] li, double[] rr, double[] ri) {
      int h = NN / 2;
      for (int k = 0; k <= h; k++) {
        double p = pw(lr, li, rr, ri, k) + 1e-18, x = 1 - aggr * prof[k] / p;
        g[k] = Math.max(fl, Math.sqrt(Math.max(0, x)));
      }
      for (int k = 0; k <= h; k++) {
        double a = g[Math.max(0, k - 1)], b = g[k], c = g[Math.min(h, k + 1)], f = (a + 2 * b + c) / 4;
        gs[k] = Math.max(f, gs[k] * dc);
      }
      for (int k = 0; k <= h; k++) {
        double gg = gs[k];
        lr[k] *= gg; li[k] *= gg; rr[k] *= gg; ri[k] *= gg;
        if (k > 0 && k < h) { int m = NN - k; lr[m] *= gg; li[m] *= gg; rr[m] *= gg; ri[m] *= gg; }
      }
    } });
  }

  /** Separa lo que esta al centro (voz) del resto. Devuelve {vozL, vozR, restoL, restoR}. */
  public static float[][] separate(final float[] l, final float[] r, final double hard, final double loHz, final double hiHz) {
    final int N = 2048, h = N / 2; final double bin = (double) SR / N;
    final int k0 = (int) Math.round(loHz / bin), k1 = (int) Math.round(hiHz / bin);
    final double[] m = new double[h + 1];
    float[][] v = stream(l, r, N, new Op() { public void frame(double[] lr, double[] li, double[] rr, double[] ri) {
      for (int k = 0; k <= h; k++) {
        double a = Math.hypot(lr[k], li[k]), b = Math.hypot(rr[k], ri[k]);
        if (k < k0 || k > k1 || a + b < 1e-12) { m[k] = 0; continue; }
        double ratio = Math.min(a, b) / (Math.max(a, b) + 1e-12);
        double cos = (lr[k] * rr[k] + li[k] * ri[k]) / (a * b + 1e-12);
        m[k] = Math.pow(ratio * Math.max(0, cos), hard);
      }
      for (int k = 0; k <= h; k++) {
        double mm = (m[Math.max(0, k - 1)] + 2 * m[k] + m[Math.min(h, k + 1)]) / 4;
        double cr = (lr[k] + rr[k]) / 2 * mm, ci = (li[k] + ri[k]) / 2 * mm;
        lr[k] = cr; li[k] = ci; rr[k] = cr; ri[k] = ci;
        if (k > 0 && k < h) { int j = N - k; lr[j] = cr; li[j] = -ci; rr[j] = cr; ri[j] = -ci; }
      }
    } });
    float[] rl = new float[l.length], rrr = new float[l.length];
    for (int i = 0; i < l.length; i++) { rl[i] = l[i] - v[0][i]; rrr[i] = r[i] - v[1][i]; }
    return new float[][]{v[0], v[1], rl, rrr};
  }
}
