package com.olproducciones.editor;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import static com.olproducciones.editor.Pcm.*;

/** Formatos de guardado extra: FLAC, AIFF, AAC suelto (ADTS) y Opus. Todo estereo 44100 Hz, 16 bits (Opus a 48000). */
public class Formats {
  static final int SR = Dsp.SR;

  // ---------------- FLAC (codificador propio, predictores fijos + Rice) ----------------
  static class Bits {
    byte[] b = new byte[1 << 16]; int n; long acc; int nb;
    void put(long v, int bits) { // bits <= 32
      for (int i = bits - 1; i >= 0; i--) { acc = (acc << 1) | ((v >> i) & 1); if (++nb == 8) { flushByte(); } }
    }
    void flushByte() { if (n == b.length) b = Arrays.copyOf(b, n * 2); b[n++] = (byte) acc; acc = 0; nb = 0; }
    void align() { while (nb != 0) put(0, 1); }
    void unary(int q) { for (int i = 0; i < q; i++) put(0, 1); put(1, 1); }
  }
  static int crc8(byte[] d, int len) { int c = 0; for (int i = 0; i < len; i++) { c ^= d[i] & 0xFF; for (int k = 0; k < 8; k++) c = (c & 0x80) != 0 ? ((c << 1) ^ 0x07) & 0xFF : (c << 1) & 0xFF; } return c; }
  static int crc16(byte[] d, int len) { int c = 0; for (int i = 0; i < len; i++) { c ^= (d[i] & 0xFF) << 8; for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? ((c << 1) ^ 0x8005) & 0xFFFF : (c << 1) & 0xFFFF; } return c; }

  static void flacSub(Bits w, int[] x, int n) {
    int best = -1; long bestCost = Long.MAX_VALUE; int bestK = 0; int[] res = new int[n]; int[] tmp = new int[n];
    if (n >= 5) {
      for (int order = 0; order <= 4; order++) {
        for (int i = order; i < n; i++) {
          int v;
          switch (order) {
            case 0: v = x[i]; break;
            case 1: v = x[i] - x[i - 1]; break;
            case 2: v = x[i] - 2 * x[i - 1] + x[i - 2]; break;
            case 3: v = x[i] - 3 * x[i - 1] + 3 * x[i - 2] - x[i - 3]; break;
            default: v = x[i] - 4 * x[i - 1] + 6 * x[i - 2] - 4 * x[i - 3] + x[i - 4];
          }
          tmp[i] = v;
        }
        long sum = 0; for (int i = order; i < n; i++) { int v = tmp[i]; sum += v < 0 ? -(long) v * 2 - 1 : (long) v * 2; }
        double mean = (double) sum / Math.max(1, n - order); int k0 = mean < 1 ? 0 : (int) Math.floor(Math.log(mean) / Math.log(2));
        for (int k = Math.max(0, k0 - 1); k <= Math.min(14, k0 + 1); k++) {
          long cost = 0; for (int i = order; i < n; i++) { int v = tmp[i]; long u = v < 0 ? -(long) v * 2 - 1 : (long) v * 2; cost += (u >> k) + 1 + k; }
          cost += (long) order * 16;
          if (cost < bestCost) { bestCost = cost; best = order; bestK = k; System.arraycopy(tmp, 0, res, 0, n); }
        }
      }
    }
    if (best < 0 || bestCost > (long) n * 16) { // verbatim
      w.put(0, 1); w.put(1, 6); w.put(0, 1);
      for (int i = 0; i < n; i++) w.put(x[i] & 0xFFFF, 16);
      return;
    }
    w.put(0, 1); w.put(8 | best, 6); w.put(0, 1);
    for (int i = 0; i < best; i++) w.put(x[i] & 0xFFFF, 16);
    w.put(0, 2); w.put(0, 4); w.put(bestK, 4);
    for (int i = best; i < n; i++) { int v = res[i]; long u = v < 0 ? -(long) v * 2 - 1 : (long) v * 2; w.unary((int) (u >> bestK)); if (bestK > 0) w.put(u & ((1L << bestK) - 1), bestK); }
  }

  public static void writeFlac(OutputStream os, int[] d) throws IOException {
    BufferedOutputStream o = new BufferedOutputStream(os, 1 << 16);
    final int BS = 4096; long total = d.length;
    ByteBuffer h = ByteBuffer.allocate(4 + 4 + 34); // fLaC + cabecera de bloque + STREAMINFO
    h.put("fLaC".getBytes()); h.put((byte) 0x80); h.put((byte) 0); h.put((byte) 0); h.put((byte) 34);
    h.putShort((short) BS).putShort((short) BS).put(new byte[6]); // tamanos de trama desconocidos
    long packed = ((long) SR << 44) | (1L << 41) | (15L << 36) | (total & 0xFFFFFFFFFL); // tasa 20 bits, canales-1 3 bits, bits-1 5 bits, muestras 36 bits
    h.putLong(packed); h.put(new byte[16]); // MD5 desconocido
    o.write(h.array());
    int[] l = new int[BS], r = new int[BS]; long frame = 0;
    for (int p = 0; p < d.length; p += BS, frame++) {
      int n = Math.min(BS, d.length - p);
      for (int i = 0; i < n; i++) { l[i] = L(d[p + i]); r[i] = R(d[p + i]); }
      Bits w = new Bits();
      w.put(0xFFF8, 16); // sincronia + tamano fijo
      w.put(n == BS ? 12 : 7, 4); w.put(9, 4); // tamano de bloque, 44100
      w.put(1, 4); w.put(4, 3); w.put(0, 1); // 2 canales independientes, 16 bits
      long fn = frame; // numero de trama en UTF-8
      if (fn < 0x80) w.put(fn, 8);
      else if (fn < 0x800) { w.put(0xC0 | (fn >> 6), 8); w.put(0x80 | (fn & 0x3F), 8); }
      else if (fn < 0x10000) { w.put(0xE0 | (fn >> 12), 8); w.put(0x80 | ((fn >> 6) & 0x3F), 8); w.put(0x80 | (fn & 0x3F), 8); }
      else if (fn < 0x200000) { w.put(0xF0 | (fn >> 18), 8); w.put(0x80 | ((fn >> 12) & 0x3F), 8); w.put(0x80 | ((fn >> 6) & 0x3F), 8); w.put(0x80 | (fn & 0x3F), 8); }
      else { w.put(0xF8 | (fn >> 24), 8); w.put(0x80 | ((fn >> 18) & 0x3F), 8); w.put(0x80 | ((fn >> 12) & 0x3F), 8); w.put(0x80 | ((fn >> 6) & 0x3F), 8); w.put(0x80 | (fn & 0x3F), 8); }
      if (n != BS) w.put(n - 1, 16);
      w.align(); w.put(crc8(w.b, w.n), 8);
      flacSub(w, l, n); flacSub(w, r, n); w.align();
      int c = crc16(w.b, w.n); w.put(c, 16);
      o.write(w.b, 0, w.n);
    }
    o.flush();
  }

