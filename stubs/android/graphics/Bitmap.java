package android.graphics;
import java.io.OutputStream;
public final class Bitmap {
    public enum CompressFormat { JPEG, PNG, WEBP }
    public int getWidth() { return 0; }
    public int getHeight() { return 0; }
    public boolean compress(CompressFormat format, int quality, OutputStream stream) { return false; }
    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight, boolean filter) { return null; }

    public enum Config { ARGB_8888 }
    public static Bitmap createBitmap(int width, int height, Config config) { return null; }

}
