package javax.sound.sampled;
import java.util.*;
/** Version minima para Android: la usa la libreria de MP3 solo para describir el formato. */
public class AudioFormat {
  public static class Encoding {
    public static final Encoding PCM_SIGNED = new Encoding("PCM_SIGNED");
    private final String n;
    public Encoding(String n) { this.n = n; }
    public String toString() { return n; }
    public boolean equals(Object o) { return o instanceof Encoding && ((Encoding) o).n.equals(n); }
    public int hashCode() { return n.hashCode(); }
  }
  private final Encoding enc; private final float rate; private final int bits, ch, fs; private final float fr; private final boolean big;
  private final Map<String, Object> props;
  public AudioFormat(float sampleRate, int sampleSizeInBits, int channels, boolean signed, boolean bigEndian) {
    this(Encoding.PCM_SIGNED, sampleRate, sampleSizeInBits, channels, channels * sampleSizeInBits / 8, sampleRate, bigEndian, null);
  }
  public AudioFormat(Encoding e, float sampleRate, int bits, int channels, int frameSize, float frameRate, boolean bigEndian) {
    this(e, sampleRate, bits, channels, frameSize, frameRate, bigEndian, null);
  }
  public AudioFormat(Encoding e, float sampleRate, int bits, int channels, int frameSize, float frameRate, boolean bigEndian, Map<String, Object> p) {
    enc = e; rate = sampleRate; this.bits = bits; ch = channels; fs = frameSize; fr = frameRate; big = bigEndian;
    props = p == null ? new HashMap<String, Object>() : new HashMap<String, Object>(p);
  }
  public Encoding getEncoding() { return enc; }
  public float getSampleRate() { return rate; }
  public int getSampleSizeInBits() { return bits; }
  public int getChannels() { return ch; }
  public int getFrameSize() { return fs; }
  public float getFrameRate() { return fr; }
  public boolean isBigEndian() { return big; }
  public Map<String, Object> properties() { return Collections.unmodifiableMap(props); }
}
