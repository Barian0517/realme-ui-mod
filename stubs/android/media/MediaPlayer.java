package android.media;
import android.content.Context;
import android.net.Uri;
import android.view.Surface;
import java.io.IOException;
public class MediaPlayer {
    public interface OnPreparedListener { void onPrepared(MediaPlayer mp); }
    public interface OnVideoSizeChangedListener { void onVideoSizeChanged(MediaPlayer mp, int width, int height); }
    public interface OnErrorListener { boolean onError(MediaPlayer mp, int what, int extra); }
    public void setSurface(Surface surface) {}
    public void setDataSource(Context context, Uri uri) throws IOException {}
    public void setLooping(boolean looping) {}
    public void setVolume(float leftVolume, float rightVolume) {}
    public void setOnPreparedListener(OnPreparedListener listener) {}
    public void setOnVideoSizeChangedListener(OnVideoSizeChangedListener listener) {}
    public void setOnErrorListener(OnErrorListener listener) {}
    public void prepareAsync() {}
    public void start() {}
    public void pause() {}
    public boolean isPlaying() { return false; }
    public void stop() {}
    public void release() {}
}
