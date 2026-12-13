package com.custom.realmelogo;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * 統一管理 LSPosed 作用域（Scope）的查詢、申請、取消與 Root 自動同步。
 *
 * <p>支援三層機制：
 * 1. 官方 libxposed XposedService (getScope / requestScope / removeScope)
 * 2. Root 下 LSPosed CLI（若框架提供 cli 二進位檔，可免彈窗即時生效）
 * 3. Root 下直接讀寫 /data/adb/lspd/config/modules_config.db
 */
public final class ScopeManager {

    public static final String MODULE_PKG = "com.custom.realmelogo";
    public static final String PKG_SETTINGS = "com.android.settings";
    public static final String PKG_LAUNCHER = "com.android.launcher";

    private static final String LSPD_DB_PATH = "/data/adb/lspd/config/modules_config.db";
    private static final String[] CLI_CANDIDATES = new String[]{
            "/data/adb/lspd/bin/cli",
            "/data/adb/lspd/cli",
            "/data/adb/modules/zygisk_lsposed/bin/cli",
            "/data/adb/modules/riru_lsposed/bin/cli"
    };

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();

    private static volatile XposedService sXposedService = null;
    private static volatile boolean sServiceListenerRegistered = false;
    private static volatile String sDetectedCliPath = null;
    private static volatile boolean sCliChecked = false;

    private static final CopyOnWriteArrayList<Runnable> sServiceListeners = new CopyOnWriteArrayList<Runnable>();

    private ScopeManager() {}

    public static final class ScopeSnapshot {
        public final Set<String> scopes;
        public final String source;
        public final boolean available;

        public ScopeSnapshot(Set<String> scopes, String source, boolean available) {
            this.scopes = scopes;
            this.source = source;
            this.available = available;
        }

        public boolean contains(String pkg) {
            return scopes != null && scopes.contains(pkg);
        }
    }

    public static final class ScopeOpResult {
        public final boolean success;
        public final boolean needsRebootHint;
        public final String method;
        public final String message;

        public ScopeOpResult(boolean success, boolean needsRebootHint, String method, String message) {
            this.success = success;
            this.needsRebootHint = needsRebootHint;
            this.method = method;
            this.message = message;
        }
    }

    public interface SnapshotCallback {
        void onResult(ScopeSnapshot snapshot);
    }

    public interface OpCallback {
        void onComplete(ScopeOpResult result);
    }

    public static final class SyncSummary {
        public final List<String> added = new ArrayList<String>();
        public final List<String> removed = new ArrayList<String>();
        public final List<String> failed = new ArrayList<String>();
        public boolean needsRebootHint = false;
        public String method = "";
    }

    public interface SyncCallback {
        void onComplete(SyncSummary summary);
    }

    /**
     * 初始化 XposedService 監聽（整個 Process 只註冊一次，避免 Activity 重建後遺失 Service 參照）。
     */
    public static synchronized void init() {
        if (sServiceListenerRegistered) return;
        sServiceListenerRegistered = true;
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService service) {
                    sXposedService = service;
                    notifyServiceStateChanged();
                }

