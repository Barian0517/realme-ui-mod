package android.content;
import android.net.Uri;
import java.io.FileNotFoundException;
import java.io.InputStream;
public abstract class ContentResolver {
    public InputStream openInputStream(Uri uri) throws FileNotFoundException { return null; }

    public String getType(android.net.Uri url) { return null; }

}
