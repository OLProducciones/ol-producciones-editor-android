package com.olproducciones.editor;

import java.io.*;

/** Lee un WAV PCM de 16 bits (el que entrega la voz de Android) y lo deja en mono a 44100 Hz. */
public class WavReader {
  static int le32(byte[] b, int o) { return (b[o] & 255) | (b[o + 1] & 255) << 8 | (b[o + 2] & 255) << 16 | (b[o + 3] & 255) << 24; }
  static int le16(byte[] b, int o) { return (b[o] & 255) | (b[o + 1] & 255) << 8; }

  public static int[] read(File f) throws IOException {
    byte[] b = new byte[(int) f.length()];
    try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(b); }
    if (b.length < 44 || b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F') throw new IOException("Archivo de voz no válido");
    int ch = 1, sr = 22050, bits = 16, p = 12, dataOff = -1, dataLen = 0;
    while (p + 8 <= b.length) {
      String id = new String(b, p, 4, "ISO-8859-1"); int sz = le32(b, p + 4);
      if (id.equals("fmt ")) { ch = le16(b, p + 10); sr = le32(b, p + 12); bits = le16(b, p + 22); }
      else if (id.equals("data")) { dataOff = p + 8; dataLen = (sz < 0 || dataOff + sz > b.length) ? b.length - dataOff : sz; break; }
      if (sz < 0) break; p += 8 + sz + (sz & 1);
    }
    if (dataOff < 0 || bits != 16 || ch < 1) throw new IOException("Formato de voz no compatible");
    int frames = dataLen / (2 * ch); int[] st = new int[frames];
    for (int i = 0; i < frames; i++) {
      int l = (short) le16(b, dataOff + 2 * (i * ch)), r = ch > 1 ? (short) le16(b, dataOff + 2 * (i * ch + 1)) : l;
      st[i] = Pcm.pack(l, r);
    }
    return Pcm.resamplePacked(st, sr);
  }
}
