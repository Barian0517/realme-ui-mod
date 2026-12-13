package android.view;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
public class View {
    public static final int VISIBLE = 0;
    public static final int INVISIBLE = 4;
    public static final int GONE = 8;
    public interface OnClickListener { void onClick(View v); }
    public View(Context context) {}
    public void setBackgroundColor(int color) {}
    public void setBackground(Drawable background) {}
    public void setPadding(int left, int top, int right, int bottom) {}
    public void setVisibility(int visibility) {}
    public void setOnClickListener(OnClickListener l) {}
    public int getId() { return 0; }
    public Resources getResources() { return null; }
    public View findViewById(int id) { return null; }
    public ViewGroup.LayoutParams getLayoutParams() { return null; }
    public void setLayoutParams(ViewGroup.LayoutParams params) {}

    public android.content.Context getContext() { return null; }
    public ViewParent getParent() { return null; }
    public Object getTag() { return null; }
    public void setTag(Object tag) {}
    public int getWidth() { return 0; }
    public int getHeight() { return 0; }
    public void setOutlineProvider(ViewOutlineProvider provider) {}
    public void setClipToOutline(boolean clipToOutline) {}


    public boolean post(Runnable action) { return true; }
    public int getPaddingLeft() { return 0; }
    public int getPaddingTop() { return 0; }
    public int getPaddingRight() { return 0; }
    public int getPaddingBottom() { return 0; }
}
