package moe.barian.launchertabs;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.UserHandle;
import android.os.UserManager;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class LauncherTabsHook implements IXposedHookLoadPackage {
    private static final String TAG = "[Launcher4Tabs] ";
    private static final String MODULE_PKG = "com.custom.realmelogo";
    private static final String PREF_NAME = "config";
    private static final String KEY_LAUNCHER_TABS_CONFIG = "launcher_tabs_config";
    private static final int DEFAULT_BASE_AH_SIZE = 5;

    public static final class TabConfig {
        public final String title;
        public final int userId;

        public TabConfig(String title, int userId) {
            this.title = title;
            this.userId = userId;
        }
    }

    private static volatile WeakReference<Object> sActiveContainerRef = new WeakReference<Object>(null);
    private static volatile WeakReference<ViewGroup> sActiveViewPagerRef = new WeakReference<ViewGroup>(null);
    private static volatile List<TabConfig> sActiveTabs = Collections.emptyList();
    private static volatile int[] sPageToAhIndex = null;
    private static volatile int sWorkPageIndex = -1;
    private static final Map<ViewGroup, Boolean> sBoundViewPagers =
            Collections.synchronizedMap(new WeakHashMap<ViewGroup, Boolean>());

    private static volatile Class<?> sAdapterHolderCls;
    private static volatile Class<?> sBaseAllAppsCls;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.launcher".equals(lpparam.packageName)) {
            return;
        }

        try {
            final Class<?> baseAllAppsCls = XposedHelpers.findClass(
                    "com.android.launcher3.allapps.BaseAllAppsContainerView", lpparam.classLoader);
            final Class<?> adapterHolderCls = XposedHelpers.findClass(
                    "com.android.launcher3.allapps.BaseAllAppsContainerView$AdapterHolder", lpparam.classLoader);
            final Class<?> tabViewCls = XposedHelpers.findClass(
                    "com.android.launcher3.allapps.OplusCategoryTabView", lpparam.classLoader);
            final Class<?> tabItemCls = XposedHelpers.findClass(
                    "com.android.launcher3.allapps.OplusCategoryTabView$TabItem", lpparam.classLoader);

            sBaseAllAppsCls = baseAllAppsCls;
            sAdapterHolderCls = adapterHolderCls;

            // 1. OplusCategoryTabView.setTabData(ArrayList)
            XposedHelpers.findAndHookMethod(tabViewCls, "setTabData", ArrayList.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        @SuppressWarnings("unchecked")
                        ArrayList<Object> orig = (ArrayList<Object>) param.args[0];
                        if (orig == null || orig.size() != 2) {
                            return;
                        }
                        String origPersonalTitle = null;
                        String origWorkTitle = null;
                        try {
                            origPersonalTitle = (String) XposedHelpers.callMethod(orig.get(0), "getTitle");
                            origWorkTitle = (String) XposedHelpers.callMethod(orig.get(1), "getTitle");
                        } catch (Throwable ignored) {}

                        Context ctx = (param.thisObject instanceof View) ? ((View) param.thisObject).getContext() : null;
                        List<TabConfig> tabs = loadTabConfigs(ctx, origPersonalTitle, origWorkTitle);
                        if (tabs.isEmpty()) {
                            return;
                        }

                        Constructor<?> itemCtor = tabItemCls.getConstructor(Integer.TYPE, String.class);
                        ArrayList<Object> expanded = new ArrayList<Object>(tabs.size());
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < tabs.size(); i++) {
                            TabConfig t = tabs.get(i);
                            String title = (t.title != null && !t.title.trim().isEmpty())
                                    ? t.title
                                    : (t.userId == 0 && origPersonalTitle != null ? origPersonalTitle : ("使用者" + t.userId));
                            expanded.add(itemCtor.newInstance(i, title));
                            if (i > 0) sb.append(" / ");
                            sb.append(title).append("(").append(t.userId).append(")");
                        }
                        param.args[0] = expanded;
                        sActiveTabs = tabs;
                        XposedBridge.log(TAG + "Applied " + tabs.size() + " tabs: " + sb);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "setTabData hook error: " + t);
                    }
                }
            });

            // 2. OplusCategoryTabView.notifyDataSetChanged()
            XposedHelpers.findAndHookMethod(tabViewCls, "notifyDataSetChanged", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        final ViewGroup tabView = (ViewGroup) param.thisObject;
                        int count = tabView.getChildCount();
                        List<TabConfig> tabs = sActiveTabs;
                        if (count <= 0 || tabs == null || tabs.isEmpty() || count != tabs.size()) {
                            return;
                        }
                        for (int i = 0; i < count; i++) {
                            final int pageIdx = i;
                            View child = tabView.getChildAt(i);
                            if (child != null) {
                                child.setOnClickListener(new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        try {
                                            ViewGroup vp = sActiveViewPagerRef.get();
                                            Object container = sActiveContainerRef.get();
                                            if (vp != null) {
                                                XposedHelpers.callMethod(vp, "snapToPage", pageIdx, 600);
                                            }
                                            if (container != null) {
                                                XposedHelpers.setIntField(container, "mTargetPage", pageIdx);
                                                try {
                                                    Object wm = XposedHelpers.getObjectField(container, "mWorkManager");
                                                    if (wm != null) {
                                                        Object sw = XposedHelpers.callMethod(wm, "getWorkModeSwitch");
                                                        if (sw != null) {
                                                            boolean isWork = (pageIdx == sWorkPageIndex);
                                                            XposedHelpers.callMethod(sw, "animateToUpdateVisibilityNoCheckPage", isWork);
                                                        }
                                                    }
                                                } catch (Throwable ignored) {}
                                            }
                                            XposedHelpers.setBooleanField(tabView, "fromClick", false);
                                            XposedHelpers.callMethod(tabView, "setActiveMarker", pageIdx);
                                        } catch (Throwable t) {
                                            XposedBridge.log(TAG + "tab click error: " + t);
                                        }
                                    }
                                });
                            }
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "notifyDataSetChanged hook error: " + t);
                    }
                }
            });

            // 3. OplusCategoryTabView.drawIndicator(Canvas)
            XposedHelpers.findAndHookMethod(tabViewCls, "drawIndicator", Canvas.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup tabView = (ViewGroup) param.thisObject;
                        int count = tabView.getChildCount();
                        if (count <= 2) {
                            return;
                        }
                        float offset = XposedHelpers.getFloatField(tabView, "scrollOffset");
                        if (Float.isNaN(offset) || Float.isInfinite(offset)) {
                            offset = 0f;
                        }
                        offset = Math.max(0f, Math.min(1f, offset));
                        float scaled = offset * (count - 1);
                        int leftIdx = Math.max(0, Math.min(count - 2, (int) Math.floor(scaled)));
                        float frac = Math.max(0f, Math.min(1f, scaled - leftIdx));

                        View leftChild = tabView.getChildAt(leftIdx);
                        View rightChild = tabView.getChildAt(leftIdx + 1);
                        if (leftChild == null || rightChild == null) {
                            return;
                        }
                        int left = Math.round(leftChild.getLeft() + (rightChild.getLeft() - leftChild.getLeft()) * frac);
                        int right = Math.round(leftChild.getRight() + (rightChild.getRight() - leftChild.getRight()) * frac);
                        int width = Math.max(1, right - left);

                        XposedHelpers.setIntField(tabView, "indicatorLeft", left);
                        XposedHelpers.setIntField(tabView, "indicatorRight", right);
                        XposedHelpers.setIntField(tabView, "indicatorWidth", width);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "drawIndicator hook error: " + t);
                    }
                }
            });

            // 4. BaseAllAppsContainerView constructors: ensure extra AdapterHolders & strict personal matcher
            XposedBridge.hookAllConstructors(baseAllAppsCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object container = param.thisObject;
                        Context ctx = (container instanceof View) ? ((View) container).getContext() : null;
                        List<TabConfig> tabs = loadTabConfigs(ctx, null, null);
                        int extraNeeded = Math.max(2, tabs.size());
                        ensureExtraAdapterHolders(container, DEFAULT_BASE_AH_SIZE + extraNeeded);
                        XposedHelpers.setObjectField(container, "mPersonalMatcher", createUserPredicate(0));
                        XposedBridge.log(TAG + "Initialized AdapterHolders & personal matcher");
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "ctor hook error: " + t);
                    }
                }
            });

            // 5. BaseAllAppsContainerView.rebindAdapters(boolean)
            XposedHelpers.findAndHookMethod(baseAllAppsCls, "rebindAdapters", Boolean.TYPE, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object container = param.thisObject;
                        boolean usingTabs = XposedHelpers.getBooleanField(container, "mUsingTabs");
                        ViewGroup vp = (ViewGroup) XposedHelpers.getObjectField(container, "mViewPager");
                        if (!usingTabs || vp == null) {
                            return;
                        }

                        Context ctx = vp.getContext();
                        List<TabConfig> tabs = loadTabConfigs(ctx, null, null);
                        if (tabs.isEmpty()) {
                            return;
                        }

                        @SuppressWarnings("unchecked")
                        List<Object> ahList = (List<Object>) XposedHelpers.getObjectField(container, "mAH");
                        if (ahList == null || ahList.size() < 2) {
                            return;
                        }

                        if (!Boolean.TRUE.equals(sBoundViewPagers.get(vp)) && vp.getChildCount() == 2) {
                            View rvPersonal = vp.getChildAt(0);
                            View rvWork = vp.getChildAt(1);
                            int workUserId = detectManagedProfileUserId(ctx);

                            int neededAhSize = DEFAULT_BASE_AH_SIZE + tabs.size();
                            ensureExtraAdapterHolders(container, neededAhSize);
                            @SuppressWarnings("unchecked")
                            List<Object> updatedAhList = (List<Object>) XposedHelpers.getObjectField(container, "mAH");
                            ahList = updatedAhList;

                            vp.removeView(rvPersonal);
                            vp.removeView(rvWork);

                            int[] pageToAh = new int[tabs.size()];
                            View[] pageViews = new View[tabs.size()];
                            boolean usedPersonal = false;
                            boolean usedWork = false;
                            int workPageIdx = -1;
                            int nextExtraAh = DEFAULT_BASE_AH_SIZE;

                            for (int i = 0; i < tabs.size(); i++) {
                                TabConfig tab = tabs.get(i);
                                if (tab.userId == 0 && !usedPersonal) {
                                    usedPersonal = true;
                                    pageToAh[i] = 0;
                                    pageViews[i] = rvPersonal;
                                } else if (workUserId > 0 && tab.userId == workUserId && !usedWork) {
                                    usedWork = true;
                                    workPageIdx = i;
                                    pageToAh[i] = 1;
                                    pageViews[i] = rvWork;
                                } else {
                                    if (nextExtraAh >= ahList.size()) {
                                        ensureExtraAdapterHolders(container, nextExtraAh + 1);
                                        @SuppressWarnings("unchecked")
                                        List<Object> grown = (List<Object>) XposedHelpers.getObjectField(container, "mAH");
                                        ahList = grown;
                                    }
                                    pageToAh[i] = nextExtraAh++;
                                    pageViews[i] = cloneRecyclerView(rvPersonal, ctx);
                                }
                                vp.addView(pageViews[i], i);
                            }

                            Object ahMain = ahList.get(0);
                            StringBuilder logSb = new StringBuilder();
                            for (int i = 0; i < tabs.size(); i++) {
                                Object ah = ahList.get(pageToAh[i]);
                                XposedHelpers.callMethod(ah, "setup", pageViews[i], createUserPredicate(tabs.get(i).userId));
                                if (pageToAh[i] >= DEFAULT_BASE_AH_SIZE) {
                                    copyPadding(ahMain, ah);
                                }
                                if (i > 0) logSb.append(", ");
                                logSb.append(tabs.get(i).userId);
                            }

                            sPageToAhIndex = pageToAh;
                            sWorkPageIndex = workPageIdx;
                            sActiveTabs = tabs;
                            sActiveContainerRef = new WeakReference<Object>(container);
                            sActiveViewPagerRef = new WeakReference<ViewGroup>(vp);
                            sBoundViewPagers.put(vp, Boolean.TRUE);
                            XposedBridge.log(TAG + "Successfully bound " + tabs.size() + " pages (" + logSb + "), workPageIdx=" + workPageIdx);
                        } else if (Boolean.TRUE.equals(sBoundViewPagers.get(vp))) {
                            sActiveContainerRef = new WeakReference<Object>(container);
                            sActiveViewPagerRef = new WeakReference<ViewGroup>(vp);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "rebindAdapters hook error: " + t);
                    }
                }
            });

            // 6. BaseAllAppsContainerView.getActiveRecyclerView()
            XposedHelpers.findAndHookMethod(baseAllAppsCls, "getActiveRecyclerView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object container = param.thisObject;
                        boolean usingTabs = XposedHelpers.getBooleanField(container, "mUsingTabs");
                        Object vp = XposedHelpers.getObjectField(container, "mViewPager");
                        if (!usingTabs || vp == null) {
                            return;
                        }
                        @SuppressWarnings("unchecked")
                        List<Object> ahList = (List<Object>) XposedHelpers.getObjectField(container, "mAH");
                        int[] map = sPageToAhIndex;
                        if (ahList == null || map == null || map.length == 0) {
                            return;
                        }
                        int currentPage = (Integer) XposedHelpers.callMethod(vp, "getCurrentPage");
                        if (currentPage < 0 || currentPage >= map.length) {
                            return;
                        }
                        int ahIdx = map[currentPage];
                        if (ahIdx < 0 || ahIdx >= ahList.size()) {
                            return;
                        }
                        Object rv = XposedHelpers.getObjectField(ahList.get(ahIdx), "mRecyclerView");
                        if (rv != null) {
                            param.setResult(rv);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "getActiveRecyclerView error: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "handleLoadPackage error: " + t);
        }
    }

    private static void ensureExtraAdapterHolders(Object container, int targetSize) {
        try {
            Object raw = XposedHelpers.getObjectField(container, "mAH");
            if (!(raw instanceof List)) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<Object> orig = (List<Object>) raw;
            if (orig.size() >= targetSize) {
                return;
            }
            ArrayList<Object> mutable = new ArrayList<Object>(orig);
            Constructor<?> ctor = sAdapterHolderCls.getDeclaredConstructor(sBaseAllAppsCls, Integer.TYPE);
            ctor.setAccessible(true);
            while (mutable.size() < targetSize) {
                mutable.add(ctor.newInstance(container, 0));
            }
            XposedHelpers.setObjectField(container, "mAH", mutable);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "ensureExtraAdapterHolders error: " + t);
        }
    }

    private static List<TabConfig> loadTabConfigs(Context ctx, String origPersonalTitle, String origWorkTitle) {
        List<TabConfig> result = new ArrayList<TabConfig>();
        try {
            XSharedPreferences prefs = new XSharedPreferences(MODULE_PKG, PREF_NAME);
            prefs.makeWorldReadable();
            prefs.reload();
            String json = prefs.getString(KEY_LAUNCHER_TABS_CONFIG, "");
            if (json != null && !json.trim().isEmpty()) {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String title = obj.optString("title", "").trim();
                    int uid = obj.optInt("userId", -1);
                    if (uid < 0) continue;
                    if (title.isEmpty()) {
                        title = defaultTitleForUser(uid, origPersonalTitle, origWorkTitle, false);
                    }
                    result.add(new TabConfig(title, uid));
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "loadTabConfigs prefs error: " + t);
        }

        if (result.isEmpty()) {
            return buildDefaultTabConfigs(ctx, origPersonalTitle, origWorkTitle);
        }

        // 防呆：確保擁有者 (User 0) 一定存在
        boolean hasOwner = false;
        for (TabConfig t : result) {
            if (t.userId == 0) {
                hasOwner = true;
                break;
            }
        }
        if (!hasOwner) {
            String ownerTitle = (origPersonalTitle != null && !origPersonalTitle.isEmpty()) ? origPersonalTitle : "個人";
            result.add(0, new TabConfig(ownerTitle, 0));
        }
        return result;
    }

    private static List<TabConfig> buildDefaultTabConfigs(Context ctx, String origPersonalTitle, String origWorkTitle) {
        List<TabConfig> list = new ArrayList<TabConfig>();
        String personalTitle = (origPersonalTitle != null && !origPersonalTitle.isEmpty()) ? origPersonalTitle : "個人";
        String workTitle = (origWorkTitle != null && !origWorkTitle.isEmpty()) ? origWorkTitle : "工作";

        list.add(new TabConfig(personalTitle, 0));

        List<Integer> detectedIds = new ArrayList<Integer>();
        int managedId = -1;
        if (ctx != null) {
            try {
                UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
                if (um != null) {
                    List<UserHandle> profiles = um.getUserProfiles();
                    if (profiles != null) {
                        for (UserHandle uh : profiles) {
                            int uid = (Integer) XposedHelpers.callMethod(uh, "getIdentifier");
                            if (uid != 0 && !detectedIds.contains(uid)) {
                                detectedIds.add(uid);
                                if (managedId < 0 && isManagedProfile(um, uid)) {
                                    managedId = uid;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (detectedIds.isEmpty()) {
            list.add(new TabConfig("應用分身", 999));
            list.add(new TabConfig(workTitle, 11));
            list.add(new TabConfig("使用者10", 10));
            return list;
        }

        if (detectedIds.contains(999)) {
            list.add(new TabConfig("應用分身", 999));
        }
        if (managedId > 0) {
            list.add(new TabConfig(workTitle, managedId));
        }
        for (Integer uid : detectedIds) {
            if (uid == 999 || uid == managedId) continue;
            list.add(new TabConfig("使用者" + uid, uid));
        }
        return list;
    }

    private static int detectManagedProfileUserId(Context ctx) {
        if (ctx == null) return -1;
        try {
            UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
            if (um == null) return -1;
            List<UserHandle> profiles = um.getUserProfiles();
            if (profiles != null) {
                for (UserHandle uh : profiles) {
                    int uid = (Integer) XposedHelpers.callMethod(uh, "getIdentifier");
                    if (uid > 0 && isManagedProfile(um, uid)) {
                        return uid;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private static boolean isManagedProfile(UserManager um, int userId) {
        try {
            Object res = XposedHelpers.callMethod(um, "isManagedProfile", userId);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String defaultTitleForUser(int uid, String origPersonalTitle, String origWorkTitle, boolean isWork) {
        if (uid == 0) return (origPersonalTitle != null && !origPersonalTitle.isEmpty()) ? origPersonalTitle : "個人";
        if (uid == 999) return "應用分身";
        if (isWork) return (origWorkTitle != null && !origWorkTitle.isEmpty()) ? origWorkTitle : "工作";
        return "使用者" + uid;
    }

    private static Predicate<Object> createUserPredicate(final int targetUserId) {
        return new Predicate<Object>() {
            @Override
            public boolean test(Object itemInfo) {
                if (itemInfo == null) return false;
                try {
                    UserHandle uh = (UserHandle) XposedHelpers.getObjectField(itemInfo, "user");
                    if (uh == null) return false;
                    int uid = (Integer) XposedHelpers.callMethod(uh, "getIdentifier");
                    return uid == targetUserId;
                } catch (Throwable t) {
                    return false;
                }
            }
        };
    }

    private static View cloneRecyclerView(View template, Context ctx) throws Exception {
        Constructor<?> ctor = template.getClass().getConstructor(Context.class);
        View rv = (View) ctor.newInstance(ctx);
        ViewGroup.LayoutParams lp = template.getLayoutParams();
        if (lp != null) {
            rv.setLayoutParams(new ViewGroup.LayoutParams(lp.width, lp.height));
        } else {
            rv.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        rv.setPadding(
                template.getPaddingLeft(),
                template.getPaddingTop(),
                template.getPaddingRight(),
                template.getPaddingBottom());
        if (rv instanceof ViewGroup && template instanceof ViewGroup) {
            ((ViewGroup) rv).setClipToPadding(((ViewGroup) template).getClipToPadding());
        }
        return rv;
    }

    private static void copyPadding(Object srcHolder, Object dstHolder) {
        try {
            Rect src = (Rect) XposedHelpers.getObjectField(srcHolder, "mPadding");
            Rect dst = (Rect) XposedHelpers.getObjectField(dstHolder, "mPadding");
            if (src != null && dst != null) {
                dst.set(src);
                XposedHelpers.callMethod(dstHolder, "applyPadding");
            }
        } catch (Throwable ignored) {}
    }
}
