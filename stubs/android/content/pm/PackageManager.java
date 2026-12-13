package android.content.pm;
import android.graphics.drawable.Drawable;
public abstract class PackageManager {
    public static class NameNotFoundException extends Exception {}
    public ApplicationInfo getApplicationInfo(String packageName, int flags) throws NameNotFoundException { return null; }
    public Drawable getApplicationIcon(ApplicationInfo info) { return null; }
    public CharSequence getApplicationLabel(ApplicationInfo info) { return null; }
}
