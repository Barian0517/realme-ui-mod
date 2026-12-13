package android.graphics;
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public static class FontMetrics {
        public float ascent;
        public float descent;
    }
    public Paint(int flags) {}
    public void setColor(int color) {}
    public void setTextSize(float textSize) {}
    public Typeface setTypeface(Typeface typeface) { return typeface; }
    public void setShadowLayer(float radius, float dx, float dy, int shadowColor) {}
    public float measureText(String text) { return 0f; }
    public FontMetrics getFontMetrics() { return new FontMetrics(); }
}
