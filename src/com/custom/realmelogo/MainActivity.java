package com.custom.realmelogo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int REQ_PICK_LOGO = 1001;
    private static final int REQ_PICK_BG = 1002;
    private static final int REQ_PICK_SBG_SLOT = 1003;
    private static final int REQ_PICK_SBG_POOL = 1004;
    private static final int MIN_HEIGHT_DP = 20;
    private static final int MAX_HEIGHT_DP = 120;

    // LuckyTool MD3 Dark Palette
    private static final int COL_BG = 0xFF111318;
    private static final int COL_NAV_BG = 0xFF1B1E26;
    private static final int COL_NAV_PILL = 0xFF3F4759;
    private static final int COL_CARD_BG = 0xFF191C23;
    private static final int COL_BORDER = 0xFF3A3F4B;
    private static final int COL_DIVIDER = 0xFF252932;
    private static final int COL_ACCENT = 0xFFB3C7FF;
    private static final int COL_ACCENT_DARK = 0xFF0A214A;
    private static final int COL_TEXT_PRIMARY = 0xFFE3E6EE;
    private static final int COL_TEXT_SECONDARY = 0xFF9AA0B0;

    private static final int PAGE_HOME = 0;
    private static final int PAGE_FEATURES = 1;
    private static final int PAGE_SETTINGS_MOD = 2;
    private static final int PAGE_SYSTEMUI_MOD = 3;

    private SharedPreferences prefs;
    private boolean worldReadableOk = false;
    private volatile boolean hasRoot = false;
    private volatile boolean rootChecked = false;
    private volatile ScopeManager.ScopeSnapshot lastScopeSnapshot = null;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Map<String, TextView> scopeSubtitleViews = new HashMap<String, TextView>();
    private final Map<String, Switch> scopeSwitchViews = new HashMap<String, Switch>();
    private boolean suppressScopeSwitch = false;

    private int currentPage = PAGE_HOME;
    private FrameLayout contentContainer;
    private LinearLayout navHomePill, navFeatPill;
    private TextView navHomeLabel, navFeatLabel;
    private TextView rootStatusLine;
    private TextView serviceStatusLine;
    private TextView deviceInfoText;

    private final Runnable serviceStateListener = new Runnable() {
        @Override
        public void run() {
            updateHomeStatusTexts();
            refreshScopeStatusAsync();
        }
    };

    // Views in Settings Mod page
    private ImageView previewImage;
    private TextView previewHint;
    private TextView heightValText;
    private SeekBar heightSeek;
    private TextView bgStatusText;
    private ImageView bgPreviewImage;
    private String pendingSbgSlot = null;
    private LinearLayout sbgModePanel;
    private LinearLayout sbgScrimContainer;
    private final Map<String, Button> sbgModeButtons = new HashMap<String, Button>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            Window w = getWindow();
            w.setStatusBarColor(COL_BG);
            w.setNavigationBarColor(COL_NAV_BG);
        } catch (Throwable ignored) {}

        try {
            prefs = getSharedPreferences(HookEntry.PREF_NAME, Context.MODE_WORLD_READABLE);
            worldReadableOk = true;
        } catch (SecurityException e) {
            prefs = getSharedPreferences(HookEntry.PREF_NAME, Context.MODE_PRIVATE);
            worldReadableOk = false;
        }

        buildShell();
        showPage(PAGE_HOME);
        ScopeManager.init();
        ScopeManager.addServiceStateListener(serviceStateListener);
        checkRootAsync();
        refreshScopeStatusAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshScopeStatusAsync();
    }

    @Override
    protected void onDestroy() {
        ScopeManager.removeServiceStateListener(serviceStateListener);
        super.onDestroy();
    }

    private boolean isAutoManageScopeEnabled() {
        return prefs != null && prefs.getBoolean(HookEntry.KEY_AUTO_MANAGE_SCOPE, true);
    }

    private void checkRootAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
                    int code = p.waitFor();
                    ok = (code == 0);
                } catch (Throwable ignored) {}
                hasRoot = ok;
                rootChecked = true;
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        updateHomeStatusTexts();
                        if (hasRoot && isAutoManageScopeEnabled()) {
                            runAutoSyncScopes(true);
                        } else {
                            refreshScopeStatusAsync();
                        }
                    }
                });
            }
        }).start();
    }

    private void refreshScopeStatusAsync() {
        ScopeManager.queryScopesAsync(this, hasRoot, new ScopeManager.SnapshotCallback() {
            @Override
            public void onResult(ScopeManager.ScopeSnapshot snapshot) {
                lastScopeSnapshot = snapshot;
                updateHomeStatusTexts();
                updateFeatureScopeViews();
            }
        });
    }

    private void runAutoSyncScopes(final boolean silentIfUnchanged) {
        final boolean wantSettings = prefs.getBoolean(HookEntry.KEY_SCOPE_SETTINGS, true);
        final boolean wantLauncher = prefs.getBoolean(HookEntry.KEY_SCOPE_LAUNCHER, true);

        if (hasRoot) {
            ScopeManager.autoSyncScopesIfRootAsync(
                    this,
                    true,
                    wantSettings,
                    wantLauncher,
                    new ScopeManager.SyncCallback() {
                        @Override
                        public void onComplete(ScopeManager.SyncSummary summary) {
                            refreshScopeStatusAsync();
                            int changed = summary.added.size() + summary.removed.size();
                            if (changed > 0) {
                                StringBuilder msg = new StringBuilder("已自動同步作用域");
                                if (!summary.added.isEmpty()) {
                                    msg.append("（新增 ").append(summary.added.size()).append(" 項");
                                    if (!summary.removed.isEmpty()) {
                                        msg.append("、移除 ").append(summary.removed.size()).append(" 項");
                                    }
                                    msg.append("）");
                                } else if (!summary.removed.isEmpty()) {
                                    msg.append("（移除 ").append(summary.removed.size()).append(" 項）");
                                }
                                if (summary.needsRebootHint) {
                                    msg.append("，若未即時生效請重啟裝置");
                                }
                                Toast.makeText(MainActivity.this, msg.toString(), Toast.LENGTH_LONG).show();
                            } else if (!summary.failed.isEmpty()) {
                                if (!silentIfUnchanged) {
                                    Toast.makeText(MainActivity.this,
                                            "自動同步作用域失敗：" + summary.failed.get(0),
                                            Toast.LENGTH_LONG).show();
                                }
                            } else if (!silentIfUnchanged) {
                                Toast.makeText(MainActivity.this, "作用域已是最新狀態", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
            );
            return;
        }

        // 無 Root 時，若透過按鈕手動觸發，改走 XposedService 逐一同步
        if (!silentIfUnchanged) {
            if (!ScopeManager.isServiceConnected()) {
                Toast.makeText(this, "未取得 Root 權限且未連線至 LSPosed 服務，請至 LSPosed 管理器手動設定", Toast.LENGTH_LONG).show();
                return;
            }
            if (wantSettings) {
                ScopeManager.requestScopeAsync(this, ScopeManager.PKG_SETTINGS, false, false, new ScopeManager.OpCallback() {
                    @Override
                    public void onComplete(ScopeManager.ScopeOpResult result) {
                        refreshScopeStatusAsync();
                    }
                });
            } else {
                ScopeManager.removeScopeAsync(this, ScopeManager.PKG_SETTINGS, false, new ScopeManager.OpCallback() {
                    @Override
                    public void onComplete(ScopeManager.ScopeOpResult result) {
                        refreshScopeStatusAsync();
                    }
                });
            }
            if (wantLauncher) {
                ScopeManager.requestScopeAsync(this, ScopeManager.PKG_LAUNCHER, false, false, new ScopeManager.OpCallback() {
                    @Override
                    public void onComplete(ScopeManager.ScopeOpResult result) {
                        refreshScopeStatusAsync();
                    }
                });
            } else {
                ScopeManager.removeScopeAsync(this, ScopeManager.PKG_LAUNCHER, false, new ScopeManager.OpCallback() {
                    @Override
                    public void onComplete(ScopeManager.ScopeOpResult result) {
                        refreshScopeStatusAsync();
                    }
                });
            }
            Toast.makeText(this, "已透過 LSPosed 服務送出作用域同步請求", Toast.LENGTH_SHORT).show();
        }
    }

    private void ensureScopeIfRoot(final String pkg) {
        if (hasRoot && isAutoManageScopeEnabled()) {
            ScopeManager.ScopeSnapshot snap = lastScopeSnapshot;
            boolean alreadyInScope = snap != null && snap.available && snap.contains(pkg);
            if (!alreadyInScope) {
                String prefKey = ScopeManager.PKG_SETTINGS.equals(pkg)
                        ? HookEntry.KEY_SCOPE_SETTINGS
                        : HookEntry.KEY_SCOPE_LAUNCHER;
                if (prefs.getBoolean(prefKey, true)) {
                    ScopeManager.requestScopeAsync(this, pkg, true, true, new ScopeManager.OpCallback() {
                        @Override
                        public void onComplete(ScopeManager.ScopeOpResult result) {
                            refreshScopeStatusAsync();
                        }
                    });
                }
            }
        }
    }

    private void updateHomeStatusTexts() {
        if (rootStatusLine != null) {
            if (!rootChecked) {
                rootStatusLine.setText("Root 權限：檢查中...");
            } else if (hasRoot) {
                rootStatusLine.setText(isAutoManageScopeEnabled()
                        ? "Root 權限：已授權（自動管理自身作用域）"
                        : "Root 權限：已授權（可手動一鍵重啟作用域）");
            } else {
                rootStatusLine.setText("Root 權限：未授權");
            }
        }
        if (serviceStatusLine != null) {
            serviceStatusLine.setText("Xposed 服務：" + ScopeManager.getFrameworkSummary());
        }
        if (deviceInfoText != null) {
            deviceInfoText.setText(buildDeviceAndScopeInfoText());
        }
    }

    private String buildDeviceAndScopeInfoText() {
        String settingsState = formatScopeBadge(ScopeManager.PKG_SETTINGS, HookEntry.KEY_SCOPE_SETTINGS);
        String launcherState = formatScopeBadge(ScopeManager.PKG_LAUNCHER, HookEntry.KEY_SCOPE_LAUNCHER);
        String src = (lastScopeSnapshot != null && lastScopeSnapshot.available)
                ? "（來源：" + lastScopeSnapshot.source + "）"
                : "";
        return "型號：" + Build.BRAND + " " + Build.MODEL + "\n" +
                "系統：Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                "作用域狀態" + src + "：\n" +
                "　設定 (com.android.settings)：" + settingsState + "\n" +
                "　系統桌面 (com.android.launcher)：" + launcherState;
    }

    private String formatScopeBadge(String pkgName, String prefKey) {
        ScopeManager.ScopeSnapshot snap = lastScopeSnapshot;
        if (snap != null && snap.available) {
            if (snap.contains(pkgName)) {
                return prefs.getBoolean(prefKey, true) ? "已授權" : "LSPosed 已勾選（本地停用）";
            } else {
                return "未授權";
            }
        }
        return prefs.getBoolean(prefKey, true) ? "本地已啟用（待確認）" : "已停用";
    }

    private void updateFeatureScopeViews() {
        updateSingleFeatureScopeView(ScopeManager.PKG_SETTINGS, HookEntry.KEY_SCOPE_SETTINGS);
        updateSingleFeatureScopeView(ScopeManager.PKG_LAUNCHER, HookEntry.KEY_SCOPE_LAUNCHER);
    }

    private void updateSingleFeatureScopeView(String pkgName, String prefKey) {
        TextView subtitle = scopeSubtitleViews.get(pkgName);
        if (subtitle != null) {
            subtitle.setText(pkgName + " · " + formatScopeBadge(pkgName, prefKey));
        }
        Switch sw = scopeSwitchViews.get(pkgName);
        if (sw != null && lastScopeSnapshot != null && lastScopeSnapshot.available) {
            boolean desired = lastScopeSnapshot.contains(pkgName) && prefs.getBoolean(prefKey, true);
            setSwitchCheckedSilently(sw, desired);
        }
    }

    private void setSwitchCheckedSilently(Switch sw, boolean checked) {
        if (sw == null) return;
        suppressScopeSwitch = true;
        try {
            sw.setChecked(checked);
        } finally {
            suppressScopeSwitch = false;
        }
    }

    private void restartScope(final String pkg, final String label, final boolean silentIfNoRoot) {
        if (!hasRoot) {
            if (!silentIfNoRoot) {
                Toast.makeText(this, "未取得 Root 權限，請手動強行停止「" + label + "」", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "am force-stop " + pkg});
                    p.waitFor();
                    uiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, "已重啟「" + label + "」", Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Throwable t) {
                    uiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, "重啟失敗，請手動強行停止「" + label + "」", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void openAboutPhone() {
        try {
            Intent intent = new Intent("android.settings.DEVICE_INFO_SETTINGS");
            startActivity(intent);
        } catch (Throwable t) {
            try {
                Intent intent = new Intent("android.settings.SETTINGS");
                startActivity(intent);
            } catch (Throwable ignored) {
                Toast.makeText(this, "無法開啟設定", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void buildShell() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(COL_BG);

        contentContainer = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shell.addView(contentContainer, contentLp);

        // Bottom Navigation Bar (LuckyTool MD3 style)
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(COL_NAV_BG);
        navBar.setGravity(Gravity.CENTER);
        navBar.setPadding(dp(16), dp(10), dp(16), dp(14));

        LinearLayout homeTab = makeNavTab("主頁", "⌂", PAGE_HOME);
        LinearLayout featTab = makeNavTab("功能", "❖", PAGE_FEATURES);

        navBar.addView(homeTab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(featTab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        shell.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(shell);
    }

    private LinearLayout makeNavTab(String label, String iconGlyph, final int targetPage) {
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(dp(4), dp(2), dp(4), dp(2));

        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(22), dp(4), dp(22), dp(4));

        TextView icon = new TextView(this);
        icon.setText(iconGlyph);
        icon.setTextColor(COL_TEXT_PRIMARY);
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        icon.setGravity(Gravity.CENTER);
        pill.addView(icon, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView txt = new TextView(this);
        txt.setText(label);
        txt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        txt.setGravity(Gravity.CENTER);
        txt.setPadding(0, dp(4), 0, 0);

        tab.addView(pill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tab.addView(txt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (targetPage == PAGE_HOME) {
            navHomePill = pill;
            navHomeLabel = txt;
        } else {
            navFeatPill = pill;
            navFeatLabel = txt;
        }

        tab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPage(targetPage);
            }
        });
        return tab;
    }

    private void updateNavHighlight() {
        boolean isHome = (currentPage == PAGE_HOME);
        GradientDrawable activePill = new GradientDrawable();
        activePill.setCornerRadius(dp(16));
        activePill.setColor(COL_NAV_PILL);

        navHomePill.setBackground(isHome ? activePill : null);
        navHomeLabel.setTextColor(isHome ? Color.WHITE : COL_TEXT_SECONDARY);

        GradientDrawable activePill2 = new GradientDrawable();
        activePill2.setCornerRadius(dp(16));
        activePill2.setColor(COL_NAV_PILL);

        navFeatPill.setBackground(!isHome ? activePill2 : null);
        navFeatLabel.setTextColor(!isHome ? Color.WHITE : COL_TEXT_SECONDARY);
    }

    private void showPage(int page) {
        currentPage = page;
        updateNavHighlight();
        contentContainer.removeAllViews();

        View view;
        if (page == PAGE_HOME) {
            view = buildHomePage();
        } else if (page == PAGE_FEATURES) {
            view = buildFeaturesPage();
        } else if (page == PAGE_SETTINGS_MOD) {
            view = buildSettingsModPage();
        } else {
            view = buildSystemUiModPage();
        }
        contentContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // =========================================================================
    // Top AppBar Helper
    // =========================================================================
    private LinearLayout buildTopBar(String titleText, boolean showBack, final Runnable onRestart, boolean showOpenSettings) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(36), dp(16), dp(14));

        if (showBack) {
            TextView back = new TextView(this);
            back.setText("←");
            back.setTextColor(COL_TEXT_PRIMARY);
            back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            back.setPadding(dp(4), dp(4), dp(16), dp(4));
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPage(PAGE_FEATURES);
                }
            });
            bar.addView(back);
        }

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(COL_TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (onRestart != null) {
            TextView restartBtn = makeTopActionChip("↻ 重啟");
            restartBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onRestart.run();
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, dp(8), 0);
            bar.addView(restartBtn, rlp);
        }

        if (showOpenSettings) {
            TextView openBtn = makeTopActionChip("⚙ 設定");
            openBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAboutPhone();
                }
            });
            bar.addView(openBtn);
        }

        return bar;
    }

    private TextView makeTopActionChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_ACCENT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xFF1F2430);
        bg.setStroke(dp(1), COL_BORDER);
        tv.setBackground(bg);
        return tv;
    }

    // =========================================================================
    // PAGE 0: HOME (LuckyTool style)
    // =========================================================================
    private View buildHomePage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildTopBar("realme UI 自訂工具", false, new Runnable() {
            @Override
            public void run() {
                restartScope("com.android.settings", "設定", false);
                restartScope("com.android.launcher", "系統桌面", true);
            }
        }, true));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(24));
        root.addView(body);

        // Status Banner Card (LuckyTool periwinkle blue)
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.HORIZONTAL);
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setPadding(dp(20), dp(20), dp(20), dp(20));
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setCornerRadius(dp(20));
        statusBg.setColor(worldReadableOk ? COL_ACCENT : 0xFFFFDAD6);
        statusCard.setBackground(statusBg);

        TextView badge = new TextView(this);
        badge.setText(worldReadableOk ? "✓" : "!");
        badge.setTextColor(worldReadableOk ? COL_ACCENT : 0xFFFFDAD6);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(18));
        badgeBg.setColor(worldReadableOk ? COL_ACCENT_DARK : 0xFF410002);
        badge.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        badgeLp.setMargins(0, 0, dp(16), 0);
        statusCard.addView(badge, badgeLp);

        LinearLayout statusTextCol = new LinearLayout(this);
        statusTextCol.setOrientation(LinearLayout.VERTICAL);
        int fg = worldReadableOk ? COL_ACCENT_DARK : 0xFF410002;

        TextView sTitle = new TextView(this);
        sTitle.setText(worldReadableOk ? "模組已激活" : "模組尚未激活");
        sTitle.setTextColor(fg);
        sTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        statusTextCol.addView(sTitle);

        TextView sVer = new TextView(this);
        sVer.setText("模組版本：1.3 (LuckyTool 風格整合版)");
        sVer.setTextColor(fg);
        sVer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sVer.setPadding(0, dp(4), 0, 0);
        statusTextCol.addView(sVer);

        rootStatusLine = new TextView(this);
        rootStatusLine.setTextColor(fg);
        rootStatusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        rootStatusLine.setPadding(0, dp(2), 0, 0);
        statusTextCol.addView(rootStatusLine);

        serviceStatusLine = new TextView(this);
        serviceStatusLine.setTextColor(fg);
        serviceStatusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        serviceStatusLine.setPadding(0, dp(2), 0, 0);
        statusTextCol.addView(serviceStatusLine);

        statusCard.addView(statusTextCol);
        body.addView(statusCard, marginParams(0, 0, 0, dp(16)));

        // Outlined Device Info Card (LuckyTool style)
        LinearLayout infoCard = new LinearLayout(this);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable infoBg = new GradientDrawable();
        infoBg.setCornerRadius(dp(16));
        infoBg.setColor(COL_BG);
        infoBg.setStroke(dp(1), COL_BORDER);
        infoCard.setBackground(infoBg);

        deviceInfoText = new TextView(this);
        deviceInfoText.setTextColor(COL_TEXT_PRIMARY);
        deviceInfoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        infoCard.addView(deviceInfoText);
        body.addView(infoCard, marginParams(0, 0, 0, dp(16)));

        updateHomeStatusTexts();

        // Quick Actions Card
        LinearLayout quickCard = new LinearLayout(this);
        quickCard.setOrientation(LinearLayout.VERTICAL);
        quickCard.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable quickBg = new GradientDrawable();
        quickBg.setCornerRadius(dp(16));
        quickBg.setColor(COL_BG);
        quickBg.setStroke(dp(1), COL_BORDER);
        quickCard.setBackground(quickBg);

        TextView qTitle = new TextView(this);
        qTitle.setText("快捷操作");
        qTitle.setTextColor(COL_ACCENT);
        qTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        qTitle.setPadding(0, 0, 0, dp(10));
        quickCard.addView(qTitle);

        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);

        Button b1 = makePillButton("重啟設定", 0xFF232836, COL_TEXT_PRIMARY);
        b1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restartScope("com.android.settings", "設定", false); }
        });
        Button b2 = makePillButton("重啟桌面", 0xFF232836, COL_TEXT_PRIMARY);
        b2.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restartScope("com.android.launcher", "系統桌面", false); }
        });
        Button b3 = makePillButton("關於手機", COL_ACCENT, COL_ACCENT_DARK);
        b3.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openAboutPhone(); }
        });

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.setMargins(0, 0, dp(8), 0);
        qRow.addView(b1, blp);
        qRow.addView(b2, blp);
        qRow.addView(b3, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        quickCard.addView(qRow);

        body.addView(quickCard, marginParams(0, 0, 0, dp(12)));

        // Root Scope Auto-Management Card
        LinearLayout scopeCard = new LinearLayout(this);
        scopeCard.setOrientation(LinearLayout.VERTICAL);
        scopeCard.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable scopeBg = new GradientDrawable();
        scopeBg.setCornerRadius(dp(16));
        scopeBg.setColor(COL_BG);
        scopeBg.setStroke(dp(1), COL_BORDER);
        scopeCard.setBackground(scopeBg);

        TextView scTitle = new TextView(this);
        scTitle.setText("作用域管理");
        scTitle.setTextColor(COL_ACCENT);
        scTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        scTitle.setPadding(0, 0, 0, dp(4));
        scopeCard.addView(scTitle);

        scopeCard.addView(makeSwitchRow(
                "有 Root 時自動管理自身作用域",
                "啟動與修改功能時，自動同步 LSPosed 作用域（新增缺少項、移除停用項）",
                isAutoManageScopeEnabled(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.edit().putBoolean(HookEntry.KEY_AUTO_MANAGE_SCOPE, isChecked).apply();
                        updateHomeStatusTexts();
                        if (isChecked) {
                            if (hasRoot) {
                                runAutoSyncScopes(false);
                            } else {
                                Toast.makeText(MainActivity.this, "已開啟自動管理（取得 Root 權限後生效）", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                }
        ));

        Button syncBtn = makePillButton("立即同步作用域", 0xFF232836, COL_ACCENT);
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAutoSyncScopes(false);
            }
        });
        scopeCard.addView(syncBtn, marginParams(0, dp(6), 0, 0));
        body.addView(scopeCard, marginParams(0, 0, 0, dp(12)));

        return scroll;
    }

    // =========================================================================
    // PAGE 1: FEATURES (2 Categories: 設定修改 / 系統 UI 修改)
    // =========================================================================
    private View buildFeaturesPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildTopBar("功能", false, new Runnable() {
            @Override
            public void run() {
                restartScope("com.android.settings", "設定", false);
                restartScope("com.android.launcher", "系統桌面", true);
            }
        }, true));

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(8), dp(16), dp(24));
        root.addView(list);

        scopeSubtitleViews.clear();
        scopeSwitchViews.clear();

        list.addView(makeCategoryRow(
                "com.android.settings",
                "設定",
                HookEntry.KEY_SCOPE_SETTINGS,
                PAGE_SETTINGS_MOD
        ));

        list.addView(makeDivider());

        list.addView(makeCategoryRow(
                "com.android.launcher",
                "系統桌面",
                HookEntry.KEY_SCOPE_LAUNCHER,
                PAGE_SYSTEMUI_MOD
        ));

        refreshScopeStatusAsync();

        return scroll;
    }

    private LinearLayout makeCategoryRow(final String pkgName, final String fallbackTitle, final String prefKey, final int targetPage) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(16), dp(8), dp(16));

        Drawable appIcon = null;
        String appName = fallbackTitle;
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkgName, 0);
            appIcon = pm.getApplicationIcon(ai);
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) {
                appName = label.toString();
            }
        } catch (Throwable ignored) {}

        final String finalAppName = appName;

        ImageView iconView = new ImageView(this);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (appIcon != null) {
            iconView.setImageDrawable(appIcon);
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
        ilp.setMargins(0, 0, dp(16), 0);
        row.addView(iconView, ilp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(appName);
        t.setTextColor(COL_TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        col.addView(t);

        final TextView d = new TextView(this);
        d.setText(pkgName + " · " + formatScopeBadge(pkgName, prefKey));
        d.setTextColor(COL_TEXT_SECONDARY);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        d.setPadding(0, dp(3), 0, 0);
        col.addView(d);
        scopeSubtitleViews.put(pkgName, d);

        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(this);
        boolean initialChecked = prefs.getBoolean(prefKey, true);
        if (lastScopeSnapshot != null && lastScopeSnapshot.available) {
            initialChecked = initialChecked && lastScopeSnapshot.contains(pkgName);
        }
        sw.setChecked(initialChecked);
        scopeSwitchViews.put(pkgName, sw);

        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (suppressScopeSwitch) return;
                if (isChecked) {
                    prefs.edit().putBoolean(prefKey, true).apply();
                    d.setText(pkgName + " · 正在申請作用域...");
                    ScopeManager.requestScopeAsync(
                            MainActivity.this,
                            pkgName,
                            hasRoot,
                            isAutoManageScopeEnabled(),
                            new ScopeManager.OpCallback() {
                                @Override
                                public void onComplete(ScopeManager.ScopeOpResult result) {
                                    if (result.success) {
                                        Toast.makeText(MainActivity.this,
                                                "已啟用「" + finalAppName + "」作用域：" + result.message,
                                                result.needsRebootHint ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                                        refreshScopeStatusAsync();
                                    } else {
                                        // 申請失敗或被拒絕時還原開關狀態
                                        prefs.edit().putBoolean(prefKey, false).apply();
                                        setSwitchCheckedSilently(sw, false);
                                        refreshScopeStatusAsync();
                                        Toast.makeText(MainActivity.this,
                                                "申請「" + finalAppName + "」作用域失敗：" + result.message,
                                                Toast.LENGTH_LONG).show();
                                    }
                                }
                            }
                    );
                } else {
                    prefs.edit().putBoolean(prefKey, false).apply();
                    d.setText(pkgName + " · 正在取消作用域...");
                    ScopeManager.removeScopeAsync(
                            MainActivity.this,
                            pkgName,
                            hasRoot,
                            new ScopeManager.OpCallback() {
                                @Override
                                public void onComplete(ScopeManager.ScopeOpResult result) {
                                    refreshScopeStatusAsync();
                                    if (result.success) {
                                        Toast.makeText(MainActivity.this,
                                                "已取消「" + finalAppName + "」作用域：" + result.message,
                                                result.needsRebootHint ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                                    } else {
                                        Toast.makeText(MainActivity.this,
                                                "已停用「" + finalAppName + "」本地修改（" + result.message + "）",
                                                Toast.LENGTH_LONG).show();
                                    }
                                }
                            }
                    );
                }
            }
        });
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPage(targetPage);
            }
        });
        return row;
    }

    // =========================================================================
    // PAGE 2: 設定修改
    // =========================================================================
    private View buildSettingsModPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildTopBar("設定修改", true, new Runnable() {
            @Override
            public void run() {
                restartScope("com.android.settings", "設定", false);
            }
        }, true));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(32));
        root.addView(body);

        // --- Section: Logo ---
        body.addView(makeSectionTitle("關於手機 Logo 替換"));

        LinearLayout previewCard = makeSubCard();
        previewHint = new TextView(this);
        previewHint.setText("尚未選擇自訂 Logo（使用系統預設）");
        previewHint.setTextColor(COL_TEXT_SECONDARY);
        previewHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        previewHint.setGravity(Gravity.CENTER);
        previewCard.addView(previewHint);

        previewImage = new ImageView(this);
        previewImage.setAdjustViewBounds(true);
        previewImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewImage.setVisibility(View.GONE);
        previewCard.addView(previewImage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        body.addView(previewCard, marginParams(0, 0, 0, dp(14)));

        // Slider row (LuckyTool style with numeric value on right)
        int savedHeight = prefs.getInt(HookEntry.KEY_HEIGHT_DP, 34);
        TextView hTitle = new TextView(this);
        hTitle.setText("自訂 Logo 顯示高度（預設 34 dp）");
        hTitle.setTextColor(COL_TEXT_PRIMARY);
        hTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        body.addView(hTitle, marginParams(0, 0, 0, dp(6)));

        LinearLayout sliderRow = new LinearLayout(this);
        sliderRow.setOrientation(LinearLayout.HORIZONTAL);
        sliderRow.setGravity(Gravity.CENTER_VERTICAL);

        heightSeek = new SeekBar(this);
        heightSeek.setMax(MAX_HEIGHT_DP - MIN_HEIGHT_DP);
        heightSeek.setProgress(Math.max(0, Math.min(MAX_HEIGHT_DP - MIN_HEIGHT_DP, savedHeight - MIN_HEIGHT_DP)));
        sliderRow.addView(heightSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        heightValText = new TextView(this);
        heightValText.setText(String.valueOf(savedHeight));
        heightValText.setTextColor(COL_ACCENT);
        heightValText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heightValText.setPadding(dp(12), 0, dp(4), 0);
        sliderRow.addView(heightValText);

        heightSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int h = MIN_HEIGHT_DP + progress;
                heightValText.setText(String.valueOf(h));
                if (fromUser) {
                    prefs.edit().putInt(HookEntry.KEY_HEIGHT_DP, h).apply();
                    ViewGroup.LayoutParams lp = previewImage.getLayoutParams();
                    if (lp != null) {
                        lp.height = dp(h);
                        previewImage.setLayoutParams(lp);
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                ensureScopeIfRoot("com.android.settings");
            }
        });
        body.addView(sliderRow, marginParams(0, 0, 0, dp(14)));

        LinearLayout logoBtnRow = new LinearLayout(this);
        logoBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pickLogoBtn = makePillButton("選擇圖片", COL_ACCENT, COL_ACCENT_DARK);
        pickLogoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                startActivityForResult(intent, REQ_PICK_LOGO);
            }
        });
        Button resetLogoBtn = makePillButton("恢復預設", 0xFF232836, COL_TEXT_PRIMARY);
        resetLogoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit()
                        .remove(HookEntry.KEY_LOGO_BASE64)
                        .putBoolean(HookEntry.KEY_ENABLED, false)
                        .putInt(HookEntry.KEY_HEIGHT_DP, 34)
                        .apply();
                heightSeek.setProgress(34 - MIN_HEIGHT_DP);
                heightValText.setText("34");
                refreshPreview();
                Toast.makeText(MainActivity.this, "已恢復預設 Logo", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams lb1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
        lb1.setMargins(0, 0, dp(8), 0);
        logoBtnRow.addView(pickLogoBtn, lb1);
        logoBtnRow.addView(resetLogoBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(logoBtnRow, marginParams(0, 0, 0, dp(12)));

        // Text-to-transparent-PNG
        final EditText textInput = new EditText(this);
        textInput.setHint("或輸入文字生成透明 Logo（如 ColorOS 16）");
        textInput.setHintTextColor(COL_TEXT_SECONDARY);
        textInput.setTextColor(COL_TEXT_PRIMARY);
        textInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        textInput.setSingleLine(true);
        textInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable inBg = new GradientDrawable();
        inBg.setCornerRadius(dp(14));
        inBg.setColor(COL_CARD_BG);
        inBg.setStroke(dp(1), COL_BORDER);
        textInput.setBackground(inBg);
        body.addView(textInput, marginParams(0, 0, 0, dp(8)));

        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        Button whiteBtn = makePillButton("生成白字", 0xFF283044, Color.WHITE);
        whiteBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CharSequence cs = ((TextView) textInput).getText();
                generateTextLogo(cs == null ? "" : cs.toString().trim(), Color.WHITE);
            }
        });
        Button blackBtn = makePillButton("生成黑字", 0xFFDDE2EE, 0xFF111318);
        blackBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CharSequence cs = ((TextView) textInput).getText();
                generateTextLogo(cs == null ? "" : cs.toString().trim(), 0xFF111318);
            }
        });
        Button goldBtn = makePillButton("生成金字", 0xFF3E3422, 0xFFFFD54F);
        goldBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CharSequence cs = ((TextView) textInput).getText();
                generateTextLogo(cs == null ? "" : cs.toString().trim(), 0xFFFFD54F);
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.setMargins(0, 0, dp(6), 0);
        colorRow.addView(whiteBtn, clp);
        colorRow.addView(blackBtn, clp);
        colorRow.addView(goldBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(colorRow, marginParams(0, 0, 0, dp(16)));

        body.addView(makeDivider());

        // --- Section: Card Background ---
        body.addView(makeSectionTitle("卡片背景替換（支援圖片與影片）"));

        LinearLayout bgCard = makeSubCard();
        bgStatusText = new TextView(this);
        bgStatusText.setText("尚未設定自訂背景（使用系統預設）");
        bgStatusText.setTextColor(COL_TEXT_SECONDARY);
        bgStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bgStatusText.setGravity(Gravity.CENTER);
        bgCard.addView(bgStatusText);

        bgPreviewImage = new ImageView(this);
        bgPreviewImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgPreviewImage.setVisibility(View.GONE);
        LinearLayout.LayoutParams bgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(130));
        bgLp.setMargins(0, dp(10), 0, 0);
        bgCard.addView(bgPreviewImage, bgLp);
        body.addView(bgCard, marginParams(0, 0, 0, dp(12)));

        LinearLayout bgBtnRow = new LinearLayout(this);
        bgBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pickBgBtn = makePillButton("選擇圖片 / 影片", COL_ACCENT, COL_ACCENT_DARK);
        pickBgBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                startActivityForResult(intent, REQ_PICK_BG);
            }
        });
        Button resetBgBtn = makePillButton("恢復預設", 0xFF232836, COL_TEXT_PRIMARY);
        resetBgBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File f = new File(getFilesDir(), MediaProvider.BG_FILENAME);
                if (f.exists()) f.delete();
                prefs.edit()
                        .putString(HookEntry.KEY_BG_TYPE, "none")
                        .putLong(HookEntry.KEY_BG_VERSION, System.currentTimeMillis())
                        .apply();
                refreshBgPreview();
                Toast.makeText(MainActivity.this, "已恢復預設背景", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams bglp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
        bglp1.setMargins(0, 0, dp(8), 0);
        bgBtnRow.addView(pickBgBtn, bglp1);
        bgBtnRow.addView(resetBgBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(bgBtnRow, marginParams(0, 0, 0, dp(16)));

        body.addView(makeDivider());

        // --- Section: Settings UI Global Background (3 Modes) ---
        buildSettingsBgSection(body);

        body.addView(makeDivider());

        // --- Section: Other Settings ---
        body.addView(makeSectionTitle("介面精簡"));
        body.addView(makeSwitchRow(
                "隱藏「發現新版本」按鈕",
                "隱藏關於手機卡片上的更新提示按鈕與文字",
                prefs.getBoolean(HookEntry.KEY_HIDE_UPDATE_BTN, false),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.edit().putBoolean(HookEntry.KEY_HIDE_UPDATE_BTN, isChecked).apply();
                        ensureScopeIfRoot("com.android.settings");
                    }
                }
        ));

        refreshPreview();
        refreshBgPreview();
        return scroll;
    }

    // =========================================================================
    // PAGE 3: 系統 UI 修改
    // =========================================================================
    private View buildSystemUiModPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildTopBar("系統 UI 修改", true, new Runnable() {
            @Override
            public void run() {
                restartScope("com.android.launcher", "系統桌面", false);
            }
        }, true));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(32));
        root.addView(body);

        body.addView(makeSectionTitle("桌面與應用程式抽屜"));

        body.addView(makeSwitchRow(
                "抽屜分身/工作分頁列顯示 4 格",
                "解除原本 3 格限制，讓應用程式抽屜頂部分頁列可完整顯示 4 個項目（作用域：com.android.launcher）",
                prefs.getBoolean(HookEntry.KEY_LAUNCHER_TABS_4, true),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.edit().putBoolean(HookEntry.KEY_LAUNCHER_TABS_4, isChecked).apply();
                        ensureScopeIfRoot("com.android.launcher");
                    }
                }
        ));

        body.addView(makeDivider());

        body.addView(makeSwitchRow(
                "長按應用選單新增「強制停止」",
                "在桌面長按應用圖標的彈出選單中加入強制停止選項（自動呼叫系統介面或 Root 執行）",
                prefs.getBoolean(HookEntry.KEY_LAUNCHER_FORCE_STOP, false),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.edit().putBoolean(HookEntry.KEY_LAUNCHER_FORCE_STOP, isChecked).apply();
                        ensureScopeIfRoot("com.android.launcher");
                    }
                }
        ));

        return scroll;
    }

    // =========================================================================
    // UI Helpers
    // =========================================================================
    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_ACCENT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(0, dp(12), 0, dp(10));
        return tv;
    }

    private View makeDivider() {
        View v = new View(this);
        v.setBackgroundColor(COL_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(4), 0, dp(4));
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout makeSubCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(16), dp(18), dp(16), dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(COL_CARD_BG);
        bg.setStroke(dp(1), COL_DIVIDER);
        card.setBackground(bg);
        return card;
    }

    private LinearLayout makeSwitchRow(String title, String subtitle, boolean checked, CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(COL_TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        textCol.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(COL_TEXT_SECONDARY);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            s.setPadding(0, dp(3), dp(12), 0);
            textCol.addView(s);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private Button makePillButton(String text, int bgColor, int textColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setAllCaps(false);
        btn.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(bgColor);
        btn.setBackground(bg);
        return btn;
    }

    private LinearLayout.LayoutParams marginParams(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    // =========================================================================
    // Media & Text Logo Handlers
    // =========================================================================
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_PICK_LOGO) {
            saveLogoFromUri(uri);
        } else if (requestCode == REQ_PICK_BG) {
            saveBgFromUri(uri);
        } else if (requestCode == REQ_PICK_SBG_SLOT) {
            if (pendingSbgSlot != null) {
                saveSbgSlotFromUri(pendingSbgSlot, uri);
            }
        } else if (requestCode == REQ_PICK_SBG_POOL) {
            addSbgPoolFromUri(uri);
        }
    }

    private void generateTextLogo(String text, int color) {
        if (text == null || text.isEmpty()) {
            Toast.makeText(this, "請先輸入文字", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(color);
            paint.setTextSize(96f);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            int shadowColor = (color == Color.WHITE || color == 0xFFFFD54F)
                    ? 0x66000000 : 0x44FFFFFF;
            paint.setShadowLayer(4f, 0f, 2f, shadowColor);

            Paint.FontMetrics fm = paint.getFontMetrics();
            int padX = 24;
            int padY = 16;
            int w = Math.max(1, Math.round(paint.measureText(text)) + padX * 2);
            int h = Math.max(1, Math.round(fm.descent - fm.ascent) + padY * 2);

            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            canvas.drawText(text, padX, padY - fm.ascent, paint);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos);
            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

            prefs.edit()
                    .putString(HookEntry.KEY_LOGO_BASE64, b64)
                    .putBoolean(HookEntry.KEY_ENABLED, true)
                    .apply();

            refreshPreview();
            ensureScopeIfRoot("com.android.settings");
            Toast.makeText(this, "已生成透明文字 Logo！", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "生成文字 Logo 失敗：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveLogoFromUri(Uri uri) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return;
            Bitmap raw = BitmapFactory.decodeStream(is);
            is.close();
            if (raw == null) return;

            int maxW = 800, maxH = 400;
            Bitmap scaled = raw;
            if (raw.getWidth() > maxW || raw.getHeight() > maxH) {
                float ratio = Math.min((float) maxW / raw.getWidth(), (float) maxH / raw.getHeight());
                scaled = Bitmap.createScaledBitmap(raw,
                        Math.max(1, Math.round(raw.getWidth() * ratio)),
                        Math.max(1, Math.round(raw.getHeight() * ratio)), true);
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.PNG, 100, baos);
            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

            prefs.edit()
                    .putString(HookEntry.KEY_LOGO_BASE64, b64)
                    .putBoolean(HookEntry.KEY_ENABLED, true)
                    .apply();

            refreshPreview();
            ensureScopeIfRoot("com.android.settings");
            Toast.makeText(this, "已儲存 Logo 圖片！", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "處理 Logo 失敗：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveBgFromUri(Uri uri) {
        try {
            String mime = getContentResolver().getType(uri);
            String bgType = (mime != null && mime.startsWith("video/")) ? "video" : "image";

            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return;
            File outFile = new File(getFilesDir(), MediaProvider.BG_FILENAME);
            FileOutputStream fos = new FileOutputStream(outFile);
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
            fos.close();
            is.close();

            prefs.edit()
                    .putString(HookEntry.KEY_BG_TYPE, bgType)
                    .putLong(HookEntry.KEY_BG_VERSION, System.currentTimeMillis())
                    .apply();

            refreshBgPreview();
            ensureScopeIfRoot("com.android.settings");
            Toast.makeText(this, "video".equals(bgType) ? "已儲存背景影片！" : "已儲存背景圖片！", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "儲存背景失敗：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void refreshPreview() {
        if (previewImage == null || previewHint == null) return;
        boolean enabled = prefs.getBoolean(HookEntry.KEY_ENABLED, false);
        String b64 = prefs.getString(HookEntry.KEY_LOGO_BASE64, null);
        if (enabled && b64 != null && !b64.isEmpty()) {
            try {
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp != null) {
                    previewImage.setImageBitmap(bmp);
                    int h = prefs.getInt(HookEntry.KEY_HEIGHT_DP, 34);
                    ViewGroup.LayoutParams lp = previewImage.getLayoutParams();
                    if (lp != null) {
                        lp.height = dp(h);
                        previewImage.setLayoutParams(lp);
                    }
                    previewImage.setVisibility(View.VISIBLE);
                    previewHint.setVisibility(View.GONE);
                    return;
                }
            } catch (Throwable ignored) {}
        }
        previewImage.setVisibility(View.GONE);
        previewHint.setVisibility(View.VISIBLE);
    }

    private void refreshBgPreview() {
        if (bgStatusText == null || bgPreviewImage == null) return;
        String bgType = prefs.getString(HookEntry.KEY_BG_TYPE, "none");
        File f = new File(getFilesDir(), MediaProvider.BG_FILENAME);
        if ("video".equals(bgType) && f.exists()) {
            float mb = f.length() / (1024f * 1024f);
            bgStatusText.setText(String.format("目前背景：自訂影片 (%.2f MB，靜音循環播放)", mb));
            bgStatusText.setTextColor(COL_ACCENT);
            bgPreviewImage.setVisibility(View.GONE);
        } else if ("image".equals(bgType) && f.exists()) {
            bgStatusText.setText("目前背景：自訂圖片");
            bgStatusText.setTextColor(COL_ACCENT);
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bmp != null) {
                bgPreviewImage.setImageBitmap(bmp);
                bgPreviewImage.setVisibility(View.VISIBLE);
            } else {
                bgPreviewImage.setVisibility(View.GONE);
            }
        } else {
            bgStatusText.setText("尚未設定自訂背景（使用系統預設）");
            bgStatusText.setTextColor(COL_TEXT_SECONDARY);
            bgPreviewImage.setVisibility(View.GONE);
        }
    }

    // =========================================================================
    // Settings UI Global Background (3 Modes: Fixed / Grouped / Random)
    // =========================================================================
    private void buildSettingsBgSection(LinearLayout body) {
        body.addView(makeSectionTitle("設定介面全域背景（圖片 / 動態影片）"));

        sbgModeButtons.clear();
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeSbgModeBtn("關閉", HookEntry.SBG_MODE_OFF), modeBtnParams(true));
        row1.addView(makeSbgModeBtn("1. 始終固定", HookEntry.SBG_MODE_FIXED), modeBtnParams(false));
        body.addView(row1, marginParams(0, 0, 0, dp(8)));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(makeSbgModeBtn("2. 分組主題", HookEntry.SBG_MODE_GROUPED), modeBtnParams(true));
        row2.addView(makeSbgModeBtn("3. 全部隨機", HookEntry.SBG_MODE_RANDOM), modeBtnParams(false));
        body.addView(row2, marginParams(0, 0, 0, dp(12)));

        sbgModePanel = new LinearLayout(this);
        sbgModePanel.setOrientation(LinearLayout.VERTICAL);
        body.addView(sbgModePanel, marginParams(0, 0, 0, dp(8)));

        // Scrim opacity slider
        sbgScrimContainer = new LinearLayout(this);
        sbgScrimContainer.setOrientation(LinearLayout.VERTICAL);

        int savedScrim = prefs.getInt(HookEntry.KEY_SBG_SCRIM_ALPHA, 35);
        TextView scrimTitle = new TextView(this);
        scrimTitle.setText("背景深色遮罩濃度（確保文字清晰，預設 35%）");
        scrimTitle.setTextColor(COL_TEXT_PRIMARY);
        scrimTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sbgScrimContainer.addView(scrimTitle, marginParams(0, dp(4), 0, dp(6)));

        LinearLayout scrimRow = new LinearLayout(this);
        scrimRow.setOrientation(LinearLayout.HORIZONTAL);
        scrimRow.setGravity(Gravity.CENTER_VERTICAL);

        SeekBar scrimSeek = new SeekBar(this);
        scrimSeek.setMax(80);
        scrimSeek.setProgress(Math.max(0, Math.min(80, savedScrim)));
        scrimRow.addView(scrimSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView scrimVal = new TextView(this);
        scrimVal.setText(savedScrim + "%");
        scrimVal.setTextColor(COL_ACCENT);
        scrimVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        scrimVal.setPadding(dp(12), 0, dp(4), 0);
        scrimRow.addView(scrimVal);

        scrimSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                scrimVal.setText(progress + "%");
                if (fromUser) {
                    prefs.edit().putInt(HookEntry.KEY_SBG_SCRIM_ALPHA, progress).apply();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                ensureScopeIfRoot("com.android.settings");
            }
        });
        sbgScrimContainer.addView(scrimRow, marginParams(0, 0, 0, dp(10)));
        body.addView(sbgScrimContainer, marginParams(0, 0, 0, dp(4)));

        refreshSbgModeUi();
    }

    private LinearLayout.LayoutParams modeBtnParams(boolean hasRightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (hasRightMargin) lp.setMargins(0, 0, dp(8), 0);
        return lp;
    }

    private Button makeSbgModeBtn(String label, final String mode) {
        Button btn = makePillButton(label, 0xFF232836, COL_TEXT_PRIMARY);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putString(HookEntry.KEY_SBG_MODE, mode).apply();
                refreshSbgModeUi();
                if (!HookEntry.SBG_MODE_OFF.equals(mode)) {
                    ensureScopeIfRoot("com.android.settings");
                }
            }
        });
        sbgModeButtons.put(mode, btn);
        return btn;
    }

    private void refreshSbgModeUi() {
        if (sbgModePanel == null) return;
        String mode = prefs.getString(HookEntry.KEY_SBG_MODE, HookEntry.SBG_MODE_OFF);

        for (Map.Entry<String, Button> entry : sbgModeButtons.entrySet()) {
            boolean active = entry.getKey().equals(mode);
            Button btn = entry.getValue();
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(active ? COL_ACCENT : 0xFF232836);
            btn.setBackground(bg);
            btn.setTextColor(active ? COL_ACCENT_DARK : COL_TEXT_PRIMARY);
        }

        if (sbgScrimContainer != null) {
            sbgScrimContainer.setVisibility(HookEntry.SBG_MODE_OFF.equals(mode) ? View.GONE : View.VISIBLE);
        }

        sbgModePanel.removeAllViews();

        if (HookEntry.SBG_MODE_OFF.equals(mode)) {
            LinearLayout card = makeSubCard();
            TextView hint = new TextView(this);
            hint.setText("已關閉設定介面全域背景（使用系統預設）");
            hint.setTextColor(COL_TEXT_SECONDARY);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            card.addView(hint);
            sbgModePanel.addView(card, marginParams(0, 0, 0, dp(8)));
        } else if (HookEntry.SBG_MODE_FIXED.equals(mode)) {
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_FIXED, "始終固定背景", "所有設定頁面（主頁與子頁面）共用同一背景"),
                marginParams(0, 0, 0, dp(8))
            );
        } else if (HookEntry.SBG_MODE_GROUPED.equals(mode)) {
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_HOME, "設定主頁", "設定主畫面專用主題"),
                marginParams(0, 0, 0, dp(8))
            );
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_NETWORK, "網路與連線", "Wi-Fi / 行動網路 / 藍牙 / 連線與共享 / VPN 等"),
                marginParams(0, 0, 0, dp(8))
            );
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_PERSONAL, "個人化與顯示", "桌布 / 顯示與亮度 / 聲音 / 通知與狀態列等"),
                marginParams(0, 0, 0, dp(8))
            );
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_SYSTEM, "系統與裝置", "電池 / 儲存 / 應用程式 / 隱私安全 / 關於手機等"),
                marginParams(0, 0, 0, dp(8))
            );
            sbgModePanel.addView(
                makeSbgSlotCard(HookEntry.SLOT_OTHER, "其他分組（預設回退）", "未歸類或未單獨設定的分組會回退使用此主題"),
                marginParams(0, 0, 0, dp(8))
            );
        } else if (HookEntry.SBG_MODE_RANDOM.equals(mode)) {
            boolean fixHome = prefs.getBoolean(HookEntry.KEY_SBG_RANDOM_FIX_HOME, false);
            sbgModePanel.addView(makeSwitchRow(
                "固定設定主頁（僅隨機子頁面）",
                "開啟後主頁使用下方指定背景，子頁面從素材池隨機切換",
                fixHome,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.edit().putBoolean(HookEntry.KEY_SBG_RANDOM_FIX_HOME, isChecked).apply();
                        refreshSbgModeUi();
                        ensureScopeIfRoot("com.android.settings");
                    }
                }
            ));

            if (fixHome) {
                sbgModePanel.addView(
                    makeSbgSlotCard(HookEntry.SLOT_HOME, "固定主頁背景", "設定主頁固定顯示此圖片或影片"),
                    marginParams(0, dp(4), 0, dp(10))
                );
            }

            // Random pool card
            LinearLayout poolCard = makeSubCard();
            poolCard.setGravity(Gravity.START);

            List<String[]> items = parseSbgPool();
            TextView poolTitle = new TextView(this);
            poolTitle.setText("隨機素材池（共 " + items.size() + " 個項目）");
            poolTitle.setTextColor(COL_TEXT_PRIMARY);
            poolTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            poolCard.addView(poolTitle, marginParams(0, 0, 0, dp(6)));

            if (items.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText("尚未新增素材，請點擊下方按鈕新增多個圖片或影片");
                empty.setTextColor(COL_TEXT_SECONDARY);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                poolCard.addView(empty, marginParams(0, 0, 0, dp(10)));
            } else {
                File sbgDir = new File(getFilesDir(), MediaProvider.SBG_DIR);
                for (int i = 0; i < items.size(); i++) {
                    final String fileName = items.get(i)[0];
                    String type = items.get(i)[1];
                    File f = new File(sbgDir, fileName);
                    float mb = f.exists() ? (f.length() / (1024f * 1024f)) : 0f;

                    LinearLayout itemRow = new LinearLayout(this);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);
                    itemRow.setPadding(0, dp(6), 0, dp(6));

                    TextView label = new TextView(this);
                    label.setText((i + 1) + ". " + ("video".equals(type) ? "影片" : "圖片")
                            + String.format(" (%.2f MB)", mb));
                    label.setTextColor(COL_ACCENT);
                    label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    itemRow.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    Button delBtn = makePillButton("刪除", 0xFF2B2228, 0xFFFFB4AB);
                    delBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
                    delBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            removeSbgPoolItem(fileName);
                        }
                    });
                    itemRow.addView(delBtn);
                    poolCard.addView(itemRow, marginParams(0, 0, 0, dp(2)));
                }
            }

            LinearLayout poolBtnRow = new LinearLayout(this);
            poolBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            Button addBtn = makePillButton("新增圖片 / 影片", COL_ACCENT, COL_ACCENT_DARK);
            addBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickMediaForSbgPool();
                }
            });
            Button clearBtn = makePillButton("清空全部", 0xFF232836, COL_TEXT_PRIMARY);
            clearBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    clearSbgPool();
                }
            });
            LinearLayout.LayoutParams plp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
            plp1.setMargins(0, 0, dp(8), 0);
            poolBtnRow.addView(addBtn, plp1);
            poolBtnRow.addView(clearBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            poolCard.addView(poolBtnRow, marginParams(0, dp(8), 0, 0));

            sbgModePanel.addView(poolCard, marginParams(0, 0, 0, dp(8)));
        }
    }

    private LinearLayout makeSbgSlotCard(final String slot, String title, String subtitle) {
        LinearLayout card = makeSubCard();
        card.setGravity(Gravity.START);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(COL_TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        card.addView(t);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(COL_TEXT_SECONDARY);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setPadding(0, dp(2), 0, dp(6));
        card.addView(sub);

        String type = prefs.getString("sbg_type_" + slot, "none");
        File f = new File(new File(getFilesDir(), MediaProvider.SBG_DIR), "slot_" + slot);
        TextView status = new TextView(this);
        if ("video".equals(type) && f.exists()) {
            float mb = f.length() / (1024f * 1024f);
            status.setText(String.format("目前：自訂影片 (%.2f MB，靜音循環)", mb));
            status.setTextColor(COL_ACCENT);
        } else if ("image".equals(type) && f.exists()) {
            float mb = f.length() / (1024f * 1024f);
            status.setText(String.format("目前：自訂圖片 (%.2f MB)", mb));
            status.setTextColor(COL_ACCENT);
        } else {
            status.setText("目前：未設定");
            status.setTextColor(COL_TEXT_SECONDARY);
        }
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        card.addView(status, marginParams(0, 0, 0, dp(10)));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pickBtn = makePillButton("選擇圖片 / 影片", COL_ACCENT, COL_ACCENT_DARK);
        pickBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickMediaForSbgSlot(slot);
            }
        });
        Button clearBtn = makePillButton("清除", 0xFF232836, COL_TEXT_PRIMARY);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearSbgSlot(slot);
            }
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f);
        lp1.setMargins(0, 0, dp(8), 0);
        btnRow.addView(pickBtn, lp1);
        btnRow.addView(clearBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(btnRow);

        return card;
    }

    private void pickMediaForSbgSlot(String slot) {
        pendingSbgSlot = slot;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        startActivityForResult(intent, REQ_PICK_SBG_SLOT);
    }

    private void pickMediaForSbgPool() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        startActivityForResult(intent, REQ_PICK_SBG_POOL);
    }

    private void copyUriToFile(Uri uri, File outFile) throws Exception {
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new Exception("無法開啟檔案");
        FileOutputStream fos = new FileOutputStream(outFile);
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) > 0) {
            fos.write(buf, 0, n);
        }
        fos.flush();
        fos.close();
        is.close();
    }

    private void saveSbgSlotFromUri(String slot, Uri uri) {
        try {
            String mime = getContentResolver().getType(uri);
            String type = (mime != null && mime.startsWith("video/")) ? "video" : "image";
            File outFile = new File(new File(getFilesDir(), MediaProvider.SBG_DIR), "slot_" + slot);
            copyUriToFile(uri, outFile);

            prefs.edit()
                    .putString("sbg_type_" + slot, type)
                    .putLong("sbg_ver_" + slot, System.currentTimeMillis())
                    .apply();

            refreshSbgModeUi();
            ensureScopeIfRoot("com.android.settings");
            Toast.makeText(this, "video".equals(type) ? "已儲存設定背景影片！" : "已儲存設定背景圖片！", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "儲存失敗：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void clearSbgSlot(String slot) {
        File f = new File(new File(getFilesDir(), MediaProvider.SBG_DIR), "slot_" + slot);
        if (f.exists()) f.delete();
        prefs.edit()
                .putString("sbg_type_" + slot, "none")
                .putLong("sbg_ver_" + slot, System.currentTimeMillis())
                .apply();
        refreshSbgModeUi();
        Toast.makeText(this, "已清除此欄位背景", Toast.LENGTH_SHORT).show();
    }

    private List<String[]> parseSbgPool() {
        List<String[]> list = new ArrayList<String[]>();
        String raw = prefs.getString(HookEntry.KEY_SBG_POOL, "");
        if (raw == null || raw.isEmpty()) return list;
        for (String p : raw.split(",")) {
            int sep = p.indexOf('|');
            if (sep > 0 && sep < p.length() - 1) {
                String fn = p.substring(0, sep).trim();
                String tp = p.substring(sep + 1).trim();
                if (!fn.isEmpty() && ("image".equals(tp) || "video".equals(tp))) {
                    list.add(new String[]{fn, tp});
                }
            }
        }
        return list;
    }

    private void saveSbgPool(List<String[]> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(items.get(i)[0]).append('|').append(items.get(i)[1]);
        }
        prefs.edit().putString(HookEntry.KEY_SBG_POOL, sb.toString()).apply();
    }

    private void addSbgPoolFromUri(Uri uri) {
        try {
            String mime = getContentResolver().getType(uri);
            String type = (mime != null && mime.startsWith("video/")) ? "video" : "image";
            String fileName = "pool_" + System.currentTimeMillis();
            File outFile = new File(new File(getFilesDir(), MediaProvider.SBG_DIR), fileName);
            copyUriToFile(uri, outFile);

            List<String[]> items = parseSbgPool();
            items.add(new String[]{fileName, type});
            saveSbgPool(items);

            refreshSbgModeUi();
            ensureScopeIfRoot("com.android.settings");
            Toast.makeText(this, "已新增至隨機素材池（共 " + items.size() + " 項）", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "新增失敗：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void removeSbgPoolItem(String fileName) {
        List<String[]> items = parseSbgPool();
        List<String[]> next = new ArrayList<String[]>();
        for (String[] it : items) {
            if (it[0].equals(fileName)) {
                File f = new File(new File(getFilesDir(), MediaProvider.SBG_DIR), fileName);
                if (f.exists()) f.delete();
            } else {
                next.add(it);
            }
        }
        saveSbgPool(next);
        refreshSbgModeUi();
        Toast.makeText(this, "已從隨機素材池移除", Toast.LENGTH_SHORT).show();
    }

    private void clearSbgPool() {
        List<String[]> items = parseSbgPool();
        File dir = new File(getFilesDir(), MediaProvider.SBG_DIR);
        for (String[] it : items) {
            File f = new File(dir, it[0]);
            if (f.exists()) f.delete();
        }
        prefs.edit().putString(HookEntry.KEY_SBG_POOL, "").apply();
        refreshSbgModeUi();
        Toast.makeText(this, "已清空隨機素材池", Toast.LENGTH_SHORT).show();
    }
}
