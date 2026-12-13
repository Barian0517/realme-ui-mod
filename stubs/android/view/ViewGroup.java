package android.view;
import android.content.Context;
public class ViewGroup extends View {
    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public int width;
        public int height;
        public LayoutParams(int width, int height) {}
    }
    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin, topMargin, rightMargin, bottomMargin;
        public MarginLayoutParams(int width, int height) { super(width, height); }
        public void setMargins(int left, int top, int right, int bottom) {}
    }
    public ViewGroup(Context context) { super(context); }
    public void addView(View child) {}
    public void addView(View child, LayoutParams params) {}

    public int getChildCount() { return 0; }
    public View getChildAt(int index) { return null; }
    public int indexOfChild(View child) { return -1; }
    public void addView(View child, int index, LayoutParams params) {}


    public void removeAllViews() {}
}