                @Override
                public void onServiceDied(XposedService service) {
                    if (sXposedService == service) {
                        sXposedService = null;
                    }
                    notifyServiceStateChanged();
                }
            });
        } catch (Throwable ignored) {}
    }

    public static void addServiceStateListener(Runnable listener) {
        if (listener != null && !sServiceListeners.contains(listener)) {
            sServiceListeners.add(listener);
        }
    }

    public static void removeServiceStateListener(Runnable listener) {
        if (listener != null) {
            sServiceListeners.remove(listener);
        }
    }

    private static void notifyServiceStateChanged() {
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                for (Runnable r : sServiceListeners) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    public static boolean isServiceConnected() {
        return sXposedService != null;
    }

    public static String getFrameworkSummary() {
        XposedService svc = sXposedService;
        if (svc == null) {
            return "未連線（需 LSPosed 支援 libxposed 服務）";
        }
        try {
            String name = svc.getFrameworkName();
            String ver = svc.getFrameworkVersion();
            int api = svc.getApiVersion();
            return (name != null ? name : "Xposed") + " " + (ver != null ? ver : "") + " (API " + api + ")";
        } catch (Throwable t) {
            return "已連線";
        }
    }

    /**
     * 非同步查詢目前實際生效的作用域清單。
     */
    public static void queryScopesAsync(final Context ctx, final boolean hasRoot, final SnapshotCallback cb) {
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        IO_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                final ScopeSnapshot snap = queryScopesBlocking(appCtx, hasRoot);
                if (cb != null) {
                    MAIN_HANDLER.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(snap);
                        }
                    });
                }
            }
        });
    }

    private static ScopeSnapshot queryScopesBlocking(Context ctx, boolean hasRoot) {
        // 1. 優先透過 XposedService 讀取（直接來自 lspd 記憶體狀態）
        XposedService svc = sXposedService;
        if (svc != null) {
            try {
                List<String> list = svc.getScope();
                Set<String> set = new HashSet<String>();
                if (list != null) {
                    set.addAll(list);
                }
                return new ScopeSnapshot(set, "XposedService", true);
            } catch (Throwable ignored) {}
        }

        if (hasRoot) {
            // 2. 嘗試 LSPosed CLI
            String cli = findCliPath();
            if (cli != null) {
                Set<String> cliScopes = queryScopesViaCli(cli);
                if (cliScopes != null) {
                    return new ScopeSnapshot(cliScopes, "LSPosed CLI", true);
                }
            }
            // 3. 嘗試直接讀取 modules_config.db
            Set<String> dbScopes = queryScopesViaRootDb(ctx);
            if (dbScopes != null) {
                return new ScopeSnapshot(dbScopes, "LSPosed DB", true);
            }
        }

        return new ScopeSnapshot(Collections.<String>emptySet(), "未知", false);
    }

    /**
     * 申請／加入指定應用的作用域。
     *
     * @param preferSilentRoot 若為 true 且具備 Root 權限，優先嘗試透過 Root CLI 免彈窗加入。
     */
    public static void requestScopeAsync(
            final Context ctx,
            final String pkgName,
            final boolean hasRoot,
            final boolean preferSilentRoot,
            final OpCallback cb) {
        if (!isValidPackageName(pkgName)) {
            postOpResult(cb, new ScopeOpResult(false, false, "", "無效的套件名稱"));
            return;
        }
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        IO_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                // 若 XposedService 已連線，先檢查是否已在作用域內
                XposedService svc = sXposedService;
                if (svc != null) {
                    try {
                        List<String> current = svc.getScope();
                        if (current != null && current.contains(pkgName)) {
                            postOpResult(cb, new ScopeOpResult(true, false, "XposedService", "已在作用域內"));
                            return;
                        }
                    } catch (Throwable ignored) {}
                }

                // 若有 Root 且偏好靜默管理，優先嘗試 LSPosed CLI（即時生效且免彈窗）
                if (hasRoot && preferSilentRoot) {
                    String cli = findCliPath();
                    if (cli != null && addScopeViaCli(cli, pkgName)) {
                        postOpResult(cb, new ScopeOpResult(true, false, "LSPosed CLI", "已透過 Root CLI 加入作用域"));
                        return;
                    }
                }

                // 透過 XposedService 正式申請作用域（會彈出 LSPosed 確認對話框）
                if (svc != null) {
                    try {
                        svc.requestScope(Collections.singletonList(pkgName), new XposedService.OnScopeEventListener() {
                            @Override
                            public void onScopeRequestApproved(List<String> approved) {
                                boolean ok = approved != null && approved.contains(pkgName);
                                if (!ok) {
                                    // 再向服務確認一次
                                    try {
                                        List<String> now = svc.getScope();
                                        ok = now != null && now.contains(pkgName);
                                    } catch (Throwable ignored) {}
                                }
                                if (ok) {
                                    postOpResult(cb, new ScopeOpResult(true, false, "XposedService", "已核准作用域"));
                                } else {
                                    postOpResult(cb, new ScopeOpResult(false, false, "XposedService", "作用域申請未獲核准"));
                                }
                            }

                            @Override
                            public void onScopeRequestFailed(String message) {
                                // 若服務端申請失敗但有 Root，退回嘗試 Root 自動寫入
                                if (hasRoot) {
                                    IO_EXECUTOR.execute(new Runnable() {
                                        @Override
                                        public void run() {
                                            ScopeOpResult fallback = addScopeViaRootFallback(appCtx, pkgName);
                                            if (fallback.success) {
                                                postOpResult(cb, fallback);
                                            } else {
                                                String err = (message != null && !message.isEmpty()) ? message : fallback.message;
                                                postOpResult(cb, new ScopeOpResult(false, false, "XposedService", err));
                                            }
                                        }
                                    });
                                } else {
                                    postOpResult(cb, new ScopeOpResult(false, false, "XposedService",
                                            (message != null && !message.isEmpty()) ? message : "使用者拒絕或申請失敗"));
                                }
                            }
                        });
                        return;
                    } catch (Throwable t) {
                        // XposedService 呼叫異常時，若有 Root 則繼續往下走 Root fallback
                        if (!hasRoot) {
                            postOpResult(cb, new ScopeOpResult(false, false, "XposedService",
                                    "呼叫 XposedService 失敗：" + t.getMessage()));
                            return;
                        }
                    }
                }

                // 無 XposedService（或呼叫失敗），使用 Root 自動管理
                if (hasRoot) {
                    postOpResult(cb, addScopeViaRootFallback(appCtx, pkgName));
                    return;
                }

                postOpResult(cb, new ScopeOpResult(false, false, "",
                        "未連線至 LSPosed 服務且無 Root 權限，請至 LSPosed 管理器手動勾選作用域"));
            }
        });
    }

    /**
     * 取消／移除指定應用的作用域。
     */
    public static void removeScopeAsync(
            final Context ctx,
            final String pkgName,
            final boolean hasRoot,
            final OpCallback cb) {
        if (!isValidPackageName(pkgName)) {
            postOpResult(cb, new ScopeOpResult(false, false, "", "無效的套件名稱"));
            return;
        }
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        IO_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                // 1. 優先透過 XposedService.removeScope 取消（即時生效）
                XposedService svc = sXposedService;
                if (svc != null) {
                    try {
                        List<String> before = svc.getScope();
                        if (before != null && !before.contains(pkgName)) {
                            postOpResult(cb, new ScopeOpResult(true, false, "XposedService", "原就不在作用域內"));
                            return;
                        }
                        svc.removeScope(Collections.singletonList(pkgName));
                        List<String> after = svc.getScope();
                        if (after == null || !after.contains(pkgName)) {
                            postOpResult(cb, new ScopeOpResult(true, false, "XposedService", "已透過 XposedService 取消作用域"));
                            return;
                        }
                    } catch (Throwable ignored) {}
                }

                // 2. 透過 Root（CLI 或 DB）移除
                if (hasRoot) {
                    postOpResult(cb, removeScopeViaRootFallback(appCtx, pkgName));
                    return;
                }

                postOpResult(cb, new ScopeOpResult(false, false, "",
                        "未連線至 LSPosed 服務且無 Root 權限，僅停用本地開關（請至 LSPosed 手動取消勾選）"));
            }
        });
    }

    /**
     * 有 Root 時自動同步自身作用域（依照 App 內開關狀態自動補齊缺少的作用域並移除已停用的作用域）。
     */
    public static void autoSyncScopesIfRootAsync(
            final Context ctx,
            final boolean hasRoot,
            final boolean wantSettings,
            final boolean wantLauncher,
            final SyncCallback cb) {
        if (!hasRoot) {
            if (cb != null) {
                MAIN_HANDLER.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onComplete(new SyncSummary());
                    }
                });
            }
            return;
        }
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        IO_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                final SyncSummary summary = new SyncSummary();
                ScopeSnapshot snap = queryScopesBlocking(appCtx, true);

                syncSingleScopeBlocking(appCtx, PKG_SETTINGS, wantSettings, snap, summary);
                syncSingleScopeBlocking(appCtx, PKG_LAUNCHER, wantLauncher, snap, summary);

                if (cb != null) {
                    MAIN_HANDLER.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onComplete(summary);
                        }
                    });
                }
            }
        });
    }

    private static void syncSingleScopeBlocking(
            Context ctx,
            String pkgName,
            boolean wantEnabled,
            ScopeSnapshot currentSnap,
            SyncSummary summary) {
        boolean currentlyActive = currentSnap.available && currentSnap.contains(pkgName);
        if (currentSnap.available && currentlyActive == wantEnabled) {
            return;
        }

        if (wantEnabled) {
            // 有 Root 時優先使用 CLI（免彈窗即時生效），其次 DB
            ScopeOpResult res = addScopeViaRootFallback(ctx, pkgName);
            if (res.success) {
                summary.added.add(pkgName);
                summary.method = res.method;
                if (res.needsRebootHint) summary.needsRebootHint = true;
            } else {
                summary.failed.add(pkgName + " (" + res.message + ")");
            }
        } else {
            // 取消作用域：若 XposedService 可用優先直接 removeScope（免彈窗且即時生效）
            boolean removed = false;
            XposedService svc = sXposedService;
            if (svc != null) {
                try {
                    svc.removeScope(Collections.singletonList(pkgName));
                    List<String> after = svc.getScope();
                    if (after == null || !after.contains(pkgName)) {
                        removed = true;
                        summary.removed.add(pkgName);
                        summary.method = "XposedService";
                    }
                } catch (Throwable ignored) {}
            }
            if (!removed) {
                ScopeOpResult res = removeScopeViaRootFallback(ctx, pkgName);
                if (res.success) {
                    summary.removed.add(pkgName);
                    summary.method = res.method;
                    if (res.needsRebootHint) summary.needsRebootHint = true;
                } else {
                    summary.failed.add(pkgName + " (" + res.message + ")");
                }
            }
        }
    }

    private static ScopeOpResult addScopeViaRootFallback(Context ctx, String pkgName) {
        String cli = findCliPath();
        if (cli != null && addScopeViaCli(cli, pkgName)) {
            return new ScopeOpResult(true, false, "LSPosed CLI", "已透過 Root CLI 加入作用域");
        }
        String err = modifyScopeViaRootDb(ctx, pkgName, true);
        if (err == null) {
            return new ScopeOpResult(true, true, "LSPosed DB",
                    "已透過 Root 寫入 LSPosed 作用域資料庫（若未即時生效請重啟裝置）");
        }
        return new ScopeOpResult(false, false, "Root", err);
    }

    private static ScopeOpResult removeScopeViaRootFallback(Context ctx, String pkgName) {
        String cli = findCliPath();
        if (cli != null && removeScopeViaCli(cli, pkgName)) {
            return new ScopeOpResult(true, false, "LSPosed CLI", "已透過 Root CLI 移除作用域");
        }
        String err = modifyScopeViaRootDb(ctx, pkgName, false);
        if (err == null) {
            return new ScopeOpResult(true, true, "LSPosed DB",
                    "已透過 Root 從 LSPosed 資料庫移除作用域（若未即時生效請重啟裝置）");
        }
        return new ScopeOpResult(false, false, "Root", err);
    }

    // =========================================================================
    // LSPosed CLI 輔助方法
    // =========================================================================

    private static String findCliPath() {
        if (sCliChecked) return sDetectedCliPath;
        sCliChecked = true;
        for (String path : CLI_CANDIDATES) {
            ShellResult r = runSu("[ -x '" + path + "' ] && echo FOUND");
            if (r.exitCode == 0 && r.stdout.contains("FOUND")) {
                sDetectedCliPath = path;
                return path;
            }
        }
        return null;
    }

    private static Set<String> queryScopesViaCli(String cliPath) {
        ShellResult r = runSu("'" + cliPath + "' scope ls " + MODULE_PKG);
        if (r.exitCode != 0) return null;
        Set<String> result = new HashSet<String>();
        String[] lines = r.stdout.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("-") || trimmed.startsWith("APP_PACKAGE")) continue;
            // 相容 Vector CLI 表格格式 ("com.android.settings  0") 與 LSPosed CLI ("com.android.settings/0")
            String firstToken = trimmed.split("\\s+")[0];
            int slash = firstToken.indexOf('/');
            String pkg = slash > 0 ? firstToken.substring(0, slash).trim() : firstToken;
            if (pkg.contains(".") && isValidPackageName(pkg)) {
                result.add(pkg);
            }
        }
        return result;
    }

    private static boolean addScopeViaCli(String cliPath, String pkgName) {
        // 先嘗試確保模組本身已啟用
        runSu("'" + cliPath + "' modules enable " + MODULE_PKG + " >/dev/null 2>&1 || true");
        // 1. Vector CLI: scope add <module_pkg> <pkg>/0
        ShellResult r0 = runSu("'" + cliPath + "' scope add " + MODULE_PKG + " " + pkgName + "/0");
        if (r0.exitCode == 0) {
            return true;
        }
        // 2. LSPosed_mod CLI: scope set -a <module_pkg> <pkg>/0
        ShellResult r1 = runSu("'" + cliPath + "' scope set -a " + MODULE_PKG + " " + pkgName + "/0");
        if (r1.exitCode == 0) {
            return true;
        }
        // 3. 相容不帶 /0 的舊版格式
        ShellResult r2 = runSu("'" + cliPath + "' scope set -a " + MODULE_PKG + " " + pkgName);
        return r2.exitCode == 0;
    }

    private static boolean removeScopeViaCli(String cliPath, String pkgName) {
        // 1. Vector CLI: scope rm <module_pkg> <pkg>/0
        ShellResult r0 = runSu("'" + cliPath + "' scope rm " + MODULE_PKG + " " + pkgName + "/0");
        if (r0.exitCode == 0) {
            return true;
        }
        // 2. LSPosed_mod CLI: scope set -d <module_pkg> <pkg>/0
        ShellResult r1 = runSu("'" + cliPath + "' scope set -d " + MODULE_PKG + " " + pkgName + "/0");
        if (r1.exitCode == 0) {
            return true;
        }
        // 3. 相容不帶 /0 的舊版格式
        ShellResult r2 = runSu("'" + cliPath + "' scope set -d " + MODULE_PKG + " " + pkgName);
        return r2.exitCode == 0;
    }

    // =========================================================================
    // LSPosed modules_config.db Root 讀寫輔助方法
    // =========================================================================

    private static Set<String> queryScopesViaRootDb(Context ctx) {
        File cacheDir = ctx.getCacheDir();
        if (cacheDir == null) return null;
        File tmpDb = new File(cacheDir, "lspd_read_tmp.db");
        File tmpWal = new File(cacheDir, "lspd_read_tmp.db-wal");
        File tmpShm = new File(cacheDir, "lspd_read_tmp.db-shm");

        SQLiteDatabase db = null;
        try {
            if (!copyLspdDbToTmp(tmpDb)) {
                return null;
            }
            db = SQLiteDatabase.openDatabase(tmpDb.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            DbSchema schema = detectSchema(db);
            if (schema == null) return null;

            Integer mid = findModuleId(db, schema);
            if (mid == null) return new HashSet<String>();

            Set<String> scopes = new HashSet<String>();
            Cursor c = null;
            try {
                c = db.rawQuery(
                        "SELECT " + schema.scopePkgCol + " FROM scope WHERE " + schema.scopeMidCol + " = ?",
                        new String[]{String.valueOf(mid)}
                );
                if (c != null && c.moveToFirst()) {
                    do {
                        String pkg = c.getString(0);
                        if (pkg != null && !pkg.isEmpty()) {
                            scopes.add(pkg);
                        }
                    } while (c.moveToNext());
                }
            } finally {
                if (c != null) c.close();
            }
            return scopes;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (db != null) {
                try { db.close(); } catch (Throwable ignored) {}
            }
            deleteQuietly(tmpDb);
            deleteQuietly(tmpWal);
            deleteQuietly(tmpShm);
        }
    }

    /**
     * 透過 Root 修改 /data/adb/lspd/config/modules_config.db。
     *
     * @return 成功回傳 null，失敗回傳錯誤訊息。
     */
    private static String modifyScopeViaRootDb(Context ctx, String targetPkg, boolean add) {
        File cacheDir = ctx.getCacheDir();
        if (cacheDir == null) return "無法存取快取目錄";

        File tmpDb = new File(cacheDir, "lspd_write_tmp.db");
        File tmpWal = new File(cacheDir, "lspd_write_tmp.db-wal");
        File tmpShm = new File(cacheDir, "lspd_write_tmp.db-shm");

        SQLiteDatabase db = null;
        try {
            if (!copyLspdDbToTmp(tmpDb)) {
                return "找不到或無法讀取 LSPosed 資料庫 (" + LSPD_DB_PATH + ")";
            }

            db = SQLiteDatabase.openDatabase(tmpDb.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
            DbSchema schema = detectSchema(db);
            if (schema == null) {
                return "無法辨識 LSPosed 資料庫結構";
            }

            Integer mid = findModuleId(db, schema);
            if (mid == null) {
                return "LSPosed 資料庫尚未收錄此模組，請先開啟一次 LSPosed 管理器";
            }

            if (add) {
                // 確保模組本身為啟用狀態
                if (schema.moduleEnabledCol != null) {
                    db.execSQL(
                            "UPDATE modules SET " + schema.moduleEnabledCol + " = 1 WHERE " + schema.moduleIdCol + " = ?",
                            new Object[]{mid}
                    );
                }
                if (schema.scopeUserCol != null) {
                    db.execSQL(
                            "INSERT OR IGNORE INTO scope (" + schema.scopeMidCol + ", " + schema.scopePkgCol + ", " + schema.scopeUserCol + ") VALUES (?, ?, 0)",
                            new Object[]{mid, targetPkg}
                    );
                } else {
                    db.execSQL(
                            "INSERT OR IGNORE INTO scope (" + schema.scopeMidCol + ", " + schema.scopePkgCol + ") VALUES (?, ?)",
                            new Object[]{mid, targetPkg}
                    );
                }
            } else {
                db.execSQL(
                        "DELETE FROM scope WHERE " + schema.scopeMidCol + " = ? AND " + schema.scopePkgCol + " = ?",
                        new Object[]{mid, targetPkg}
                );
            }

            // 將 WAL 刷回主資料庫檔案，避免覆寫回 /data/adb/lspd 時遺漏資料
            try {
                Cursor c = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
                if (c != null) {
                    c.moveToFirst();
                    c.close();
                }
            } catch (Throwable ignored) {}
            try {
                Cursor c = db.rawQuery("PRAGMA journal_mode=DELETE", null);
                if (c != null) {
                    c.moveToFirst();
                    c.close();
                }
            } catch (Throwable ignored) {}

            db.close();
            db = null;

            String p = tmpDb.getAbsolutePath();
            String writeCmd =
                    "cp '" + p + "' '" + LSPD_DB_PATH + ".new' && " +
                    "mv '" + LSPD_DB_PATH + ".new' '" + LSPD_DB_PATH + "' && " +
                    "rm -f '" + LSPD_DB_PATH + "-wal' '" + LSPD_DB_PATH + "-shm' && " +
                    "chmod 600 '" + LSPD_DB_PATH + "' && " +
                    "chown 0:0 '" + LSPD_DB_PATH + "' && " +
                    "(restorecon '" + LSPD_DB_PATH + "' 2>/dev/null || true)";
            ShellResult res = runSu(writeCmd);
            if (res.exitCode != 0) {
                return "寫回 LSPosed 資料庫失敗 (code=" + res.exitCode + ")";
            }
            return null;
        } catch (Throwable t) {
            return "操作 LSPosed 資料庫失敗：" + t.getMessage();
        } finally {
            if (db != null) {
                try { db.close(); } catch (Throwable ignored) {}
            }
            deleteQuietly(tmpDb);
            deleteQuietly(tmpWal);
            deleteQuietly(tmpShm);
        }
    }

    private static boolean copyLspdDbToTmp(File tmpDb) {
        String p = tmpDb.getAbsolutePath();
        String cmd =
                "[ -f '" + LSPD_DB_PATH + "' ] && " +
                "cp '" + LSPD_DB_PATH + "' '" + p + "' && " +
                "chmod 666 '" + p + "' && " +
                "if [ -f '" + LSPD_DB_PATH + "-wal' ]; then cp '" + LSPD_DB_PATH + "-wal' '" + p + "-wal' && chmod 666 '" + p + "-wal'; else rm -f '" + p + "-wal'; fi && " +
                "if [ -f '" + LSPD_DB_PATH + "-shm' ]; then cp '" + LSPD_DB_PATH + "-shm' '" + p + "-shm' && chmod 666 '" + p + "-shm'; else rm -f '" + p + "-shm'; fi";
        ShellResult r = runSu(cmd);
        return r.exitCode == 0 && tmpDb.exists();
    }

    private static final class DbSchema {
        String moduleIdCol;
        String modulePkgCol;
        String moduleEnabledCol;
        String scopeMidCol;
        String scopePkgCol;
        String scopeUserCol;
    }

    private static DbSchema detectSchema(SQLiteDatabase db) {
        Set<String> modCols = getTableColumns(db, "modules");
        Set<String> scopeCols = getTableColumns(db, "scope");
        if (modCols.isEmpty() || scopeCols.isEmpty()) return null;

        DbSchema s = new DbSchema();
        s.moduleIdCol = pickFirst(modCols, "mid", "id", "module_id");
        s.modulePkgCol = pickFirst(modCols, "module_pkg_name", "app_pkg", "pkg_name", "package_name");
        s.moduleEnabledCol = pickFirst(modCols, "enabled");

        s.scopeMidCol = pickFirst(scopeCols, "mid", "module_id");
        s.scopePkgCol = pickFirst(scopeCols, "app_pkg_name", "target_pkg", "pkg_name", "package_name");
        s.scopeUserCol = pickFirst(scopeCols, "user_id");

        if (s.moduleIdCol == null || s.modulePkgCol == null || s.scopeMidCol == null || s.scopePkgCol == null) {
            return null;
        }
        return s;
    }

    private static Set<String> getTableColumns(SQLiteDatabase db, String tableName) {
        Set<String> cols = new HashSet<String>();
        Cursor c = null;
        try {
            c = db.rawQuery("PRAGMA table_info(" + tableName + ")", null);
            if (c != null && c.moveToFirst()) {
                int nameIdx = c.getColumnIndex("name");
                if (nameIdx < 0) nameIdx = 1;
                do {
                    String name = c.getString(nameIdx);
                    if (name != null) cols.add(name);
                } while (c.moveToNext());
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return cols;
    }

    private static String pickFirst(Set<String> cols, String... candidates) {
        for (String c : candidates) {
            if (cols.contains(c)) return c;
        }
        return null;
    }

    private static Integer findModuleId(SQLiteDatabase db, DbSchema schema) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT " + schema.moduleIdCol + " FROM modules WHERE " + schema.modulePkgCol + " = ?",
                    new String[]{MODULE_PKG}
            );
            if (c != null && c.moveToFirst()) {
                return c.getInt(0);
            }
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    // =========================================================================
    // 工具方法
    // =========================================================================

    private static void postOpResult(final OpCallback cb, final ScopeOpResult result) {
        if (cb == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                cb.onComplete(result);
            }
        });
    }

    private static boolean isValidPackageName(String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.length() > 160) return false;
        for (int i = 0; i < pkg.length(); i++) {
            char ch = pkg.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '.' || ch == '_';
            if (!ok) return false;
        }
        return true;
    }

    private static void deleteQuietly(File f) {
        try {
            if (f != null && f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    private static final class ShellResult {
        final int exitCode;
        final String stdout;

        ShellResult(int exitCode, String stdout) {
            this.exitCode = exitCode;
            this.stdout = stdout;
        }
    }

    private static ShellResult runSu(String command) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            br.close();
            int code = p.waitFor();
            return new ShellResult(code, sb.toString());
        } catch (Throwable t) {
            return new ShellResult(-1, "");
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
