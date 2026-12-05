package com.olproducciones.editor;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.*;

/** Crea un video MP4 (H.264 + AAC) con fotos fijas, fundido opcional y un audio. Sin librerias externas. */
public class VideoMaker {
  public interface Cb { boolean cancelled(); void progress(int pct); }

  static class Yuv { byte[] y, u, v; }

  /** Dimensiones soportadas: devuelve true si el codificador H.264 del telefono acepta ese tamano. */
  public static boolean sizeOk(int w, int h, int fps) {
    try {
      MediaCodecList l = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
      for (MediaCodecInfo ci : l.getCodecInfos()) {
        if (!ci.isEncoder()) continue;
        for (String t : ci.getSupportedTypes()) if (t.equalsIgnoreCase("video/avc")) {
          MediaCodecInfo.VideoCapabilities vc = ci.getCapabilitiesForType(t).getVideoCapabilities();
          if (vc != null && vc.isSizeSupported(w, h) && vc.areSizeAndRateSupported(w, h, fps)) return true;
        }
      }
    } catch (Throwable e) {}
    return false;
  }

  static Yuv loadPhoto(Context cx, Uri u, int W, int H) throws Exception {
    ContentResolver cr = cx.getContentResolver();
    BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
    try (InputStream in = cr.openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
    if (o.outWidth <= 0) throw new Exception("No pude leer una foto (formato no compatible).");
    int s = 1; while (o.outWidth / (s * 2) >= W && o.outHeight / (s * 2) >= H) s *= 2;
    o = new BitmapFactory.Options(); o.inSampleSize = s;
    Bitmap bm;
    try (InputStream in = cr.openInputStream(u)) { bm = BitmapFactory.decodeStream(in, null, o); }
    if (bm == null) throw new Exception("No pude abrir una foto.");
    int rot = 0;
    try (InputStream in = cr.openInputStream(u)) {
      int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
      rot = ori == 6 ? 90 : ori == 3 ? 180 : ori == 8 ? 270 : 0;
    } catch (Throwable e) {}
    if (rot != 0) { Matrix m = new Matrix(); m.postRotate(rot); Bitmap r = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true); bm.recycle(); bm = r; }
    Bitmap frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(frame); c.drawColor(Color.BLACK);
    float sc = Math.min((float) W / bm.getWidth(), (float) H / bm.getHeight()); float dw = bm.getWidth() * sc, dh = bm.getHeight() * sc;
    Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    c.drawBitmap(bm, null, new RectF((W - dw) / 2, (H - dh) / 2, (W + dw) / 2, (H + dh) / 2), p); bm.recycle();
    int[] px = new int[W * H]; frame.getPixels(px, 0, W, 0, 0, W, H); frame.recycle();
    Yuv r = new Yuv(); r.y = new byte[W * H]; r.u = new byte[(W / 2) * (H / 2)]; r.v = new byte[(W / 2) * (H / 2)];
    for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) {
      int c0 = px[j * W + i], R = (c0 >> 16) & 255, G = (c0 >> 8) & 255, B = c0 & 255;
      r.y[j * W + i] = (byte) (16 + ((66 * R + 129 * G + 25 * B + 128) >> 8));
    }
    for (int j = 0; j < H / 2; j++) for (int i = 0; i < W / 2; i++) {
      int R = 0, G = 0, B = 0;
      for (int dj = 0; dj < 2; dj++) for (int di = 0; di < 2; di++) { int c0 = px[(2 * j + dj) * W + 2 * i + di]; R += (c0 >> 16) & 255; G += (c0 >> 8) & 255; B += c0 & 255; }
      R /= 4; G /= 4; B /= 4;
      r.u[j * (W / 2) + i] = (byte) (128 + ((-38 * R - 74 * G + 112 * B + 128) >> 8));
      r.v[j * (W / 2) + i] = (byte) (128 + ((112 * R - 94 * G - 18 * B + 128) >> 8));
    }
    return r;
  }

  static byte[] blend(byte[] a, byte[] b, int alpha256) {
    byte[] o = new byte[a.length]; int ia = 256 - alpha256;
    for (int i = 0; i < o.length; i++) o[i] = (byte) ((((a[i] & 255) * ia) + ((b[i] & 255) * alpha256)) >> 8);
    return o;
  }

  static void fillPlane(Image.Plane pl, byte[] src, int w, int h) {
    ByteBuffer bb = pl.getBuffer(); int rs = pl.getRowStride(), ps = pl.getPixelStride(), lim = bb.limit();
    if (ps == 1 && rs == w && lim >= w * h) { bb.position(0); bb.put(src, 0, w * h); return; }
    for (int j = 0; j < h; j++) {
      if (ps == 1) { int off = j * rs; if (off + w <= lim) { bb.position(off); bb.put(src, j * w, w); } }
      else for (int i = 0; i < w; i++) { int idx = j * rs + i * ps; if (idx < lim) bb.put(idx, src[j * w + i]); }
    }
  }

  /** photos en orden. audio: 44100 Hz estereo empaquetado. totalSec: duracion del video. */
  public static void make(Context cx, List<Uri> photos, int[] audio, Uri out, int W, int H, int fps, double perPhoto, double fadeSec, int bitrate, Cb cb) throws Exception {
    int n = photos.size(); if (n == 0) throw new Exception("No hay fotos.");
    double total = perPhoto * n; int totalSamples = (int) Math.round(total * Dsp.SR);
    int[] au = new int[totalSamples]; System.arraycopy(audio, 0, au, 0, Math.min(audio.length, totalSamples));
    int fade = Math.min(totalSamples, Dsp.SR / 50); for (int i = 0; i < fade; i++) { double g = (double) i / fade; int k = totalSamples - 1 - i; au[k] = Pcm.pack((int) (Pcm.L(au[k]) * g), (int) (Pcm.R(au[k]) * g)); }
    Media.Aac aac = Media.encodeAac(au);
    int frames = (int) Math.ceil(total * fps);
    MediaFormat f = MediaFormat.createVideoFormat("video/avc", W, H);
    f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
    f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate); f.setInteger(MediaFormat.KEY_FRAME_RATE, fps); f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
    MediaCodec enc = MediaCodec.createEncoderByType("video/avc"); enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); enc.start();
    ParcelFileDescriptor pfd = cx.getContentResolver().openFileDescriptor(out, "rw");
    MediaMuxer mx = null; boolean started = false, muxerOk = false;
    try {
      mx = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
      int vt = -1, at = -1, ai = 0; MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo(), ab = new MediaCodec.BufferInfo();
      Yuv cur = null, nxt = null; int curIdx = -1, nxtIdx = -1; int fed = 0; boolean eosSent = false, done = false; int lastPct = -1; int guard = 0;
      while (!done) {
        if (cb != null && cb.cancelled()) throw new Exception("Cancelado.");
        if (!eosSent) {
          int ii = enc.dequeueInputBuffer(5000);
          if (ii >= 0) {
            if (fed >= frames) { enc.queueInputBuffer(ii, 0, 0, (long) fed * 1000000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosSent = true; }
            else {
              double t = (double) fed / fps; int pi = Math.min(n - 1, (int) (t / perPhoto));
              if (pi != curIdx) { if (pi == nxtIdx) { cur = nxt; } else cur = loadPhoto(cx, photos.get(pi), W, H); curIdx = pi; nxt = null; nxtIdx = -1; }
              byte[] Y = cur.y, U = cur.u, V = cur.v;
              double start = (pi + 1) * perPhoto - fadeSec;
              if (fadeSec > 0 && pi < n - 1 && t >= start) {
                if (nxtIdx != pi + 1) { nxt = loadPhoto(cx, photos.get(pi + 1), W, H); nxtIdx = pi + 1; }
                int al = (int) Math.min(256, Math.max(0, (t - start) / fadeSec * 256));
                Y = blend(cur.y, nxt.y, al); U = blend(cur.u, nxt.u, al); V = blend(cur.v, nxt.v, al);
              }
              Image img = enc.getInputImage(ii);
              if (img == null) throw new Exception("Este teléfono no permite escribir fotos en su codificador de video (formato de color distinto).");
              Image.Plane[] pl = img.getPlanes();
              fillPlane(pl[0], Y, W, H); fillPlane(pl[1], U, W / 2, H / 2); fillPlane(pl[2], V, W / 2, H / 2);
              enc.queueInputBuffer(ii, 0, W * H * 3 / 2, (long) fed * 1000000L / fps, 0); fed++;
              int pct = (int) (100L * fed / frames); if (pct != lastPct && cb != null) { lastPct = pct; cb.progress(pct); }
            }
          }
        }
        int oi = enc.dequeueOutputBuffer(bi, eosSent ? 10000 : 0);
        while (oi >= 0 || oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          guard = 0;
          if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            vt = mx.addTrack(enc.getOutputFormat()); at = mx.addTrack(aac.fmt); mx.start(); started = true;
          } else {
            ByteBuffer ob = enc.getOutputBuffer(oi);
            if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0 && started) {
              while (ai < aac.frames.size() && aac.pts.get(ai) <= bi.presentationTimeUs) {
                byte[] b = aac.frames.get(ai); ab.set(0, b.length, aac.pts.get(ai), 0); mx.writeSampleData(at, ByteBuffer.wrap(b), ab); ai++;
              }
              ob.position(bi.offset); ob.limit(bi.offset + bi.size); mx.writeSampleData(vt, ob, bi);
            }
            boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            enc.releaseOutputBuffer(oi, false);
            if (eos) { done = true; break; }
          }
          oi = enc.dequeueOutputBuffer(bi, 0);
        }
        if (!done && eosSent && oi == MediaCodec.INFO_TRY_AGAIN_LATER && ++guard > 600) throw new Exception("El codificador de video no terminó.");
      }
      if (!started) throw new Exception("No se generó video.");
      while (ai < aac.frames.size()) { byte[] b = aac.frames.get(ai); ab.set(0, b.length, aac.pts.get(ai), 0); mx.writeSampleData(at, ByteBuffer.wrap(b), ab); ai++; }
      mx.stop(); muxerOk = true;
    } finally {
      try { enc.stop(); } catch (Throwable e) {} try { enc.release(); } catch (Throwable e) {}
      try { if (mx != null) mx.release(); } catch (Throwable e) {}
      try { pfd.close(); } catch (Throwable e) {}
      if (!muxerOk) { try { android.provider.DocumentsContract.deleteDocument(cx.getContentResolver(), out); } catch (Throwable e) {} }
    }
  }
}
