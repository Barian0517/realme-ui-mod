package android.app;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
public class Activity extends Context {
    public static final int RESULT_OK = -1;
    protected void onCreate(Bundle savedInstanceState) {}
    protected void onResume() {}
    protected void onDestroy() {}
    public void setContentView(View view) {}
    public Window getWindow() { return null; }
    public Intent getIntent() { return null; }
    public boolean isFinishing() { return false; }
    protected void onPostCreate(Bundle savedInstanceState) {}
    protected void onPause() {}
    public void startActivityForResult(Intent intent, int requestCode) {}
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {}

    public void startActivity(android.content.Intent intent) {}
}
