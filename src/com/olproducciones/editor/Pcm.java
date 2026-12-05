package com.olproducciones.editor;

import java.util.*;

/** Audio estereo: cada muestra es un int con izquierda (16 bits altos) y derecha (16 bits bajos). */
public class Pcm {
  static final int SR = Dsp.SR;
  public static int pack(int l, int r) { return (l << 16) | (r & 0xFFFF); }
  public static int L(int v) { return (short) (v >> 16); }
  public static int R(int v) { return (short) v; }
  public static int clip16(double v) { return (int) Math.max(-32768, Math.min(32767, Math.round(v))); }

  public static class IntList {
    int[] a = new int[1 << 16]; int n;
    void add(int v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    void add(int[] s, int len) { while (n + len > a.length) a = Arrays.copyOf(a, a.length * 2); System.arraycopy(s, 0, a, n, len); n += len; }
    int[] toArray() { return Arrays.copyOf(a, n); }
  }

  /** Pasa de sr Hz a 44100 Hz (interpolacion lineal), en estereo empaquetado. */
  public static int[] resamplePacked(int[] d, int sr) {
    if (sr == SR) return d;
    int m = (int) ((long) d.length * SR / sr); int[] r = new int[m];
    for (int i = 0; i < m; i++) {
      double p = (double) i * sr / SR; int k = (int) p; double fr = p - k;
      int v0 = k < d.length ? d[k] : 0, v1 = k + 1 < d.length ? d[k + 1] : v0;
      r[i] = pack(clip16(L(v0) + (L(v1) - L(v0)) * fr), clip16(R(v0) + (R(v1) - R(v0)) * fr));
    }
    return r;
  }

}
