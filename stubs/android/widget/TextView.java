package android.widget;
import android.content.Context;
import android.view.View;
public class TextView extends View {
    public TextView(Context context) { super(context); }
    public void setText(CharSequence text) {}
    public CharSequence getText() { return null; }
    public void setTextColor(int color) {}
    public void setTextSize(int unit, float size) {}
    public void setGravity(int gravity) {}

    public int getCurrentTextColor() { return 0; }
    public float getTextSize() { return 0f; }
}
