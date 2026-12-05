package com.olproducciones.editor;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.*;
import java.util.*;
import static com.olproducciones.editor.Pcm.*;
import com.olproducciones.editor.Pcm.IntList;
import de.sciss.jump3r.lowlevel.LameEncoder;
import javax.sound.sampled.AudioFormat;

/** Leer, convertir y guardar audio y video. */
public class Media {
  static final int SR = Dsp.SR;

  public interface Progress { void p(String s); }

  public static class ShortList {
    short[] a = new short[1 << 16]; int n;
    void add(short v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    void add(short[] s, int len) { while (n + len > a.length) a = Arrays.copyOf(a, a.length * 2); System.arraycopy(s, 0, a, n, len); n += len; }
    short[] toArray() { return Arrays.copyOf(a, n); }
  }

  /** Decodifica el audio de cualquier archivo de audio o video a mono 44100 Hz. */
  public static int[] decode(Context cx, Uri u) throws Exception {
    MediaExtractor ex = new MediaExtractor();
    ex.setDataSource(cx, u, null);
    int ti = -1; MediaFormat f = null; String mime = null;
    for (int i = 0; i < ex.getTrackCount(); i++) {
      MediaFormat fm = ex.getTrackFormat(i); String m = fm.getString(MediaFormat.KEY_MIME);
      if (m != null && m.startsWith("audio/")) { ti = i; f = fm; mime = m; break; }
    }
    if (ti < 0) { ex.release(); throw new Exception("Ese archivo no tiene audio."); }
    ex.selectTrack(ti);
    MediaCodec c = MediaCodec.createDecoderByType(mime);
    c.configure(f, null, null, 0); c.start();
    int ch = f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
    int sr = f.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? f.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
    IntList out = new IntList();
    MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
    boolean inDone = false, outDone = false; int guard = 0;
    while (!outDone) {
      if (!inDone) {
        int ii = c.dequeueInputBuffer(10000);
        if (ii >= 0) {
          ByteBuffer ib = c.getInputBuffer(ii);
          int n = ex.readSampleData(ib, 0);
          if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
          else { c.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0); ex.advance(); }
        }
      }
      int oi = c.dequeueOutputBuffer(bi, 10000);
      if (oi >= 0) {
        guard = 0;
        ByteBuffer ob = c.getOutputBuffer(oi);
        ob.position(bi.offset); ob.limit(bi.offset + bi.size);
        ShortBuffer sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        short[] tmp = new short[sb.remaining()]; sb.get(tmp);
        if (ch <= 1) for (int i = 0; i < tmp.length; i++) out.add(pack(tmp[i], tmp[i]));
        else for (int i = 0; i + ch <= tmp.length; i += ch) out.add(pack(tmp[i], tmp[i + 1]));
        c.releaseOutputBuffer(oi, false);
        if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
      } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        MediaFormat nf = c.getOutputFormat();
        if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sr = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE);
      } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone && ++guard > 300) break;
    }
    c.stop(); c.release(); ex.release();
    return resamplePacked(out.toArray(), sr);
  }

  public static void writeWav(OutputStream os, int[] d) throws IOException {
    BufferedOutputStream o = new BufferedOutputStream(os, 1 << 16);
    int bytes = d.length * 4;
    ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    h.put("RIFF".getBytes()).putInt(36 + bytes).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16)
        .putShort((short) 1).putShort((short) 2).putInt(SR).putInt(SR * 4).putShort((short) 4).putShort((short) 16)
        .put("data".getBytes()).putInt(bytes);
    o.write(h.array());
    byte[] buf = new byte[1 << 15];
    for (int p = 0; p < d.length; ) {
      int n = Math.min(buf.length / 4, d.length - p);
      for (int i = 0; i < n; i++) { int l = L(d[p + i]), r = R(d[p + i]); buf[4 * i] = (byte) l; buf[4 * i + 1] = (byte) (l >> 8); buf[4 * i + 2] = (byte) r; buf[4 * i + 3] = (byte) (r >> 8); }
      o.write(buf, 0, n * 4); p += n;
    }
    o.flush();
  }

  public static void writeMp3(OutputStream os, int[] d, int kbps) throws IOException {
    LameEncoder e = new LameEncoder(new AudioFormat(SR, 16, 2, true, false), kbps, LameEncoder.CHANNEL_MODE_JOINT_STEREO, LameEncoder.QUALITY_MIDDLE, false);
    byte[] mp3 = new byte[e.getMP3BufferSize()]; int pn = e.getPCMBufferSize(); byte[] pcm = new byte[pn];
    BufferedOutputStream o = new BufferedOutputStream(os, 1 << 16);
    for (int pos = 0; pos < d.length; ) {
      int n = Math.min(pn / 4, d.length - pos);
      for (int i = 0; i < n; i++) { int l = L(d[pos + i]), r = R(d[pos + i]); pcm[4 * i] = (byte) l; pcm[4 * i + 1] = (byte) (l >> 8); pcm[4 * i + 2] = (byte) r; pcm[4 * i + 3] = (byte) (r >> 8); }
      int w = e.encodeBuffer(pcm, 0, n * 4, mp3); if (w > 0) o.write(mp3, 0, w); pos += n;
    }
    int w = e.encodeFinish(mp3); if (w > 0) o.write(mp3, 0, w);
    o.flush();
  }

  // ---------- AAC ----------
  public static class Aac { MediaFormat fmt; List<byte[]> frames = new ArrayList<>(); List<Long> pts = new ArrayList<>(); }

  public static Aac encodeAac(int[] d) throws Exception {
    MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SR, 2);
    f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
    f.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
    f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
    MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
    c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c.start();
    Aac r = new Aac(); MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
    int pos = 0; boolean inDone = false, outDone = false; int guard = 0;
    while (!outDone) {
      if (!inDone) {
        int ii = c.dequeueInputBuffer(10000);
        if (ii >= 0) {
          ByteBuffer ib = c.getInputBuffer(ii); ib.clear();
          int n = Math.min(ib.capacity() / 4, d.length - pos);
          if (n <= 0) { c.queueInputBuffer(ii, 0, 0, (long) pos * 1000000L / SR, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
          else {
            ib.order(ByteOrder.LITTLE_ENDIAN); for (int i = 0; i < n; i++) { ib.putShort((short) L(d[pos + i])); ib.putShort((short) R(d[pos + i])); }
            c.queueInputBuffer(ii, 0, n * 4, (long) pos * 1000000L / SR, 0); pos += n;
          }
        }
      }
      int oi = c.dequeueOutputBuffer(bi, 10000);
      if (oi >= 0) {
        guard = 0;
        ByteBuffer ob = c.getOutputBuffer(oi);
        if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0) {
          byte[] b = new byte[bi.size]; ob.position(bi.offset); ob.limit(bi.offset + bi.size); ob.get(b);
          r.frames.add(b); r.pts.add(bi.presentationTimeUs);
        }
        c.releaseOutputBuffer(oi, false);
        if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
      } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) r.fmt = c.getOutputFormat();
      else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone && ++guard > 300) break;
    }
    c.stop(); c.release();
    if (r.fmt == null) throw new Exception("No se pudo codificar el audio.");
    return r;
  }

  static void writeAudioFrames(MediaMuxer mx, int track, Aac a) {
    MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
    for (int i = 0; i < a.frames.size(); i++) {
      byte[] b = a.frames.get(i); bi.set(0, b.length, a.pts.get(i), 0);
      mx.writeSampleData(track, ByteBuffer.wrap(b), bi);
    }
  }

  public static void saveM4a(Context cx, Uri u, int[] d) throws Exception {
    Aac a = encodeAac(d);
    ParcelFileDescriptor pfd = cx.getContentResolver().openFileDescriptor(u, "rw");
    try {
      MediaMuxer mx = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
      int t = mx.addTrack(a.fmt); mx.start(); writeAudioFrames(mx, t, a); mx.stop(); mx.release();
    } finally { pfd.close(); }
  }

  // ---------- video ----------
  public static double durationSec(Context cx, Uri u) {
    try {
      MediaMetadataRetriever r = new MediaMetadataRetriever(); r.setDataSource(cx, u);
      String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION); r.release();
      return Long.parseLong(s) / 1000.0;
    } catch (Exception e) { return -1; }
  }

  static int rotation(Context cx, Uri u) {
    try {
      MediaMetadataRetriever r = new MediaMetadataRetriever(); r.setDataSource(cx, u);
      String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION); r.release();
      return s == null ? 0 : Integer.parseInt(s);
    } catch (Exception e) { return 0; }
  }

  /** Recorta un video sin recodificar (corta en el cuadro clave anterior al inicio). */
  public static void trimVideo(Context cx, Uri in, Uri out, double startS, double endS) throws Exception {
    MediaExtractor ex = new MediaExtractor(); ex.setDataSource(cx, in, null);
    ParcelFileDescriptor pfd = cx.getContentResolver().openFileDescriptor(out, "rw");
    try {
      MediaMuxer mx = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
      mx.setOrientationHint(rotation(cx, in));
      int n = ex.getTrackCount(); int[] map = new int[n]; Arrays.fill(map, -1); int maxIn = 1 << 20; boolean any = false;
      for (int i = 0; i < n; i++) {
        MediaFormat f = ex.getTrackFormat(i); String m = f.getString(MediaFormat.KEY_MIME);
        if (m != null && (m.startsWith("video/") || m.startsWith("audio/"))) {
          map[i] = mx.addTrack(f); ex.selectTrack(i); any = true;
          if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxIn = Math.max(maxIn, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
        }
      }
      if (!any) throw new Exception("Ese archivo no tiene video ni audio.");
      mx.start();
      long startUs = (long) (startS * 1e6), endUs = endS > 0 ? (long) (endS * 1e6) : Long.MAX_VALUE;
      ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      ByteBuffer buf = ByteBuffer.allocate(maxIn); MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
      long base = -1;
      while (true) {
        buf.clear(); int sz = ex.readSampleData(buf, 0); if (sz < 0) break;
        long t = ex.getSampleTime(); if (t > endUs) break;
        if (base < 0) base = t;
        int ti = ex.getSampleTrackIndex();
        if (ti >= 0 && ti < n && map[ti] >= 0) {
          bi.set(0, sz, Math.max(0, t - base), ex.getSampleFlags());
          mx.writeSampleData(map[ti], buf, bi);
        }
        ex.advance();
      }
      mx.stop(); mx.release();
    } finally { pfd.close(); ex.release(); }
  }

  /** Pone el audio editado como pista de sonido de un video (el video no se recodifica). */
  public static void replaceVideoAudio(Context cx, Uri video, Uri out, int[] audio) throws Exception {
    Aac a = encodeAac(audio);
    MediaExtractor ex = new MediaExtractor(); ex.setDataSource(cx, video, null);
    ParcelFileDescriptor pfd = cx.getContentResolver().openFileDescriptor(out, "rw");
    try {
      int vt = -1; MediaFormat vf = null;
      for (int i = 0; i < ex.getTrackCount(); i++) {
        MediaFormat f = ex.getTrackFormat(i); String m = f.getString(MediaFormat.KEY_MIME);
        if (m != null && m.startsWith("video/")) { vt = i; vf = f; break; }
      }
      if (vt < 0) throw new Exception("Ese archivo no tiene video.");
      MediaMuxer mx = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
      mx.setOrientationHint(rotation(cx, video));
      int tv = mx.addTrack(vf), ta = mx.addTrack(a.fmt); mx.start();
      ex.selectTrack(vt);
      int maxIn = Math.max(1 << 20, vf.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? vf.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0);
      ByteBuffer buf = ByteBuffer.allocate(maxIn); MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
      while (true) {
        buf.clear(); int sz = ex.readSampleData(buf, 0); if (sz < 0) break;
        bi.set(0, sz, ex.getSampleTime(), ex.getSampleFlags()); mx.writeSampleData(tv, buf, bi); ex.advance();
      }
      writeAudioFrames(mx, ta, a);
      mx.stop(); mx.release();
    } finally { pfd.close(); ex.release(); }
  }
}
