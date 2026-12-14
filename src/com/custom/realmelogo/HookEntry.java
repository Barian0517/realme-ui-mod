package com.custom.realmelogo;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class HookEntry implements IXposedHookLoadPackage {
    private static final String MODULE_PKG = "com.custom.realmelogo";
    private static final String TARGET_PKG = "com.android.settings";
    public static final String PREF_NAME = "config";

    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_LOGO_BASE64 = "logo_base64";
    public static final String KEY_HEIGHT_DP = "logo_height_dp";
    public static final String KEY_BG_TYPE = "bg_type"; // "none", "image", "video"
    public static final String KEY_BG_VERSION = "bg_version";
    public static final String KEY_HIDE_UPDATE_BTN = "hide_update_btn";
    public static final String KEY_LAUNCHER_TABS_4 = "launcher_tabs_4";
    public static final String KEY_LAUNCHER_TABS_CONFIG = "launcher_tabs_config";
    public static final String KEY_LAUNCHER_FORCE_STOP = "launcher_force_stop";
    public static final String KEY_SCOPE_SETTINGS = "scope_settings_enabled";
    public static final String KEY_SCOPE_LAUNCHER = "scope_launcher_enabled";
    public static final String KEY_AUTO_MANAGE_SCOPE = "auto_manage_scope";

    // Settings UI Global Background (3 modes: fixed / grouped / random)
    public static final String KEY_SBG_MODE = "sbg_mode"; // "off", "fixed", "grouped", "random"
    public static final String KEY_SBG_RANDOM_FIX_HOME = "sbg_random_fix_home";
    public static final String KEY_SBG_SCRIM_ALPHA = "sbg_scrim_alpha"; // 0..80 (%)
    public static final String KEY_SBG_POOL = "sbg_pool"; // "file1|image,file2|video,..."

    public static final String SBG_MODE_OFF = "off";
    public static final String SBG_MODE_FIXED = "fixed";
    public static final String SBG_MODE_GROUPED = "grouped";
    public static final String SBG_MODE_RANDOM = "random";

    public static final String SLOT_FIXED = "fixed";
    public static final String SLOT_HOME = "home";
    public static final String SLOT_NETWORK = "network";
    public static final String SLOT_PERSONAL = "personal";
    public static final String SLOT_SYSTEM = "system";
    public static final String SLOT_OTHER = "other";

    public static String sbgTypeKey(String slot) { return "sbg_type_" + slot; }
    public static String sbgVerKey(String slot) { return "sbg_ver_" + slot; }
    public static String sbgSlotFile(String slot) { return "slot_" + slot; }

    private static final String VIDEO_VIEW_TAG = "custom_bg_video_view";
    private static final String SETTINGS_BG_TAG = "custom_settings_bg_container";

    private static final Random sRandom = new Random();
    private static final Map<String, Bitmap> sSbgBitmapCache = new HashMap<String, Bitmap>();
    private static final Map<Activity, VideoHolder> sActivityVideos = new WeakHashMap<Activity, VideoHolder>();

    private static class VideoHolder {
        MediaPlayer mp;
        Surface surface;
        boolean prepared;
        boolean pausedByLifecycle;
    }

    private static class MediaSelection {
        final String fileName;
        final String type; // "image" or "video"
        final long version;

        MediaSelection(String fileName, String type, long version) {
            this.fileName = fileName;
            this.type = type;
            this.version = version;
        }
    }

    private static volatile XSharedPreferences sPrefs;
    private static volatile int sCachedLogoHash = 0;
    private static volatile Bitmap sCachedLogoBitmap = null;
    private static volatile long sCachedBgVersion = -1;
    private static volatile Bitmap sCachedBgBitmap = null;

    private static volatile int sColorosLogoId = 0;
    private static volatile int sBrandLogoResId = 0;
    private static volatile int sTopBgId = 0;
    private static volatile int sTopBgResId = 0;
    private static volatile int sUpdateFindId = 0;
    private static volatile int sUpdateTextId = 0;

    private static final ThreadLocal<Boolean> sApplying = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if ("com.android.launcher".equals(lpparam.packageName)) {
            XSharedPreferences lp = new XSharedPreferences(MODULE_PKG, PREF_NAME);
            lp.makeWorldReadable();
            lp.reload();
            if (!lp.getBoolean(KEY_SCOPE_LAUNCHER, true)) return;
            if (lp.getBoolean(KEY_LAUNCHER_TABS_4, true)) {
                try {
                    Class<?> cls = Class.forName("moe.barian.launchertabs.LauncherTabsHook");
                    IXposedHookLoadPackage hook = (IXposedHookLoadPackage) cls.getDeclaredConstructor().newInstance();
                    hook.handleLoadPackage(lpparam);
                } catch (Throwable t) {
                    XposedBridge.log("RealmeLogoChanger LauncherTabsHook error: " + t);
                }
            }
            hookLauncherForceStop(lpparam.classLoader, lp);
            return;
        }

        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }

        sPrefs = new XSharedPreferences(MODULE_PKG, PREF_NAME);
        sPrefs.makeWorldReadable();
        sPrefs.reload();
        if (!sPrefs.getBoolean(KEY_SCOPE_SETTINGS, true)) return;

        // 1. Hook LayoutInflater.inflate(int, ViewGroup, boolean)
        XposedHelpers.findAndHookMethod(
            LayoutInflater.class,
            "inflate",
            int.class,
            ViewGroup.class,
            boolean.class,
            new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof View)) return;
                    View root = (View) res;
                    Resources resources = root.getResources();
                    if (resources == null) return;
                    ensureIds(resources);

                    if (sColorosLogoId != 0) {
                        View logo = root.findViewById(sColorosLogoId);
                        if (logo instanceof ImageView) {
                            applyCustomLogo((ImageView) logo);
                        }
                    }

                    if (sTopBgId != 0) {
                        View bg = root.findViewById(sTopBgId);
                        if (bg instanceof ImageView) {
                            applyCustomBg((ImageView) bg);
                        }
                    }

                    if (isHideUpdateBtn()) {
                        if (sUpdateFindId != 0) {
                            View v = root.findViewById(sUpdateFindId);
                            if (v != null) v.setVisibility(View.GONE);
                        }
                        if (sUpdateTextId != 0) {
                            View v = root.findViewById(sUpdateTextId);
                            if (v != null) v.setVisibility(View.GONE);
                        }
                    }
                }
            }
        );

        // 4. Hook View.setVisibility(int) to prevent OtaUpdateController from showing update_find/update_text
        XposedHelpers.findAndHookMethod(
            View.class,
            "setVisibility",
            int.class,
            new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int vis = (Integer) param.args[0];
                    if (vis == View.GONE) return;
                    View v = (View) param.thisObject;
                    int id = v.getId();
                    if (id == -1) return;
                    if ((sUpdateFindId != 0 && id == sUpdateFindId)
                            || (sUpdateTextId != 0 && id == sUpdateTextId)) {
                        if (isHideUpdateBtn()) {
                            param.args[0] = View.GONE;
                        }
                    }
                }
            }
        );

        // 2. Hook ImageView.setImageResource(int)
        XposedHelpers.findAndHookMethod(
            ImageView.class,
            "setImageResource",
            int.class,
            new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(sApplying.get())) return;
                    ImageView iv = (ImageView) param.thisObject;
                    Resources resources = iv.getResources();
                    if (resources == null) return;
                    ensureIds(resources);
                    int resId = (Integer) param.args[0];

                    if ((sColorosLogoId != 0 && iv.getId() == sColorosLogoId)
                            || (sBrandLogoResId != 0 && resId == sBrandLogoResId)) {
                        applyCustomLogo(iv);
                    } else if ((sTopBgId != 0 && iv.getId() == sTopBgId)
                            || (sTopBgResId != 0 && resId == sTopBgResId)) {
                        applyCustomBg(iv);
                    }
                }
            }
        );

        // 3. Hook ImageView.setImageDrawable(Drawable)
        XposedHelpers.findAndHookMethod(
            ImageView.class,
            "setImageDrawable",
            Drawable.class,
            new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(sApplying.get())) return;
                    ImageView iv = (ImageView) param.thisObject;
                    Resources resources = iv.getResources();
                    if (resources == null) return;
                    ensureIds(resources);

                    if (sColorosLogoId != 0 && iv.getId() == sColorosLogoId) {
                        Bitmap bmp = getCustomLogoBitmap();
                        if (bmp != null) {
                            param.args[0] = new BitmapDrawable(resources, bmp);
                            applyLogoLayout(iv, resources);
                        }
                    } else if (sTopBgId != 0 && iv.getId() == sTopBgId) {
                        String bgType = getBgType();
                        if ("image".equals(bgType)) {
                            Bitmap bgBmp = getCustomBgBitmap(iv.getContext());
                            if (bgBmp != null) {
                                param.args[0] = new BitmapDrawable(resources, bgBmp);
                                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            }
                        }
                    }
                }
            }
        );

        // 5. Hook Settings Activity background (3 modes: fixed / grouped / random)
        hookSettingsBackground();
    }

    private static void ensureIds(Resources resources) {
        if (sColorosLogoId == 0) {
            sColorosLogoId = resources.getIdentifier("coloros_logo", "id", TARGET_PKG);
        }
        if (sBrandLogoResId == 0) {
            sBrandLogoResId = resources.getIdentifier("brand_logo", "drawable", TARGET_PKG);
        }
        if (sTopBgId == 0) {
            sTopBgId = resources.getIdentifier("about_device_top_bg", "id", TARGET_PKG);
        }
        if (sTopBgResId == 0) {
            sTopBgResId = resources.getIdentifier("device_ota_card_bg", "drawable", TARGET_PKG);
        }
        if (sUpdateFindId == 0) {
            sUpdateFindId = resources.getIdentifier("update_find", "id", TARGET_PKG);
        }
        if (sUpdateTextId == 0) {
            sUpdateTextId = resources.getIdentifier("update_text", "id", TARGET_PKG);
        }
    }

    private static boolean isHideUpdateBtn() {
        try {
            if (sPrefs == null) return false;
            sPrefs.reload();
            return sPrefs.getBoolean(KEY_HIDE_UPDATE_BTN, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void hookLauncherForceStop(final ClassLoader cl, final XSharedPreferences lp) {
        XC_MethodHook callback = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    lp.reload();
                    if (!lp.getBoolean(KEY_LAUNCHER_FORCE_STOP, false)) return;
                    Object shortcut = param.thisObject;
                    if (shortcut == null) return;
                    String clsName = shortcut.getClass().getName();
                    if (!clsName.contains("AppInfo")) return;
                    if (param.args == null || param.args.length < 2) return;
                    if (!(param.args[0] instanceof View) || !(param.args[1] instanceof android.widget.TextView)) return;

                    final View iconView = (View) param.args[0];
                    final android.widget.TextView labelView = (android.widget.TextView) param.args[1];
                    final String targetPkg = extractPackageName(shortcut);
                    if (targetPkg == null || targetPkg.isEmpty()) return;

                    final Object targetLauncher = extractField(shortcut, "mTarget");

                    labelView.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                ViewParent rowVp = labelView.getParent();
                                if (!(rowVp instanceof ViewGroup)) return;
                                ViewGroup rowView = (ViewGroup) rowVp;
                                ViewParent listVp = rowView.getParent();
                                if (!(listVp instanceof ViewGroup)) return;
                                ViewGroup listContainer = (ViewGroup) listVp;

                                for (int i = 0; i < listContainer.getChildCount(); i++) {
                                    if ("custom_force_stop_row".equals(listContainer.getChildAt(i).getTag())) {
                                        return;
                                    }
                                }

                                final Context ctx = listContainer.getContext();
                                LinearLayout customRow = new LinearLayout(ctx);
                                customRow.setTag("custom_force_stop_row");
                                customRow.setOrientation(LinearLayout.HORIZONTAL);
                                customRow.setGravity(Gravity.CENTER_VERTICAL);
                                int rowH = rowView.getHeight();
                                if (rowH <= 0) {
                                    rowH = (int) TypedValue.applyDimension(
                                        TypedValue.COMPLEX_UNIT_DIP, 52f, ctx.getResources().getDisplayMetrics());
                                }
                                customRow.setPadding(
                                    rowView.getPaddingLeft(), rowView.getPaddingTop(),
                                    rowView.getPaddingRight(), rowView.getPaddingBottom()
                                );

                                ImageView iv = new ImageView(ctx);
                                int iconW = iconView.getWidth() > 0 ? iconView.getWidth()
                                        : (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, ctx.getResources().getDisplayMetrics());
                                int iconH = iconView.getHeight() > 0 ? iconView.getHeight() : iconW;
                                int stopIcon = ctx.getResources().getIdentifier("ic_menu_close_clear_cancel", "drawable", "android");
                                if (stopIcon != 0) iv.setImageResource(stopIcon);
                                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(iconW, iconH);
                                ilp.setMargins(
                                    (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 18f, ctx.getResources().getDisplayMetrics()),
                                    0,
                                    (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16f, ctx.getResources().getDisplayMetrics()),
                                    0
                                );
                                customRow.addView(iv, ilp);

                                android.widget.TextView tv = new android.widget.TextView(ctx);
                                tv.setText("強制停止");
                                tv.setTextColor(labelView.getCurrentTextColor());
                                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, labelView.getTextSize());
                                customRow.addView(tv, new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                                customRow.setOnClickListener(new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        try {
                                            if (targetLauncher != null) {
                                                Class<?> afv = Class.forName("com.android.launcher3.AbstractFloatingView", false, cl);
                                                afv.getMethod("closeAllOpenViews", Class.forName("com.android.launcher3.views.ActivityContext", false, cl))
                                                   .invoke(null, targetLauncher);
                                            }
                                        } catch (Throwable ignored) {}
                                        forceStopApp(ctx, targetPkg);
                                    }
                                });

                                listContainer.addView(customRow, new ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, rowH));
                                XposedBridge.log("RealmeLogoChanger injected forceStop row for " + targetPkg);
                            } catch (Throwable t) {
                                XposedBridge.log("RealmeLogoChanger forceStop post error: " + t);
                            }
                        }
                    });
                } catch (Throwable t) {
                    XposedBridge.log("RealmeLogoChanger forceStop inject error: " + t);
                }
            }
        };

        String[] classes = new String[]{
            "com.android.launcher3.popup.SystemShortcut",
            "com.android.launcher3.popup.OplusBaseSystemShortcut"
        };
        for (String name : classes) {
            try {
                Class<?> cls = Class.forName(name, false, cl);
                XposedBridge.hookAllMethods(cls, "setIconAndLabelFor", callback);
            } catch (Throwable t) {
                XposedBridge.log("RealmeLogoChanger hook " + name + " error: " + t);
            }
        }
    }

    private static Object extractField(Object obj, String fieldName) {
        Class<?> c = obj.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static String extractPackageName(Object shortcut) {
        try {
            Class<?> c = shortcut.getClass();
            Object itemInfo = null;
            while (c != null && itemInfo == null) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField("mItemInfo");
                    f.setAccessible(true);
                    itemInfo = f.get(shortcut);
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
            if (itemInfo == null) return null;
            Object comp = itemInfo.getClass().getMethod("getTargetComponent").invoke(itemInfo);
            if (comp != null) {
                return (String) comp.getClass().getMethod("getPackageName").invoke(comp);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void setForceStopRowContent(View view, Context ctx) {
        if (view instanceof android.widget.TextView) {
            ((android.widget.TextView) view).setText("強制停止");
        } else if (view instanceof ImageView) {
            int stopIcon = ctx.getResources().getIdentifier("ic_menu_close_clear_cancel", "drawable", "android");
            if (stopIcon != 0) {
                ((ImageView) view).setImageResource(stopIcon);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                setForceStopRowContent(vg.getChildAt(i), ctx);
            }
        }
    }

    private static void forceStopApp(final Context ctx, final String pkg) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    Object am = ctx.getSystemService("activity");
                    am.getClass().getMethod("forceStopPackage", String.class).invoke(am, pkg);
                    ok = true;
                } catch (Throwable ignored) {}
                if (!ok) {
                    try {
                        Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "am force-stop " + pkg});
                        ok = (p.waitFor() == 0);
                    } catch (Throwable ignored) {}
                }
                final boolean success = ok;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        android.widget.Toast.makeText(
                            ctx,
                            success ? ("已強制停止 " + pkg) : ("強制停止失敗：" + pkg),
                            android.widget.Toast.LENGTH_SHORT
                        ).show();
                    }
                });
            }
        }).start();
    }

    private static String getBgType() {
        try {
            if (sPrefs == null) return "none";
            sPrefs.reload();
            return sPrefs.getString(KEY_BG_TYPE, "none");
        } catch (Throwable t) {
            return "none";
        }
    }

    private static Bitmap getCustomBgBitmap(Context ctx) {
        try {
            if (sPrefs == null || ctx == null) return null;
            sPrefs.reload();
            long ver = sPrefs.getLong(KEY_BG_VERSION, 0L);
            if (sCachedBgBitmap != null && sCachedBgVersion == ver) {
                return sCachedBgBitmap;
            }
            InputStream is = ctx.getContentResolver().openInputStream(Uri.parse(MediaProvider.BG_URI));
            if (is == null) return null;
            Bitmap bmp = BitmapFactory.decodeStream(is);
            is.close();
            if (bmp != null) {
                sCachedBgBitmap = bmp;
                sCachedBgVersion = ver;
            }
            return bmp;
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger bg image error: " + t);
            return null;
        }
    }

    private static void applyCustomBg(ImageView bgView) {
        String bgType = getBgType();
        if ("image".equals(bgType)) {
            Bitmap bmp = getCustomBgBitmap(bgView.getContext());
            if (bmp == null) return;
            sApplying.set(Boolean.TRUE);
            try {
                bgView.setImageDrawable(new BitmapDrawable(bgView.getResources(), bmp));
                bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            } finally {
                sApplying.set(Boolean.FALSE);
            }
        } else if ("video".equals(bgType)) {
            attachVideoBackground(bgView);
        }
    }

    private static void attachVideoBackground(ImageView bgView) {
        try {
            ViewParent vp = bgView.getParent();
            if (!(vp instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) vp;

            // Avoid attaching duplicate TextureView
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (VIDEO_VIEW_TAG.equals(child.getTag())) {
                    return;
                }
            }

            final Context ctx = bgView.getContext();
            final TextureView tv = new TextureView(ctx);
            tv.setTag(VIDEO_VIEW_TAG);

            // Round corners matching the card (20dp)
            final float radiusPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 20f, bgView.getResources().getDisplayMetrics()
            );
            tv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            tv.setClipToOutline(true);

            tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                private MediaPlayer mp;
                private Surface surface;
                private int videoW = 0;
                private int videoH = 0;

                private void updateCenterCrop(int viewW, int viewH) {
                    if (videoW <= 0 || videoH <= 0 || viewW <= 0 || viewH <= 0) return;
                    float scaleX = (float) videoW / viewW;
                    float scaleY = (float) videoH / viewH;
                    float maxScale = Math.max(1f / scaleX, 1f / scaleY);
                    float sx = scaleX * maxScale;
                    float sy = scaleY * maxScale;
                    Matrix matrix = new Matrix();
                    matrix.setScale(sx, sy, viewW / 2f, viewH / 2f);
                    tv.setTransform(matrix);
                }

                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture st, final int width, final int height) {
                    try {
                        surface = new Surface(st);
                        mp = new MediaPlayer();
                        mp.setSurface(surface);
                        mp.setDataSource(ctx, Uri.parse(MediaProvider.BG_URI));
                        mp.setLooping(true);
                        mp.setVolume(0f, 0f);
                        mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                            @Override
                            public void onVideoSizeChanged(MediaPlayer player, int vw, int vh) {
                                videoW = vw;
                                videoH = vh;
                                updateCenterCrop(tv.getWidth() > 0 ? tv.getWidth() : width,
                                                 tv.getHeight() > 0 ? tv.getHeight() : height);
                            }
                        });
                        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                            @Override
                            public void onPrepared(MediaPlayer player) {
                                player.start();
                            }
                        });
                        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                            @Override
                            public boolean onError(MediaPlayer player, int what, int extra) {
                                XposedBridge.log("RealmeLogoChanger MediaPlayer error: " + what + "/" + extra);
                                return true;
                            }
                        });
                        mp.prepareAsync();
                    } catch (Throwable t) {
                        XposedBridge.log("RealmeLogoChanger video start error: " + t);
                    }
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                    updateCenterCrop(width, height);
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    try {
                        if (mp != null) {
                            mp.stop();
                            mp.release();
                            mp = null;
                        }
                        if (surface != null) {
                            surface.release();
                            surface = null;
                        }
                    } catch (Throwable ignored) {}
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture st) {}
            });

            int bgIdx = parent.indexOfChild(bgView);
            ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            );
            parent.addView(tv, bgIdx + 1, lp);
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger attachVideoBackground error: " + t);
        }
    }

    private static Bitmap getCustomLogoBitmap() {
        try {
            if (sPrefs == null) return null;
            sPrefs.reload();
            if (!sPrefs.getBoolean(KEY_ENABLED, false)) {
                return null;
            }
            String b64 = sPrefs.getString(KEY_LOGO_BASE64, "");
            if (b64 == null || b64.isEmpty()) {
                return null;
            }
            int hash = b64.hashCode();
            if (sCachedLogoBitmap != null && sCachedLogoHash == hash) {
                return sCachedLogoBitmap;
            }
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) {
                sCachedLogoBitmap = bmp;
                sCachedLogoHash = hash;
            }
            return bmp;
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger logo error: " + t);
            return null;
        }
    }

    private static int getLogoHeightDp() {
        try {
            if (sPrefs == null) return 34;
            return sPrefs.getInt(KEY_HEIGHT_DP, 34);
        } catch (Throwable t) {
            return 34;
        }
    }

    private static void applyCustomLogo(ImageView iv) {
        Bitmap bmp = getCustomLogoBitmap();
        if (bmp == null) return;
        Resources res = iv.getResources();
        if (res == null) return;
        sApplying.set(Boolean.TRUE);
        try {
            iv.setImageDrawable(new BitmapDrawable(res, bmp));
            applyLogoLayout(iv, res);
        } finally {
            sApplying.set(Boolean.FALSE);
        }
    }

    private static void applyLogoLayout(ImageView iv, Resources res) {
        try {
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setAdjustViewBounds(true);
            ViewGroup.LayoutParams lp = iv.getLayoutParams();
            if (lp != null) {
                int heightPx = (int) TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    getLogoHeightDp(),
                    res.getDisplayMetrics()
                );
                lp.height = heightPx;
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                if (lp instanceof LinearLayout.LayoutParams) {
                    ((LinearLayout.LayoutParams) lp).gravity = Gravity.CENTER_HORIZONTAL;
                }
                iv.setLayoutParams(lp);
            }
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger layout error: " + t);
        }
    }

    // =========================================================================
    // Settings UI Global Background (3 Modes: Fixed / Grouped / Random)
    // =========================================================================
    private static volatile boolean sLifecycleRegistered = false;

    private static void hookSettingsBackground() {
        try {
            // 1. 主機制：透過 Application.registerActivityLifecycleCallbacks 監聽所有 Activity 生命週期
            // （避免 Android 14~16 ART 內聯 Activity.onResume/onPostCreate 導致直接 Hook 失效）
            XposedHelpers.findAndHookMethod(
                Instrumentation.class,
                "callApplicationOnCreate",
                Application.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (sLifecycleRegistered) return;
                        Object arg = param.args[0];
                        if (!(arg instanceof Application)) return;
                        sLifecycleRegistered = true;
                        Application app = (Application) arg;
                        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                            @Override
                            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                                // 延後到 post 確保 setContentView 完成
                                try {
                                    Window w = activity.getWindow();
                                    if (w != null && w.getDecorView() != null) {
                                        w.getDecorView().post(new Runnable() {
                                            @Override
                                            public void run() {
                                                applySettingsBackground(activity);
                                            }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            }

                            @Override
                            public void onActivityStarted(Activity activity) {
                                applySettingsBackground(activity);
                            }

                            @Override
                            public void onActivityResumed(Activity activity) {
                                applySettingsBackground(activity);
                                resumeActivityVideo(activity);
                            }

                            @Override
                            public void onActivityPaused(Activity activity) {
                                pauseActivityVideo(activity);
                            }

                            @Override
                            public void onActivityStopped(Activity activity) {}

                            @Override
                            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}

                            @Override
                            public void onActivityDestroyed(Activity activity) {
                                releaseActivityVideo(activity);
                            }
                        });
                    }
                }
            );

            // 2. 備援機制：Hook Instrumentation 派發入口（防止 callApplicationOnCreate 錯過時機）
            XposedBridge.hookAllMethods(
                Instrumentation.class,
                "callActivityOnResume",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                            Activity act = (Activity) param.args[0];
                            applySettingsBackground(act);
                            resumeActivityVideo(act);
                        }
                    }
                }
            );

            XposedBridge.hookAllMethods(
                Instrumentation.class,
                "callActivityOnPostCreate",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                            applySettingsBackground((Activity) param.args[0]);
                        }
                    }
                }
            );

            XposedBridge.hookAllMethods(
                Instrumentation.class,
                "callActivityOnPause",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                            pauseActivityVideo((Activity) param.args[0]);
                        }
                    }
                }
            );

            XposedBridge.hookAllMethods(
                Instrumentation.class,
                "callActivityOnDestroy",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                            releaseActivityVideo((Activity) param.args[0]);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger hookSettingsBackground error: " + t);
        }
    }

    private static String classifySettingsGroup(Activity act) {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append(act.getClass().getName().toLowerCase());
            Intent intent = act.getIntent();
            if (intent != null) {
                String action = intent.getAction();
                if (action != null) sb.append(' ').append(action.toLowerCase());
                String frag = intent.getStringExtra(":settings:show_fragment");
                if (frag != null) sb.append(' ').append(frag.toLowerCase());
            }
        } catch (Throwable ignored) {}
        String sig = sb.toString();

        if (sig.contains("homepage") || act.getClass().getName().endsWith(".Settings")) {
            return SLOT_HOME;
        }
        if (containsAny(sig, "wifi", "network", "bluetooth", "sim", "mobile", "tether",
                "hotspot", "vpn", "nfc", "connect", "wireless", "apn", "datausage",
                "airplane", "share")) {
            return SLOT_NETWORK;
        }
        if (containsAny(sig, "display", "screen", "wallpaper", "theme", "style",
                "sound", "audio", "volume", "ringtone", "vibrat", "notification",
                "statusbar", "lockscreen", "launcher", "font", "darkmode", "aod",
                "personaliz", "icon")) {
            return SLOT_PERSONAL;
        }
        if (containsAny(sig, "battery", "power", "storage", "app", "application",
                "privacy", "security", "password", "biometric", "fingerprint", "face",
                "account", "deviceinfo", "about", "ota", "update", "system",
                "developer", "accessibility", "language", "datetime", "backup",
                "reset", "google", "safety", "digitalwellbeing", "special")) {
            return SLOT_SYSTEM;
        }
        return SLOT_OTHER;
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String k : keywords) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static MediaSelection getSlotMedia(String slot) {
        if (sPrefs == null) return null;
        String type = sPrefs.getString(sbgTypeKey(slot), "none");
        if (!"image".equals(type) && !"video".equals(type)) return null;
        long ver = sPrefs.getLong(sbgVerKey(slot), 0L);
        return new MediaSelection(sbgSlotFile(slot), type, ver);
    }

    private static MediaSelection resolveSettingsBgMedia(Activity act) {
        try {
            if (sPrefs == null) return null;
            sPrefs.reload();
            String mode = sPrefs.getString(KEY_SBG_MODE, SBG_MODE_OFF);
            if (SBG_MODE_OFF.equals(mode)) return null;

            if (SBG_MODE_FIXED.equals(mode)) {
                return getSlotMedia(SLOT_FIXED);
            }

            String group = classifySettingsGroup(act);

            if (SBG_MODE_GROUPED.equals(mode)) {
                MediaSelection sel = getSlotMedia(group);
                if (sel != null) return sel;
                if (!SLOT_OTHER.equals(group)) {
                    sel = getSlotMedia(SLOT_OTHER);
                    if (sel != null) return sel;
                }
                if (!SLOT_HOME.equals(group)) {
                    return getSlotMedia(SLOT_HOME);
                }
                return null;
            }

            if (SBG_MODE_RANDOM.equals(mode)) {
                boolean fixHome = sPrefs.getBoolean(KEY_SBG_RANDOM_FIX_HOME, false);
                if (fixHome && SLOT_HOME.equals(group)) {
                    MediaSelection homeSel = getSlotMedia(SLOT_HOME);
                    if (homeSel != null) return homeSel;
                }
                String poolRaw = sPrefs.getString(KEY_SBG_POOL, "");
                if (poolRaw == null || poolRaw.isEmpty()) return null;
                String[] parts = poolRaw.split(",");
                List<MediaSelection> items = new ArrayList<MediaSelection>();
                for (String p : parts) {
                    int sep = p.indexOf('|');
                    if (sep > 0 && sep < p.length() - 1) {
                        String fn = p.substring(0, sep).trim();
                        String tp = p.substring(sep + 1).trim();
                        if (!fn.isEmpty() && ("image".equals(tp) || "video".equals(tp))) {
                            items.add(new MediaSelection(fn, tp, 0L));
                        }
                    }
                }
                if (items.isEmpty()) return null;
                return items.get(sRandom.nextInt(items.size()));
            }
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger resolveSettingsBgMedia error: " + t);
        }
        return null;
    }

    private static Bitmap loadSbgBitmap(Context ctx, MediaSelection sel) {
        String cacheKey = sel.fileName + "#" + sel.version;
        synchronized (sSbgBitmapCache) {
            Bitmap cached = sSbgBitmapCache.get(cacheKey);
            if (cached != null) return cached;
        }
        try {
            InputStream is = ctx.getContentResolver().openInputStream(
                Uri.parse(MediaProvider.sbgUriFor(sel.fileName))
            );
            if (is == null) return null;
            Bitmap bmp = BitmapFactory.decodeStream(is);
            is.close();
            if (bmp != null) {
                synchronized (sSbgBitmapCache) {
                    if (sSbgBitmapCache.size() > 8) {
                        sSbgBitmapCache.clear();
                    }
                    sSbgBitmapCache.put(cacheKey, bmp);
                }
            }
            return bmp;
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger loadSbgBitmap error: " + t);
            return null;
        }
    }

    private static void applySettingsBackground(final Activity act) {
        try {
            if (act == null || act.isFinishing()) return;
            Window window = act.getWindow();
            if (window == null) return;
            View decorView = window.getDecorView();
            if (!(decorView instanceof ViewGroup)) return;
            final ViewGroup decor = (ViewGroup) decorView;

            // Already attached to this Activity instance
            for (int i = 0; i < decor.getChildCount(); i++) {
                if (SETTINGS_BG_TAG.equals(decor.getChildAt(i).getTag())) {
                    clearSettingsContainerBackgrounds(decor);
                    return;
                }
            }

            final MediaSelection sel = resolveSettingsBgMedia(act);
            if (sel == null) return;

            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

            FrameLayout container = new FrameLayout(act);
            container.setTag(SETTINGS_BG_TAG);

            if ("image".equals(sel.type)) {
                Bitmap bmp = loadSbgBitmap(act, sel);
                if (bmp == null) return;
                ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setImageBitmap(bmp);
                container.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ));
            } else if ("video".equals(sel.type)) {
                TextureView tv = createSettingsVideoView(act, sel.fileName);
                container.addView(tv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ));
            } else {
                return;
            }

            // Readability scrim overlay
            int scrimPct = (sPrefs != null) ? sPrefs.getInt(KEY_SBG_SCRIM_ALPHA, 35) : 35;
            if (scrimPct < 0) scrimPct = 0;
            if (scrimPct > 80) scrimPct = 80;
            if (scrimPct > 0) {
                View scrim = new View(act);
                int alpha = Math.round(scrimPct * 255f / 100f);
                scrim.setBackgroundColor(Color.argb(alpha, 0, 0, 0));
                container.addView(scrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ));
            }

            decor.addView(container, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ));

            clearSettingsContainerBackgrounds(decor);
            decor.post(new Runnable() {
                @Override
                public void run() {
                    clearSettingsContainerBackgrounds(decor);
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("RealmeLogoChanger applySettingsBackground error: " + t);
        }
    }

    private static TextureView createSettingsVideoView(final Activity act, final String fileName) {
        final TextureView tv = new TextureView(act);
        final VideoHolder holder = new VideoHolder();
        synchronized (sActivityVideos) {
            sActivityVideos.put(act, holder);
        }

        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            private int videoW = 0;
            private int videoH = 0;

            private void updateCenterCrop(int viewW, int viewH) {
                if (videoW <= 0 || videoH <= 0 || viewW <= 0 || viewH <= 0) return;
                float scaleX = (float) videoW / viewW;
                float scaleY = (float) videoH / viewH;
                float maxScale = Math.max(1f / scaleX, 1f / scaleY);
                float sx = scaleX * maxScale;
                float sy = scaleY * maxScale;
                Matrix matrix = new Matrix();
                matrix.setScale(sx, sy, viewW / 2f, viewH / 2f);
                tv.setTransform(matrix);
            }

            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, final int width, final int height) {
                try {
                    holder.surface = new Surface(st);
                    holder.mp = new MediaPlayer();
                    holder.mp.setSurface(holder.surface);
                    holder.mp.setDataSource(act, Uri.parse(MediaProvider.sbgUriFor(fileName)));
                    holder.mp.setLooping(true);
                    holder.mp.setVolume(0f, 0f);
                    holder.mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                        @Override
                        public void onVideoSizeChanged(MediaPlayer player, int vw, int vh) {
                            videoW = vw;
                            videoH = vh;
                            updateCenterCrop(tv.getWidth() > 0 ? tv.getWidth() : width,
                                             tv.getHeight() > 0 ? tv.getHeight() : height);
                        }
                    });
                    holder.mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                        @Override
                        public void onPrepared(MediaPlayer player) {
                            holder.prepared = true;
                            if (!holder.pausedByLifecycle) {
                                player.start();
                            }
                        }
                    });
                    holder.mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        @Override
                        public boolean onError(MediaPlayer player, int what, int extra) {
                            XposedBridge.log("RealmeLogoChanger SettingsBg MediaPlayer error: " + what + "/" + extra);
                            return true;
                        }
                    });
                    holder.mp.prepareAsync();
                } catch (Throwable t) {
                    XposedBridge.log("RealmeLogoChanger SettingsBg video start error: " + t);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                updateCenterCrop(width, height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                releaseActivityVideo(act);
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });

        return tv;
    }

    private static void pauseActivityVideo(Activity act) {
        VideoHolder holder;
        synchronized (sActivityVideos) {
            holder = sActivityVideos.get(act);
        }
        if (holder != null) {
            holder.pausedByLifecycle = true;
            try {
                if (holder.mp != null && holder.prepared && holder.mp.isPlaying()) {
                    holder.mp.pause();
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void resumeActivityVideo(Activity act) {
        VideoHolder holder;
        synchronized (sActivityVideos) {
            holder = sActivityVideos.get(act);
        }
        if (holder != null) {
            holder.pausedByLifecycle = false;
            try {
                if (holder.mp != null && holder.prepared && !holder.mp.isPlaying()) {
                    holder.mp.start();
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void releaseActivityVideo(Activity act) {
        VideoHolder holder;
        synchronized (sActivityVideos) {
            holder = sActivityVideos.remove(act);
        }
        if (holder != null) {
            try {
                if (holder.mp != null) {
                    holder.mp.stop();
                    holder.mp.release();
                    holder.mp = null;
                }
                if (holder.surface != null) {
                    holder.surface.release();
                    holder.surface = null;
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void clearSettingsContainerBackgrounds(ViewGroup decor) {
        try {
            decor.setBackgroundColor(Color.TRANSPARENT);
            for (int i = 0; i < decor.getChildCount(); i++) {
                View child = decor.getChildAt(i);
                if (SETTINGS_BG_TAG.equals(child.getTag())) continue;
                clearContainerRecursive(child, 0);
            }
        } catch (Throwable ignored) {}
    }

    private static void clearContainerRecursive(View v, int depth) {
        if (v == null || depth > 12) return;
        String cls = v.getClass().getName();
        boolean isRecycler = cls.contains("RecyclerView");
        boolean isContainer = (v instanceof ViewGroup) && !cls.contains("CardView")
                && !cls.contains("Preference") && !cls.contains("Button")
                && !cls.contains("Switch") && !cls.contains("Search");

        if (isRecycler || isContainer) {
            v.setBackgroundColor(Color.TRANSPARENT);
        }

        // Stop recursing at RecyclerView so preference cards keep their native backgrounds
        if (isRecycler) return;

        if (v instanceof ViewGroup && isContainer) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clearContainerRecursive(vg.getChildAt(i), depth + 1);
            }
        }
    }
}