  // ---------------- AIFF ----------------
  public static void writeAiff(OutputStream os, int[] d) throws IOException {
    BufferedOutputStream o = new BufferedOutputStream(os, 1 << 16);
    int bytes = d.length * 4;
    ByteBuffer h = ByteBuffer.allocate(54); // big endian por defecto
    h.put("FORM".getBytes()).putInt(4 + 26 + 8 + 8 + bytes).put("AIFF".getBytes());
    h.put("COMM".getBytes()).putInt(18).putShort((short) 2).putInt(d.length).putShort((short) 16)
        .put(new byte[]{0x40, 0x0E, (byte) 0xAC, 0x44, 0, 0, 0, 0, 0, 0}); // 44100 Hz en coma flotante de 80 bits
    h.put("SSND".getBytes()).putInt(8 + bytes).putInt(0).putInt(0);
    o.write(h.array());
    byte[] buf = new byte[1 << 15];
    for (int p = 0; p < d.length; ) {
      int n = Math.min(buf.length / 4, d.length - p);
      for (int i = 0; i < n; i++) { int l = L(d[p + i]), r = R(d[p + i]); buf[4 * i] = (byte) (l >> 8); buf[4 * i + 1] = (byte) l; buf[4 * i + 2] = (byte) (r >> 8); buf[4 * i + 3] = (byte) r; }
      o.write(buf, 0, n * 4); p += n;
    }
    o.flush();
  }

  // ---------------- AAC suelto (ADTS) ----------------
  static byte[] adts(int frameLen) {
    int len = frameLen + 7, prof = 1, sfi = 4, ch = 2; // LC, 44100, estereo
    return new byte[]{(byte) 0xFF, (byte) 0xF1, (byte) ((prof << 6) | (sfi << 2) | (ch >> 2)), (byte) (((ch & 3) << 6) | (len >> 11)),
        (byte) ((len >> 3) & 0xFF), (byte) (((len & 7) << 5) | 0x1F), (byte) 0xFC};
  }
  public static void writeAacAdts(OutputStream os, int[] d) throws Exception {
    Media.Aac a = Media.encodeAac(d);
    BufferedOutputStream o = new BufferedOutputStream(os, 1 << 16);
    for (byte[] f : a.frames) { o.write(adts(f.length)); o.write(f); }
    o.flush();
  }

  // ---------------- Opus (MediaCodec + contenedor Ogg, Android 10 o mas) ----------------
  static int[] to48k(int[] d) {
    int n = (int) ((long) d.length * 48000 / SR); int[] o = new int[n];
    for (int i = 0; i < n; i++) {
      double t = (double) i * SR / 48000; int i1 = (int) t; double f = t - i1;
      int i0 = Math.max(0, i1 - 1), i2 = Math.min(d.length - 1, i1 + 1), i3 = Math.min(d.length - 1, i1 + 2); i1 = Math.min(d.length - 1, i1);
      int[] sh = {16, 0}; int out = 0;
      for (int ch = 0; ch < 2; ch++) {
        double p0 = ch == 0 ? L(d[i0]) : R(d[i0]), p1 = ch == 0 ? L(d[i1]) : R(d[i1]), p2 = ch == 0 ? L(d[i2]) : R(d[i2]), p3 = ch == 0 ? L(d[i3]) : R(d[i3]);
        double v = p1 + 0.5 * f * (p2 - p0 + f * (2 * p0 - 5 * p1 + 4 * p2 - p3 + f * (3 * (p1 - p2) + p3 - p0)));
        int q = clip16(v); if (ch == 0) out = q << 16; else out |= (q & 0xFFFF);
      }
      o[i] = out;
    }
    return o;
  }
  public static void saveOpus(Context cx, Uri u, int[] d44) throws Exception {
    if (android.os.Build.VERSION.SDK_INT < 29) throw new Exception("Opus necesita Android 10 o más");
    int[] d = to48k(d44);
    Media.Aac a = Media.encodeCodec(d, "audio/opus", 48000, 128000);
    ParcelFileDescriptor pfd = cx.getContentResolver().openFileDescriptor(u, "rw");
    try {
      MediaMuxer mx = new MediaMuxer(pfd.getFileDescriptor(), 4 /* MUXER_OUTPUT_OGG */);
      int t = mx.addTrack(a.fmt); mx.start(); Media.writeAudioFrames(mx, t, a); mx.stop(); mx.release();
    } finally { pfd.close(); }
  }
}
