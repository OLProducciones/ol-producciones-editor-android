package com.olproducciones.editor;

/** Mezcla de voz con musica, con bajada automatica de la musica cuando habla la voz (ducking). */
public class Mixer {
  public static class Params {
    public double voiceDb = 0, musicDb = -6, duckDb = 15, thrDb = -45, attackMs = 60, holdMs = 400, releaseMs = 700;
    public double introS = 0, outroS = 0, fadeS = 2;
    public boolean duck = true, loop = true;
  }
  public static class Result { public int[] data; public boolean scaled; public double duckedPct; public double scale = 1; }

  static double db(double d) { return Math.pow(10, d / 20.0); }

  /** maxFrames > 0: solo las primeras maxFrames muestras (vista previa). */
  public static Result mix(int[] voice, int[] music, Params p, int maxFrames) {
    int SR = Dsp.SR;
    int intro = (int) (p.introS * SR), outro = (int) (p.outroS * SR);
    int full = intro + voice.length + outro; int total = maxFrames > 0 ? Math.min(full, maxFrames) : full;
    R r = render(voice, music, p, total, full, intro, 1.0);
    if (r.peak > 32767) { R r2 = render(voice, music, p, total, full, intro, 32000.0 / r.peak); r2.scaled = true; r2.scale = 32000.0 / r.peak; return r2; }
    return r;
  }

  static class R extends Result { double peak; }

  static R render(int[] voice, int[] music, Params p, int total, int full, int intro, double scale) {
    int SR = Dsp.SR; R res = new R(); int[] out = new int[total]; res.data = out;
    double vg = db(p.voiceDb) * scale, mg = db(p.musicDb) * scale, thr = db(p.thrDb);
    double ea = 1 - Math.exp(-1.0 / (0.005 * SR)), er = 1 - Math.exp(-1.0 / (0.05 * SR));
    double aa = 1 - Math.exp(-1.0 / (Math.max(1, p.attackMs) * 0.001 * SR)), ra = 1 - Math.exp(-1.0 / (Math.max(1, p.releaseMs) * 0.001 * SR));
    int holdN = (int) (p.holdMs * SR / 1000.0), hc = 0; double env = 0, d = 0, peak = 0; long duckedN = 0;
    int fadeN = (int) (p.fadeS * SR), fadeStart = full - fadeN;
    boolean hasM = music != null && music.length > 0;
    for (int i = 0; i < total; i++) {
      int vi = i - intro, vL = 0, vR = 0;
      if (vi >= 0 && vi < voice.length) { vL = Pcm.L(voice[vi]); vR = Pcm.R(voice[vi]); }
      double lvl = Math.max(Math.abs(vL), Math.abs(vR)) / 32768.0;
      env += (lvl - env) * (lvl > env ? ea : er);
      boolean speaking = env > thr; if (speaking) hc = holdN; else if (hc > 0) hc--;
      double target = (p.duck && (speaking || hc > 0)) ? 1 : 0;
      d += (target - d) * (target > d ? aa : ra);
      if (d > 0.5) duckedN++;
      double f = 1; if (fadeN > 0 && i > fadeStart) f = Math.max(0, 1 - (double) (i - fadeStart) / fadeN);
      double mL = 0, mR = 0;
      if (hasM) {
        int mi = p.loop ? i % music.length : i;
        if (mi < music.length) { mL = Pcm.L(music[mi]); mR = Pcm.R(music[mi]); }
      }
      double mgain = mg * f * (d > 1e-4 ? db(-p.duckDb * d) : 1);
      double oL = vL * vg + mL * mgain, oR = vR * vg + mR * mgain;
      peak = Math.max(peak, Math.max(Math.abs(oL), Math.abs(oR)));
      out[i] = Pcm.pack(Pcm.clip16(oL), Pcm.clip16(oR));
    }
    res.peak = peak; res.duckedPct = total > 0 ? 100.0 * duckedN / total : 0; return res;
  }
}
