package android.content;
import android.content.res.Resources;
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final int MODE_WORLD_READABLE = 1;
    public SharedPreferences getSharedPreferences(String name, int mode) { return null; }
    public Resources getResources() { return null; }
    public ContentResolver getContentResolver() { return null; }

    public java.io.File getFilesDir() { return null; }
    public java.io.File getCacheDir() { return null; }
    public Context getApplicationContext() { return null; }
    public String getPackageName() { return null; }


    public android.content.pm.PackageManager getPackageManager() { return null; }

    public Object getSystemService(String name) { return null; }
}
