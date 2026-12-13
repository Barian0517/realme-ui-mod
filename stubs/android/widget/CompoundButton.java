package android.widget;
import android.content.Context;
public class CompoundButton extends TextView {
    public CompoundButton(Context context) { super(context); }
    public void setChecked(boolean checked) {}
    public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {}
    public interface OnCheckedChangeListener {
        void onCheckedChanged(CompoundButton buttonView, boolean isChecked);
    }
}
