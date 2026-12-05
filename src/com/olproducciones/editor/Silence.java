package com.olproducciones.editor;

/** Deteccion y recorte de silencios sobre audio estereo empaquetado (L alto, R bajo). */
public class Silence {
  static final int FR = 441; // 10 ms a 44100 Hz

  /** Nivel en dB de cada bloque de 10 ms (ultimo bloque parcial incluido). */
  static double[] levels(int[] d, int a, int b) {
    int nf = (b - a + FR - 1) / FR; double[] lv = new double[nf];
    for (int f = 0; f < nf; f++) {
      int s = a + f * FR, e = Math.min(b, s + FR); double acc = 0;
      for (int i = s; i < e; i++) { double l = Pcm.L(d[i]), r = Pcm.R(d[i]); acc += (l * l + r * r) / 2; }
      double rms = Math.sqrt(acc / Math.max(1, e - s)) / 32768.0;
      lv[f] = rms <= 1e-9 ? -200 : 20 * Math.log10(rms);
    }
    return lv;
  }
  /** Muestras de silencio al principio de [a,b) menos el margen que se conserva. -1 si todo es silencio. */
  static int leadingCut(int[] d, int a, int b, double thr, int keepSamples) {
    double[] lv = levels(d, a, b); int f = 0;
    while (f < lv.length && lv[f] < thr) f++;
    if (f == lv.length) return -1;
    return Math.max(0, Math.min(f * FR, b - a) - keepSamples);
  }
  static int trailingCut(int[] d, int a, int b, double thr, int keepSamples) {
    double[] lv = levels(d, a, b); int f = lv.length - 1;
    while (f >= 0 && lv[f] < thr) f--;
    if (f < 0) return -1;
    int endOfSound = Math.min(b - a, (f + 1) * FR);
    return Math.max(0, (b - a) - endOfSound - keepSamples);
  }
  /** Acorta cada silencio de al menos minSamples a keepSamples. res[0]=audio nuevo, cuenta en res_count. */
  static int[] truncate(int[] d, int a, int b, double thr, int minSamples, int keepSamples, int[] stats) {
    double[] lv = levels(d, a, b); int nf = lv.length;
    int minF = Math.max(1, (minSamples + FR - 1) / FR);
    int[] out = new int[d.length]; int o = 0;
    System.arraycopy(d, 0, out, 0, a); o = a;
    int found = 0, removed = 0, f = 0;
    while (f < nf) {
      if (lv[f] >= thr) { int s = a + f * FR, e = Math.min(b, s + FR); System.arraycopy(d, s, out, o, e - s); o += e - s; f++; continue; }
      int g = f; while (g < nf && lv[g] < thr) g++;
      int s = a + f * FR, e = Math.min(b, a + g * FR), len = e - s;
      if (g - f >= minF && len > keepSamples) {
        int h1 = keepSamples / 2, h2 = keepSamples - h1;
        System.arraycopy(d, s, out, o, h1); o += h1;
        System.arraycopy(d, e - h2, out, o, h2); o += h2;
        found++; removed += len - keepSamples;
      } else { System.arraycopy(d, s, out, o, len); o += len; }
      f = g;
    }
    System.arraycopy(d, b, out, o, d.length - b); o += d.length - b;
    if (stats != null) { stats[0] = found; stats[1] = removed; }
    return java.util.Arrays.copyOf(out, o);
  }
}
