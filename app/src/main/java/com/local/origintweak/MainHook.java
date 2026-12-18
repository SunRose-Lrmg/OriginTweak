package com.local.origintweak;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetProviderInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.media.AudioManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "[OriginTweak] ";

    private static final String VIVO_CLOCK = "com.android.BBKClock";
    private static final String VIVO_CALENDAR = "com.bbk.calendar";
    private static final String VIVO_WEATHER = "com.vivo.weather";
    private static final String VIVO_TIMER_WIDGET_PKG = "com.vivo.timerwidget";
    private static final String VIVO_DOUBLE_CLOCK_WIDGET_PKG = "com.vivo.doubletimezoneclock";

    private static final String GOOGLE_CLOCK_PKG = "com.google.android.deskclock";
    private static final String GOOGLE_CLOCK_CLS = "com.android.deskclock.DeskClock";
    private static final String GOOGLE_CAL_PKG = "com.google.android.calendar";
    private static final String GOOGLE_CAL_CLS = "com.android.calendar.AllInOneActivity";

    private static final String VISTRIGGER_PKG = "com.parallelc.vistrigger";
    private static final String MICTS_PKG = "com.parallelc.micts";
    private static final long POWER_ASSIST_HOLD_MS = 500L;
    private static final int POLICY_FLAG_INJECTED = 0x01000000;
    private static final int POLICY_FLAG_INTERACTIVE = 0x20000000;
    private static final int GO_TO_SLEEP_REASON_POWER_BUTTON = 4;

    private static final Object POWER_KEY_LOCK = new Object();
    private static long sPowerPressSeq = 0L;
    private static boolean sPowerDownActive = false;
    private static boolean sVolumeKeyDown = false;
    private static boolean sAssistTriggeredThisPress = false;
    private static long sLastPowerEventTime = -1L;
    private static int sLastPowerEventAction = -1;
    private static volatile long sSuppressPowerSleepUntilMs = 0L;
    private static Handler sMainHandler = null;
    private static Runnable sPendingAssistTask = null;

    private static long lastPowerDumpMs = 0L;
    private static long lastLockDumpMs = 0L;

    // 模块三：锁屏步数/拖拽组件禁用表（保留背景蒙版，屏蔽前景内容与拖拽交互）
    private static final Map<View, Boolean> sBlockedLockTouchViews =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> sSkipOnDrawViews =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Class<?>> sHookedOnDrawClasses =
            Collections.synchronizedSet(new HashSet<>());
    private static volatile boolean sLockTouchHookInstalled = false;

    // 模块四增强：桌面时钟/日期组件点击区分与重定向
    private static final int TAP_NONE = 0;
    private static final int TAP_CLOCK = 1;
    private static final int TAP_DATE = 2;
    private static volatile int sLastLauncherWidgetTap = TAP_NONE;
    private static volatile long sLastLauncherWidgetTapMs = 0L;
    private static float sLauncherDownRawX = 0f;
    private static float sLauncherDownRawY = 0f;
    private static final int LAUNCHER_INTENT_PASS = 0;
    private static final int LAUNCHER_INTENT_REWRITTEN = 1;
    private static final int LAUNCHER_INTENT_CANCEL = 2;
    private static volatile int sLastTimerWidgetTap = TAP_NONE;
    private static volatile long sLastTimerWidgetTapMs = 0L;
    private static volatile WeakReference<Context> sLastTimerWidgetHostCtxRef = null;
    private static volatile long sLastDirectGoogleLaunchMs = 0L;
    private static volatile long sLastProcessedTimerUpEventTime = -1L;

    // 模块4C：com.vivo.timerwidget 进程内广播上下文追踪
    private static volatile String sLastTimerBroadcastDesc = "";
    private static volatile long sLastTimerBroadcastMs = 0L;

    // 模块六：仅针对 Gemini 浮层 / VISTrigger / InstallerX 关闭退出动画
    private static final int TRANSIT_OPEN_CONST = 1;
    private static final int TRANSIT_CLOSE_CONST = 2;
    private static final int TRANSIT_TO_FRONT_CONST = 3;
    private static final int TRANSIT_TO_BACK_CONST = 4;
    private static final int CHANGE_FLAG_IS_WALLPAPER = 1 << 1;
    private static final int CHANGE_FLAG_TRANSLUCENT = 1 << 2;
    private static final int CHANGE_FLAG_NO_ANIMATION = 1 << 18;
    private static volatile long sLastVisTriggerSeenMs = 0L;
    private static volatile long sLastMictsSeenMs = 0L;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        if ("com.android.systemui".equals(pkg)) {
            safeRun("SystemUI.Redirect", () -> {
                hookPackageManagerForRedirect(lpparam.classLoader);
                hookActivityLaunchForRedirect(lpparam.classLoader);
            });
            safeRun("SystemUI.PowerMenu", () -> {
                hookGlobalActionsLite(lpparam.classLoader);
                hookPowerMenuViews(lpparam.classLoader, "SystemUI");
            });
            safeRun("SystemUI.LockStepWidget", () -> hookLockscreenStepWidget(lpparam.classLoader));
            safeRun("SystemUI.TargetedNoExitAnim", () -> hookShellTransitionNoExitAnim(lpparam.classLoader));
            XposedBridge.log(TAG + "Loaded v1.7.1 in com.android.systemui");
        } else if ("android".equals(pkg)) {
            safeRun("SystemServer.PowerMenu", () -> hookPowerMenuViews(lpparam.classLoader, "android"));
            safeRun("SystemServer.PowerKeyAssist", () -> hookPowerKeyLongPressAssist(lpparam.classLoader));
            safeRun("SystemServer.TargetedNoExitAnim", () -> hookLegacyAppTransitionNoExitAnim(lpparam.classLoader));
            XposedBridge.log(TAG + "Loaded v1.7.1 in android (system_server)");
        } else if ("com.bbk.launcher2".equals(pkg)) {
            safeRun("Launcher.WeatherTextOnly", () -> hookLauncherWeatherTextOnly(lpparam.classLoader));
            safeRun("Launcher.ClockDateRedirect", () -> hookLauncherClockDateRedirect(lpparam.classLoader));
            XposedBridge.log(TAG + "Loaded v1.7.1 in com.bbk.launcher2");
        } else if (VIVO_TIMER_WIDGET_PKG.equals(pkg) || VIVO_DOUBLE_CLOCK_WIDGET_PKG.equals(pkg)) {
            safeRun("TimerWidget.Redirect", () -> hookTimerWidgetProviderProcess(lpparam.classLoader, pkg));
            XposedBridge.log(TAG + "Loaded v1.7.1 in " + pkg);
        }
    }

    // ==================== 1. 通知中心跳转谷歌时钟/日历 ====================

    private void hookPackageManagerForRedirect(ClassLoader cl) {
        Class<?> apm = XposedHelpers.findClassIfExists("android.app.ApplicationPackageManager", cl);
        if (apm == null) return;

        String[] pkgArgMethods = {
                "getLaunchIntentForPackage",
                "getPackageInfo",
                "getApplicationInfo"
        };
        for (String method : pkgArgMethods) {
            XposedBridge.hookAllMethods(apm, method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0) return;
                    Object arg0 = param.args[0];
                    if (VIVO_CLOCK.equals(arg0)) {
                        param.args[0] = GOOGLE_CLOCK_PKG;
                    } else if (VIVO_CALENDAR.equals(arg0)) {
                        param.args[0] = GOOGLE_CAL_PKG;
                    }
                }
            });
        }

        String[] resolveMethods = {
                "resolveActivity",
                "resolveActivityAsUser",
                "queryIntentActivities",
                "queryIntentActivitiesAsUser"
        };
        for (String method : resolveMethods) {
            hookIntentArgs(apm, method);
        }
    }

    private void hookActivityLaunchForRedirect(ClassLoader cl) {
        Class<?> starter = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.ActivityStarterImpl", cl);
        if (starter != null) {
            hookIntentArgs(starter, "postStartActivityDismissingKeyguard");
            hookIntentArgs(starter, "startActivity");
            hookIntentArgs(starter, "startActivityDismissingKeyguard");
        }

        Class<?> ctxImpl = XposedHelpers.findClassIfExists("android.app.ContextImpl", cl);
        if (ctxImpl != null) {
            hookIntentArgs(ctxImpl, "startActivity");
            hookIntentArgs(ctxImpl, "startActivityAsUser");
        }
    }

    private void hookIntentArgs(Class<?> clazz, String methodName) {
        XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null) return;
                for (Object arg : param.args) {
                    if (arg instanceof Intent) {
                        rewriteIntentIfNeeded((Intent) arg);
                    }
                }
            }
        });
    }

    private void rewriteIntentIfNeeded(Intent intent) {
        ComponentName cn = intent.getComponent();
        String targetPkg = (cn != null) ? cn.getPackageName() : intent.getPackage();
        if (VIVO_CLOCK.equals(targetPkg)) {
            resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
        } else if (VIVO_CALENDAR.equals(targetPkg)) {
            resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
        }
    }

    private void resetToGoogle(Intent intent, String pkg, String cls) {
        if (intent.getCategories() != null) {
            for (String cat : new HashSet<>(intent.getCategories())) {
                intent.removeCategory(cat);
            }
        }
        intent.setAction(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setData(null);
        intent.setPackage(null);
        intent.setComponent(new ComponentName(pkg, cls));
        intent.replaceExtras((Bundle) null);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    // ==================== 2. 彻底隐藏重启界面「右滑紧急呼叫」整条滑块 ====================

    private void hookGlobalActionsLite(ClassLoader cl) {
        String[] classes = {
                "com.android.systemui.globalactions.GlobalActionsDialogLite",
                "com.android.systemui.globalactions.GlobalActionsDialog"
        };
        for (String name : classes) {
            Class<?> cls = XposedHelpers.findClassIfExists(name, cl);
            if (cls == null) continue;

            XposedBridge.hookAllMethods(cls, "shouldDisplayEmergency", XC_MethodReplacement.returnConstant(false));

            XposedBridge.hookAllMethods(cls, "addIfShouldShowAction", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2 || param.args[1] == null) return;
                    String actionClass = param.args[1].getClass().getName().toLowerCase(Locale.ROOT);
                    if (actionClass.contains("emergency") || actionClass.contains("sos")) {
                        param.setResult(null);
                    }
                }
            });

            XposedBridge.hookAllMethods(cls, "createActionItems", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    pruneActionList(param.thisObject, "mItems");
                    pruneActionList(param.thisObject, "mOverflowItems");
                }
            });
        }
    }

    private void pruneActionList(Object obj, String fieldName) {
        try {
            Object field = XposedHelpers.getObjectField(obj, fieldName);
            if (!(field instanceof List)) return;
            Iterator<?> it = ((List<?>) field).iterator();
            while (it.hasNext()) {
                Object item = it.next();
                if (item == null) continue;
                String name = item.getClass().getName().toLowerCase(Locale.ROOT);
                if (name.contains("emergency") || name.contains("sos")) {
                    it.remove();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void hookPowerMenuViews(ClassLoader cl, String processTag) {
        XposedBridge.hookAllMethods(Dialog.class, "show", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                safeRun("Dialog.show", () -> {
                    Dialog dialog = (Dialog) param.thisObject;
                    Window window = dialog.getWindow();
                    if (window == null) return;
                    View decor = window.getDecorView();
                    if (decor == null) return;
                    StringBuilder hint = new StringBuilder(dialog.getClass().getName());
                    WindowManager.LayoutParams lp = window.getAttributes();
                    if (lp != null && lp.getTitle() != null) {
                        hint.append(" ").append(lp.getTitle());
                    }
                    scheduleHideEmergency(decor, hint.toString(), processTag);
                });
            }
        });

        Class<?> wmi = XposedHelpers.findClassIfExists("android.view.WindowManagerImpl", cl);
        if (wmi != null) {
            XposedBridge.hookAllMethods(wmi, "addView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    safeRun("WindowManagerImpl.addView", () -> {
                        if (param.args == null || param.args.length < 2) return;
                        if (!(param.args[0] instanceof View)) return;
                        View root = (View) param.args[0];
                        String hint = root.getClass().getName();
                        if (param.args[1] instanceof WindowManager.LayoutParams) {
                            CharSequence title = ((WindowManager.LayoutParams) param.args[1]).getTitle();
                            if (title != null) hint = hint + " " + title;
                        }
                        scheduleHideEmergency(root, hint, processTag);
                    });
                }
            });
        }
    }

    private void scheduleHideEmergency(View root, String hint, String processTag) {
        if (root == null) return;
        String lowerHint = hint.toLowerCase(Locale.ROOT);
        if ((lowerHint.contains("notificationshade") || lowerHint.contains("statusbar"))
                && !lowerHint.contains("globalaction")
                && !lowerHint.contains("shutdown")
                && !lowerHint.contains("power")) {
            return;
        }

        Runnable task = () -> safeRun("HideEmergencyPass", () -> {
            if (!isPowerMenu(root, lowerHint)) return;
            long now = System.currentTimeMillis();
            if (now - lastPowerDumpMs > 3000) {
                lastPowerDumpMs = now;
                XposedBridge.log(TAG + "[" + processTag + "] PowerMenu dump (" + hint + "):");
                dumpViewTree(root, 0);
            }
            int hidden = hideEmergencyRecursive(root, root);
            if (hidden > 0) {
                XposedBridge.log(TAG + "[" + processTag + "] Hidden " + hidden + " emergency slider(s)");
            }
        });

        task.run();
        root.post(task);
        root.postDelayed(task, 120);
        root.postDelayed(task, 350);
    }

    private boolean isPowerMenu(View root, String lowerHint) {
        if (lowerHint.contains("globalaction")
                || lowerHint.contains("shutdown")
                || lowerHint.contains("powermenu")
                || lowerHint.contains("poweroff")
                || lowerHint.contains("powerdialog")) {
            return true;
        }
        boolean[] flags = new boolean[2];
        scanPowerKeywords(root, flags);
        return flags[0] && flags[1];
    }

    private void scanPowerKeywords(View v, boolean[] flags) {
        if (v == null || (flags[0] && flags[1])) return;
        String text = extractViewText(v);
        if (!text.isEmpty()) {
            if (text.contains("关机") || text.contains("power off") || text.contains("shut down")) {
                flags[0] = true;
            }
            if (text.contains("重启") || text.contains("重新启动") || text.contains("restart") || text.contains("reboot")) {
                flags[1] = true;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanPowerKeywords(vg.getChildAt(i), flags);
                if (flags[0] && flags[1]) return;
            }
        }
    }

    private int hideEmergencyRecursive(View v, View root) {
        if (v == null || v.getVisibility() == View.GONE) return 0;

        if (isEmergencyView(v)) {
            View target = findEmergencySliderRoot(v, root);
            nukeViewCompletely(target);
            nukeViewCompletely(v);
            return 1;
        }

        int count = 0;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                count += hideEmergencyRecursive(vg.getChildAt(i), root);
            }
        }
        return count;
    }

    private boolean isEmergencyView(View v) {
        String text = extractViewText(v);
        if (isPowerActionText(text)) return false;
        if (matchesEmergencyKeyword(text)) return true;

        String resName = getResEntryName(v);
        if (!resName.isEmpty() && (resName.contains("emergency") || resName.contains("sos"))) {
            return true;
        }

        String clsName = v.getClass().getName().toLowerCase(Locale.ROOT);
        return clsName.contains("emergency") || clsName.contains("sos");
    }

    private boolean isPowerActionText(String lowerText) {
        if (lowerText == null || lowerText.isEmpty()) return false;
        return lowerText.contains("关机")
                || lowerText.contains("重启")
                || lowerText.contains("重新启动")
                || lowerText.contains("power off")
                || lowerText.contains("shut down")
                || lowerText.contains("restart")
                || lowerText.contains("reboot");
    }

    private boolean matchesEmergencyKeyword(String lowerText) {
        if (lowerText == null || lowerText.isEmpty()) return false;
        return lowerText.contains("右滑紧急呼叫")
                || lowerText.contains("紧急呼叫")
                || lowerText.contains("紧急呼救")
                || lowerText.contains("紧急电话")
                || lowerText.contains("emergency")
                || lowerText.equals("sos")
                || lowerText.contains("sos ");
    }

    private View findEmergencySliderRoot(View matched, View root) {
        View target = matched;
        for (int depth = 0; depth < 6; depth++) {
            if (!(target.getParent() instanceof ViewGroup)) break;
            ViewGroup parent = (ViewGroup) target.getParent();
            if (parent == root) break;
            boolean[] flags = new boolean[2];
            scanPowerKeywords(parent, flags);
            if (flags[0] || flags[1]) break;
            target = parent;
        }
        return target;
    }

    // ==================== 3. 锁屏仅去掉步数组件内容与拖拽功能，保留背景蒙版 ====================

    private void hookLockscreenStepWidget(ClassLoader cl) {
        installLockTouchBlockerHook();

        XposedBridge.hookAllMethods(LayoutInflater.class, "inflate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object res = param.getResult();
                if (!(res instanceof View)) return;
                View v = (View) res;
                if (isKeyguardRelated(v)) {
                    safeRun("LockStep.Inflate", () -> scanAndStripStepAndDragWidgets(v));
                }
            }
        });

        Class<?> wmi = XposedHelpers.findClassIfExists("android.view.WindowManagerImpl", cl);
        if (wmi != null) {
            XposedBridge.hookAllMethods(wmi, "addView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof View)) return;
                    View root = (View) param.args[0];
                    if (!isKeyguardRelated(root)) return;
                    Runnable pass = () -> safeRun("LockStep.WindowPass", () -> scanAndStripStepAndDragWidgets(root));
                    pass.run();
                    root.post(pass);
                    root.postDelayed(pass, 300);
                    root.postDelayed(pass, 900);
                }
            });
        }
    }

    private void installLockTouchBlockerHook() {
        if (sLockTouchHookInstalled) return;
        sLockTouchHookInstalled = true;

        XposedBridge.hookAllMethods(View.class, "dispatchTouchEvent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (sBlockedLockTouchViews.isEmpty()) return;
                if (param.thisObject instanceof View
                        && Boolean.TRUE.equals(sBlockedLockTouchViews.get((View) param.thisObject))) {
                    param.setResult(false);
                }
            }
        });
    }

    private void ensureOnDrawHookForClass(Class<?> cls) {
        if (cls == null || cls == View.class || ViewGroup.class.isAssignableFrom(cls)) return;
        if (!sHookedOnDrawClasses.add(cls)) return;
        XposedBridge.hookAllMethods(cls, "onDraw", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (sSkipOnDrawViews.isEmpty()) return;
                if (param.thisObject instanceof View
                        && Boolean.TRUE.equals(sSkipOnDrawViews.get((View) param.thisObject))) {
                    param.setResult(null);
                }
            }
        });
    }

    private boolean isKeyguardRelated(View v) {
        if (v == null) return false;
        String cls = v.getClass().getName().toLowerCase(Locale.ROOT);
        if (cls.contains("keyguard") || cls.contains("lockscreen") || cls.contains("huarong") || cls.contains("vivo.lock")) {
            return true;
        }
        String res = getResEntryName(v);
        return res.contains("keyguard") || res.contains("lock") || res.contains("huarong");
    }

    private void scanAndStripStepAndDragWidgets(View root) {
        if (root == null) return;
        List<View> matchedNodes = new ArrayList<>();
        collectStepAndDragNodes(root, matchedNodes);
        if (matchedNodes.isEmpty()) return;

        Set<View> processedCards = new HashSet<>();
        for (View matched : matchedNodes) {
            View widgetCard = findDraggableWidgetCardRoot(matched, root);
            if (widgetCard == null || !processedCards.add(widgetCard)) continue;
            stripStepWidgetKeepMask(widgetCard);

            long now = System.currentTimeMillis();
            if (now - lastLockDumpMs > 10000) {
                lastLockDumpMs = now;
                XposedBridge.log(TAG + "Stripped lockscreen step/drag content (kept mask): "
                        + widgetCard.getClass().getName() + " id=" + getResEntryName(widgetCard));
                dumpViewTree(widgetCard, 0);
            }
        }
    }

    private void collectStepAndDragNodes(View v, List<View> out) {
        if (v == null) return;
        String resName = getResEntryName(v);
        String clsName = v.getClass().getName().toLowerCase(Locale.ROOT);

        if (isProtectedLockElement(v, resName, clsName)) {
            return;
        }

        if (isExplicitStepIdOrClass(resName, clsName) || isExplicitLockDragHandle(resName, clsName)) {
            out.add(v);
            return;
        }

        if (v instanceof TextView) {
            String txt = extractViewText(v);
            if ((txt.equals("0") || txt.equals("0步") || txt.equals("0 步") || txt.endsWith("步"))
                    && txt.length() <= 10
                    && hasSiblingImageIcon(v)
                    && isInsideLockGridTile(v)) {
                out.add(v);
                return;
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectStepAndDragNodes(vg.getChildAt(i), out);
            }
        }
    }

    private boolean isProtectedLockElement(View v, String resName, String clsName) {
        String combined = (resName + " " + clsName).toLowerCase(Locale.ROOT);
        if (combined.contains("originplayer")
                || combined.contains("music")
                || combined.contains("media")
                || combined.contains("player")
                || combined.contains("clock")
                || combined.contains("lunar")
                || combined.contains("camera")
                || combined.contains("phone")
                || combined.contains("dialer")
                || combined.contains("notification")
                || combined.contains("fingerprint")
                || combined.contains("udfp")) {
            return true;
        }
        if (v instanceof TextView) {
            String txt = extractViewText(v);
            if (txt.contains("origin") || txt.contains("player")) {
                return true;
            }
        }
        return false;
    }

    private boolean isExplicitStepIdOrClass(String resName, String clsName) {
        if (resName != null && !resName.isEmpty()) {
            if (resName.contains("pedometer")
                    || resName.contains("step_count")
                    || resName.contains("step_num")
                    || resName.contains("step_icon")
                    || resName.contains("step_text")
                    || resName.contains("step_view")
                    || resName.contains("step_layout")
                    || resName.contains("step_container")
                    || resName.contains("step_widget")
                    || resName.contains("keyguard_step")
                    || resName.contains("lock_step")
                    || resName.contains("vivo_step")
                    || resName.contains("health_step")
                    || resName.contains("walk_step")) {
                return true;
            }
        }
        return clsName.contains("pedometer")
                || clsName.contains("keyguardstep")
                || clsName.contains("lockstep")
                || clsName.contains("stepcounter")
                || clsName.contains("stepview")
                || clsName.contains("stepwidget");
    }

    private boolean isExplicitLockDragHandle(String resName, String clsName) {
        if (resName != null && !resName.isEmpty()) {
            if (resName.contains("huarong_drag")
                    || resName.contains("widget_drag")
                    || resName.contains("step_drag")
                    || resName.contains("lock_drag_widget")
                    || resName.contains("drag_widget")
                    || resName.contains("drag_arrow")
                    || resName.contains("drag_handle")) {
                return true;
            }
        }
        return clsName.contains("huarongdrag")
                || clsName.contains("dragwidget")
                || clsName.contains("lockdragwidget");
    }

    private boolean hasSiblingImageIcon(View v) {
        if (!(v.getParent() instanceof ViewGroup)) return false;
        ViewGroup p = (ViewGroup) v.getParent();
        if (p.getChildCount() > 4) return false;
        for (int i = 0; i < p.getChildCount(); i++) {
            View c = p.getChildAt(i);
            if (c != v && c.getClass().getName().toLowerCase(Locale.ROOT).contains("image")) {
                return true;
            }
        }
        return false;
    }

    private boolean isInsideLockGridTile(View v) {
        View cur = v;
        for (int i = 0; i < 6; i++) {
            if (!(cur.getParent() instanceof ViewGroup)) break;
            cur = (View) cur.getParent();
            String cls = cur.getClass().getName().toLowerCase(Locale.ROOT);
            String res = getResEntryName(cur);
            if (cls.contains("keyguard") || cls.contains("huarong") || cls.contains("lock")
                    || res.contains("keyguard") || res.contains("huarong") || res.contains("widget")) {
                return true;
            }
        }
        return false;
    }

    private View findDraggableWidgetCardRoot(View matched, View boundaryRoot) {
        View target = matched;
        for (int depth = 0; depth < 6; depth++) {
            if (!(target.getParent() instanceof ViewGroup)) break;
            ViewGroup parent = (ViewGroup) target.getParent();
            if (parent == boundaryRoot) break;

            String parentText = collectSubtreeText(parent);
            if (parentText.contains("origin") || parentText.contains("player")
                    || containsDateText(parentText)) {
                break;
            }
            if (parent.getChildCount() >= 4) {
                break;
            }
            target = parent;
        }
        return target;
    }

    private boolean containsDateText(String lowerText) {
        if (lowerText == null || lowerText.isEmpty()) return false;
        if (lowerText.contains("星期") || lowerText.contains("周一") || lowerText.contains("周二")
                || lowerText.contains("周三") || lowerText.contains("周四") || lowerText.contains("周五")
                || lowerText.contains("周六") || lowerText.contains("周日") || lowerText.contains("周天")) {
            return true;
        }
        return lowerText.contains("月") && lowerText.contains("初");
    }

    private void stripStepWidgetKeepMask(View widgetCard) {
        if (widgetCard == null) return;
        // 保留卡片自身的可见性、尺寸与背景蒙版，只禁用其交互/拖拽并清空前景内容
        disableLockTouchOnView(widgetCard);
        stripForegroundRecursive(widgetCard, widgetCard);
    }

    private void disableLockTouchOnView(View v) {
        if (v == null) return;
        sBlockedLockTouchViews.put(v, Boolean.TRUE);
        v.setClickable(false);
        v.setLongClickable(false);
        v.setFocusable(false);
        v.setEnabled(false);
    }

    private boolean isBackgroundMaskLayer(View v, View widgetCard) {
        if (v == null || v == widgetCard) return false;
        String res = getResEntryName(v);
        String cls = v.getClass().getName().toLowerCase(Locale.ROOT);
        if (res.contains("step_icon") || res.contains("step_text") || res.contains("step_num")
                || res.contains("arrow") || res.contains("drag") || res.contains("foot")
                || res.contains("shoe") || res.contains("icon")) {
            return false;
        }
        if (res.contains("bg") || res.contains("back") || res.contains("mask")
                || res.contains("blur") || res.contains("frost") || res.contains("glass")
                || res.contains("shade") || res.contains("shadow") || res.contains("panel")
                || res.contains("board") || res.contains("cover") || res.contains("frame")) {
            return true;
        }
        if (cls.contains("blur") || cls.contains("mask") || cls.contains("background")) {
            return true;
        }
        return v.getClass() == View.class && v.getBackground() != null;
    }

    private void stripForegroundRecursive(View v, View widgetCard) {
        if (v == null) return;
        disableLockTouchOnView(v);

        if (v != widgetCard && isBackgroundMaskLayer(v, widgetCard)) {
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    stripForegroundRecursive(vg.getChildAt(i), widgetCard);
                }
            }
            return;
        }

        if (v instanceof ViewGroup) {
            // 保留容器自身及其背景蒙版，递归隐藏内部前景子视图
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                stripForegroundRecursive(vg.getChildAt(i), widgetCard);
            }
            return;
        }

        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            tv.setTextColor(0x00000000);
            tv.setCompoundDrawables(null, null, null, null);
            if (tv.getBackground() == null) {
                tv.setVisibility(View.INVISIBLE);
            }
            return;
        }

        if (v instanceof ImageView) {
            ImageView iv = (ImageView) v;
            iv.setImageAlpha(0);
            if (iv.getBackground() == null) {
                iv.setVisibility(View.INVISIBLE);
            }
            return;
        }

        // 自定义叶子视图：若有背景蒙版则保留背景仅跳过 onDraw，否则设为 INVISIBLE（不塌陷布局）
        if (v.getBackground() != null) {
            sSkipOnDrawViews.put(v, Boolean.TRUE);
            ensureOnDrawHookForClass(v.getClass());
            v.invalidate();
        } else {
            v.setVisibility(View.INVISIBLE);
            v.setAlpha(0f);
        }
    }

    private String collectSubtreeText(View v) {
        StringBuilder sb = new StringBuilder();
        collectSubtreeTextInternal(v, sb, 0);
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private void collectSubtreeTextInternal(View v, StringBuilder sb, int depth) {
        if (v == null || depth > 4) return;
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null) sb.append(t).append(' ');
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectSubtreeTextInternal(vg.getChildAt(i), sb, depth + 1);
            }
        }
    }

    private void nukeViewCompletely(View v) {
        if (v == null) return;
        v.setVisibility(View.GONE);
        v.setAlpha(0f);
        v.setScaleX(0f);
        v.setScaleY(0f);
        v.setClickable(false);
        v.setLongClickable(false);
        v.setEnabled(false);
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null) {
            lp.width = 0;
            lp.height = 0;
            v.setLayoutParams(lp);
        }
    }

    // ==================== 4. 桌面挂件仅擦除「未安装天气」文字，不隐藏任何挂件 ====================

    private void hookLauncherWeatherTextOnly(ClassLoader cl) {
        XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) return;
                if (!(param.args[0] instanceof CharSequence)) return;
                String text = param.args[0].toString();
                if (text.contains("未安装天气")) {
                    param.args[0] = stripWeatherText(text);
                }
            }
        });

        String[] canvasClasses = {
                "android.graphics.BaseRecordingCanvas",
                "android.graphics.BaseCanvas"
        };
        for (String name : canvasClasses) {
            Class<?> cls = XposedHelpers.findClassIfExists(name, cl);
            if (cls == null) continue;
            XposedBridge.hookAllMethods(cls, "drawText", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0) return;
                    Object arg0 = param.args[0];

                    if (arg0 instanceof String && param.args.length == 4) {
                        String s = (String) arg0;
                        if (s.contains("未安装天气")) {
                            String cleaned = stripWeatherText(s);
                            if (cleaned.isEmpty()) {
                                param.setResult(null);
                            } else {
                                param.args[0] = cleaned;
                            }
                        }
                    } else if (arg0 instanceof CharSequence
                            && param.args.length >= 3
                            && param.args[1] instanceof Integer
                            && param.args[2] instanceof Integer) {
                        CharSequence cs = (CharSequence) arg0;
                        int start = (Integer) param.args[1];
                        int end = (Integer) param.args[2];
                        if (start >= 0 && end <= cs.length() && start < end) {
                            String sub = cs.subSequence(start, end).toString();
                            if (sub.contains("未安装天气")) {
                                String cleaned = stripWeatherText(sub);
                                if (cleaned.isEmpty()) {
                                    param.setResult(null);
                                } else {
                                    param.args[0] = cleaned;
                                    param.args[1] = 0;
                                    param.args[2] = cleaned.length();
                                }
                            }
                        }
                    } else if (arg0 instanceof char[]
                            && param.args.length >= 3
                            && param.args[1] instanceof Integer
                            && param.args[2] instanceof Integer) {
                        char[] arr = (char[]) arg0;
                        int start = (Integer) param.args[1];
                        int count = (Integer) param.args[2];
                        if (start >= 0 && count > 0 && start + count <= arr.length) {
                            String sub = new String(arr, start, count);
                            if (sub.contains("未安装天气")) {
                                String cleaned = stripWeatherText(sub);
                                if (cleaned.isEmpty()) {
                                    param.setResult(null);
                                } else {
                                    char[] newArr = cleaned.toCharArray();
                                    param.args[0] = newArr;
                                    param.args[1] = 0;
                                    param.args[2] = newArr.length;
                                }
                            }
                        }
                    }
                }
            });
        }
    }

    private String stripWeatherText(String s) {
        return s.replace("\n未安装天气", "")
                .replace("未安装天气\n", "")
                .replace("未安装天气", "")
                .trim();
    }

    // ==================== 4B. 桌面时钟/日期组件跳转谷歌时钟与日历，拦截原厂重装报错 ====================

    private void hookLauncherClockDateRedirect(ClassLoader cl) {
        hookLauncherPackageManagerForRedirect(cl);
        hookLauncherWidgetTapTracker();
        hookLauncherWidgetPendingIntentIntercept(cl);
        hookLauncherActivityLaunches(cl);
        XposedBridge.log(TAG + "Launcher Clock/Date + AppWidget redirect hooks installed");
    }

    private void hookLauncherPackageManagerForRedirect(ClassLoader cl) {
        Class<?> apm = XposedHelpers.findClassIfExists("android.app.ApplicationPackageManager", cl);
        if (apm == null) return;

        String[] pkgArgMethods = {
                "getLaunchIntentForPackage",
                "getPackageInfo",
                "getApplicationInfo",
                "getApplicationEnabledSetting"
        };
        for (String method : pkgArgMethods) {
            XposedBridge.hookAllMethods(apm, method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0) return;
                    Object arg0 = param.args[0];
                    if (VIVO_CLOCK.equals(arg0)) {
                        param.args[0] = GOOGLE_CLOCK_PKG;
                    } else if (VIVO_CALENDAR.equals(arg0)) {
                        param.args[0] = GOOGLE_CAL_PKG;
                    }
                }
            });
        }

        XposedBridge.hookAllMethods(apm, "getActivityInfo", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) return;
                if (!(param.args[0] instanceof ComponentName)) return;
                ComponentName cn = (ComponentName) param.args[0];
                if (VIVO_CLOCK.equals(cn.getPackageName())) {
                    param.args[0] = new ComponentName(GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
                } else if (VIVO_CALENDAR.equals(cn.getPackageName())) {
                    param.args[0] = new ComponentName(GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
                }
            }
        });

        String[] resolveMethods = {
                "resolveActivity",
                "resolveActivityAsUser",
                "queryIntentActivities",
                "queryIntentActivitiesAsUser"
        };
        for (String method : resolveMethods) {
            hookIntentArgs(apm, method);
        }
    }

    private void hookLauncherWidgetTapTracker() {
        XposedBridge.hookAllMethods(View.class, "dispatchTouchEvent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) return;
                if (!(param.args[0] instanceof MotionEvent)) return;
                if (!(param.thisObject instanceof View)) return;

                MotionEvent ev = (MotionEvent) param.args[0];
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    sLauncherDownRawX = ev.getRawX();
                    sLauncherDownRawY = ev.getRawY();
                    return;
                }
                if (action != MotionEvent.ACTION_UP) return;

                float dx = Math.abs(ev.getRawX() - sLauncherDownRawX);
                float dy = Math.abs(ev.getRawY() - sLauncherDownRawY);
                if (dx > 40f || dy > 40f) return;
                if ((ev.getEventTime() - ev.getDownTime()) > 550L) return;

                View v = (View) param.thisObject;
                safeRun("Launcher.TapTrack", () -> recordLauncherClockOrDateTap(v, ev));
            }
        });
    }

    private void recordLauncherClockOrDateTap(View v, MotionEvent ev) {
        if (v == null || ev == null) return;
        String cls = v.getClass().getName().toLowerCase(Locale.ROOT);
        if (cls.contains("bubbletextview") || cls.contains("appicon") || cls.contains("foldericon")) {
            return;
        }

        // 0. 精确识别 vivo 时钟天气 AppWidgetHostView：同一笔 UP 事件仅按真实屏幕坐标判定一次，防止子容器 ID 覆盖结果
        AppWidgetHostView hostView = findTimerAppWidgetHostView(v);
        if (hostView != null) {
            long evTime = ev.getEventTime();
            if (evTime == sLastProcessedTimerUpEventTime) {
                return;
            }
            sLastProcessedTimerUpEventTime = evTime;

            int detected = resolveTapTypeInTimerHost(hostView, ev.getRawX(), ev.getRawY());
            if (detected != TAP_NONE) {
                long now = SystemClock.uptimeMillis();
                sLastTimerWidgetTap = detected;
                sLastTimerWidgetTapMs = now;
                sLastTimerWidgetHostCtxRef = new WeakReference<>(hostView.getContext());
                sLastLauncherWidgetTap = detected;
                sLastLauncherWidgetTapMs = now;
            }
            return;
        }

        // 1. 非 AppWidgetHostView 时，仅按明确文本/纯日期ID识别（绝不把含 weather 的容器名误判为日期）
        String res = getResEntryName(v);
        String txt = (v instanceof TextView) ? extractViewText(v) : "";

        if (isDateIndicator(txt, res)) {
            sLastLauncherWidgetTap = TAP_DATE;
            sLastLauncherWidgetTapMs = SystemClock.uptimeMillis();
            return;
        }
        if (isClockIndicator(txt, res)) {
            sLastLauncherWidgetTap = TAP_CLOCK;
            sLastLauncherWidgetTapMs = SystemClock.uptimeMillis();
            return;
        }

        // 2. 若是整体自绘时钟/天气挂件，按点击位置上下分区（上 70% 为时间，下 30% 为日期）
        if (isClockWeatherWidgetContainer(v, cls, res)) {
            int h = v.getHeight();
            if (h > 80) {
                float y = ev.getY();
                if (y >= 0f && y <= h) {
                    sLastLauncherWidgetTap = (y < h * 0.70f) ? TAP_CLOCK : TAP_DATE;
                    sLastLauncherWidgetTapMs = SystemClock.uptimeMillis();
                }
            }
        }
    }

    private AppWidgetHostView findTimerAppWidgetHostView(View v) {
        View cur = v;
        for (int depth = 0; depth < 14 && cur != null; depth++) {
            if (cur instanceof AppWidgetHostView) {
                AppWidgetHostView host = (AppWidgetHostView) cur;
                if (isTimerWidgetHost(host)) {
                    return host;
                }
                return null;
            }
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return null;
    }

    private boolean isTimerWidgetHost(AppWidgetHostView host) {
        if (host == null) return false;
        try {
            AppWidgetProviderInfo info = host.getAppWidgetInfo();
            if (info == null || info.provider == null) return false;
            String pkg = info.provider.getPackageName();
            return VIVO_TIMER_WIDGET_PKG.equals(pkg) || VIVO_DOUBLE_CLOCK_WIDGET_PKG.equals(pkg);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private int resolveTapTypeInTimerHost(AppWidgetHostView hostView, float rawX, float rawY) {
        if (hostView == null) return TAP_NONE;

        // 1. 先看 Provider 类型：纯日期组件直接日历，纯时钟/倒计时组件直接时钟
        try {
            AppWidgetProviderInfo info = hostView.getAppWidgetInfo();
            if (info != null && info.provider != null) {
                String providerCls = info.provider.getClassName().toLowerCase(Locale.ROOT);
                if (providerCls.contains("datewidget")) {
                    return TAP_DATE;
                }
                if (!providerCls.contains("weather") && !providerCls.contains("date")
                        && (providerCls.contains("timewidget")
                        || providerCls.contains("timerwidget")
                        || providerCls.contains("worldclock")
                        || providerCls.contains("analog")
                        || providerCls.contains("shadow")
                        || providerCls.contains("perspective"))) {
                    return TAP_CLOCK;
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. 动态扫描挂件内部真实可见的时间/日期 TextView 位置，按屏幕坐标精准判定
        // bounds: [0]=clockTop, [1]=clockBottom, [2]=dateTop, [3]=dateBottom, [4]=directHit (TAP_*)
        int[] bounds = new int[]{
                Integer.MAX_VALUE, Integer.MIN_VALUE,
                Integer.MAX_VALUE, Integer.MIN_VALUE,
                TAP_NONE
        };
        if (rawX >= 0f && rawY >= 0f) {
            scanTimerWidgetTextGeometry(hostView, rawX, rawY, bounds);
            if (bounds[4] != TAP_NONE) {
                XposedBridge.log(TAG + "[Launcher] TimerWidget direct text hit -> "
                        + (bounds[4] == TAP_DATE ? "DATE" : "CLOCK")
                        + " rawY=" + Math.round(rawY));
                return bounds[4];
            }

            boolean hasClock = bounds[0] < bounds[1];
            boolean hasDate = bounds[2] < bounds[3];
            if (hasDate) {
                float splitY = (hasClock && bounds[1] <= bounds[2] + 24)
                        ? ((bounds[1] + bounds[2]) * 0.5f)
                        : (bounds[2] - 24f);
                int result = (rawY < splitY) ? TAP_CLOCK : TAP_DATE;
                XposedBridge.log(TAG + "[Launcher] TimerWidget geometry split -> "
                        + (result == TAP_DATE ? "DATE" : "CLOCK")
                        + " rawY=" + Math.round(rawY)
                        + " splitY=" + Math.round(splitY)
                        + " clockY=[" + bounds[0] + "," + bounds[1] + "]"
                        + " dateY=[" + bounds[2] + "," + bounds[3] + "]");
                return result;
            }
        }

        // 3. 兜底：若为纯图片/自绘无 TextView，按 AppWidgetHostView 相对位置分区（竖版上 70% 时间，下 30% 日期）
        if (rawX >= 0f && rawY >= 0f) {
            int w = hostView.getWidth();
            int h = hostView.getHeight();
            if (w > 40 && h > 40) {
                int[] loc = new int[2];
                hostView.getLocationOnScreen(loc);
                float relX = rawX - loc[0];
                float relY = rawY - loc[1];
                if (relX >= -20f && relX <= w + 20f && relY >= -20f && relY <= h + 20f) {
                    int result;
                    if (w > h * 1.45f) {
                        result = (relX < w * 0.55f) ? TAP_CLOCK : TAP_DATE;
                    } else {
                        result = (relY < h * 0.70f) ? TAP_CLOCK : TAP_DATE;
                    }
                    XposedBridge.log(TAG + "[Launcher] TimerWidget ratio fallback -> "
                            + (result == TAP_DATE ? "DATE" : "CLOCK")
                            + " relY=" + Math.round(relY) + "/" + h);
                    return result;
                }
            }
        }
        return TAP_NONE;
    }

    private void scanTimerWidgetTextGeometry(View v, float rawX, float rawY, int[] bounds) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) return;

        if (v instanceof TextView) {
            String txt = extractViewText(v);
            String res = getResEntryName(v);
            boolean isDate = isDateText(txt) || isPureDateResId(res);
            boolean isClock = !isDate && (isClockText(txt) || isPureClockResId(res));

            if (isDate || isClock) {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                int left = loc[0];
                int top = loc[1];
                int right = left + w;
                int bottom = top + h;

                if (isDate) {
                    if (top < bounds[2]) bounds[2] = top;
                    if (bottom > bounds[3]) bounds[3] = bottom;
                } else {
                    if (top < bounds[0]) bounds[0] = top;
                    if (bottom > bounds[1]) bounds[1] = bottom;
                }

                // 允许 14px 边缘容差
                if (rawX >= left - 14f && rawX <= right + 14f
                        && rawY >= top - 14f && rawY <= bottom + 14f) {
                    bounds[4] = isDate ? TAP_DATE : TAP_CLOCK;
                }
            }
            return;
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanTimerWidgetTextGeometry(vg.getChildAt(i), rawX, rawY, bounds);
            }
        }
    }

    private void hookLauncherWidgetPendingIntentIntercept(ClassLoader cl) {
        // 1. 拦截标准 AppWidget 点击路径：RemoteViews.startPendingIntent(View, PendingIntent, Pair)
        XposedBridge.hookAllMethods(RemoteViews.class, "startPendingIntent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("Launcher.RemoteViewsPI", () -> {
                    if (param.args == null || param.args.length < 2) return;
                    if (!(param.args[0] instanceof View)) return;
                    View clicked = (View) param.args[0];
                    AppWidgetHostView host = findTimerAppWidgetHostView(clicked);
                    if (host == null) return;

                    int tap = resolveTapTypeFromClickViewOrRecent(clicked, host);
                    XposedBridge.log(TAG + "[Launcher] Intercepted RemoteViews.startPendingIntent on timerwidget (tap="
                            + tap + ", viewId=" + getResEntryName(clicked) + ")");
                    launchGoogleClockOrCalendarDirect(host.getContext(), tap);
                    clearTimerWidgetTapState();
                    param.setResult(Boolean.TRUE);
                });
            }
        });

        // 2. 兜底拦截直接走 startIntentSender / PendingIntent.send 的 OriginOS 桌面路径
        Class<?> ctxImpl = XposedHelpers.findClassIfExists("android.app.ContextImpl", cl);
        if (ctxImpl != null) {
            hookLauncherIntentSenderMethod(ctxImpl, "startIntentSender");
        }
        hookLauncherIntentSenderMethod(Activity.class, "startIntentSenderForResult");
        hookLauncherIntentSenderMethod(Activity.class, "startIntentSender");

        XposedBridge.hookAllMethods(PendingIntent.class, "send", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("Launcher.PendingIntentSend", () -> {
                    if (!(param.thisObject instanceof PendingIntent)) return;
                    PendingIntent pi = (PendingIntent) param.thisObject;
                    String creator = null;
                    try {
                        creator = pi.getCreatorPackage();
                    } catch (Throwable ignored) {
                    }
                    if (!VIVO_TIMER_WIDGET_PKG.equals(creator) && !VIVO_DOUBLE_CLOCK_WIDGET_PKG.equals(creator)) {
                        return;
                    }
                    int recentTap = getRecentTimerWidgetTap();
                    if (recentTap == TAP_NONE) return;
                    Context ctx = resolveCachedTimerHostContext(param.args);
                    if (ctx == null) return;
                    XposedBridge.log(TAG + "[Launcher] Intercepted PendingIntent.send from " + creator + " (tap=" + recentTap + ")");
                    launchGoogleClockOrCalendarDirect(ctx, recentTap);
                    clearTimerWidgetTapState();
                    param.setResult(null);
                });
            }
        });
    }

    private void hookLauncherIntentSenderMethod(Class<?> clazz, String methodName) {
        XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("Launcher.IntentSender", () -> {
                    int recentTap = getRecentTimerWidgetTap();
                    if (recentTap == TAP_NONE) return;
                    Context ctx = (param.thisObject instanceof Context)
                            ? (Context) param.thisObject
                            : resolveCachedTimerHostContext(param.args);
                    if (ctx == null) return;
                    XposedBridge.log(TAG + "[Launcher] Intercepted " + methodName + " for timerwidget (tap=" + recentTap + ")");
                    launchGoogleClockOrCalendarDirect(ctx, recentTap);
                    clearTimerWidgetTapState();
                    param.setResult(null);
                });
            }
        });
    }

    private int resolveTapTypeFromClickViewOrRecent(View clicked, AppWidgetHostView host) {
        // 优先使用 ACTION_UP 阶段基于真实点击坐标与文字位置算出的精准结果，避免外层容器 ID（含 weather）干扰
        int recent = getRecentTimerWidgetTap();
        if (recent != TAP_NONE) {
            return recent;
        }
        if (clicked != null && clicked != host) {
            String res = getResEntryName(clicked);
            String txt = (clicked instanceof TextView) ? extractViewText(clicked) : "";
            if (isDateIndicator(txt, res)) return TAP_DATE;
            if (isClockIndicator(txt, res)) return TAP_CLOCK;
        }
        int byProvider = resolveTapTypeInTimerHost(host, -1f, -1f);
        return (byProvider != TAP_NONE) ? byProvider : TAP_CLOCK;
    }

    private int getRecentTimerWidgetTap() {
        long now = SystemClock.uptimeMillis();
        if (sLastTimerWidgetTap != TAP_NONE && (now - sLastTimerWidgetTapMs) <= 650L) {
            return sLastTimerWidgetTap;
        }
        return TAP_NONE;
    }

    private void clearTimerWidgetTapState() {
        sLastTimerWidgetTap = TAP_NONE;
        sLastTimerWidgetTapMs = 0L;
        sLastLauncherWidgetTap = TAP_NONE;
        sLastLauncherWidgetTapMs = 0L;
    }

    private Context resolveCachedTimerHostContext(Object[] args) {
        if (args != null) {
            for (Object arg : args) {
                if (arg instanceof Context) return (Context) arg;
            }
        }
        WeakReference<Context> ref = sLastTimerWidgetHostCtxRef;
        if (ref != null) {
            Context c = ref.get();
            if (c != null) return c;
        }
        return resolveCurrentAppContext();
    }

    private void launchGoogleClockOrCalendarDirect(Context ctx, int tapType) {
        if (ctx == null) return;
        long now = SystemClock.uptimeMillis();
        if (now - sLastDirectGoogleLaunchMs < 500L) {
            return;
        }
        sLastDirectGoogleLaunchMs = now;

        String targetPkg = (tapType == TAP_DATE) ? GOOGLE_CAL_PKG : GOOGLE_CLOCK_PKG;
        String targetCls = (tapType == TAP_DATE) ? GOOGLE_CAL_CLS : GOOGLE_CLOCK_CLS;
        Intent intent = new Intent(Intent.ACTION_MAIN);
        resetToGoogle(intent, targetPkg, targetCls);
        try {
            ctx.startActivity(intent);
            XposedBridge.log(TAG + "[Launcher] Directly launched " + targetPkg + " (tap=" + tapType + ")");
        } catch (Throwable t) {
            // 兜底：通过 PackageManager 查询默认入口启动
            try {
                Intent fallback = ctx.getPackageManager().getLaunchIntentForPackage(targetPkg);
                if (fallback != null) {
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    ctx.startActivity(fallback);
                    XposedBridge.log(TAG + "[Launcher] Fallback launched " + targetPkg);
                }
            } catch (Throwable t2) {
                XposedBridge.log(TAG + "[Launcher] Failed to launch " + targetPkg + ": " + t2);
            }
        }
    }

    private boolean isPureDateResId(String lowerRes) {
        if (lowerRes == null || lowerRes.isEmpty()) return false;
        if (lowerRes.contains("timeweather") || lowerRes.contains("time_weather")
                || lowerRes.contains("root") || lowerRes.contains("container")
                || lowerRes.contains("layout") || lowerRes.contains("clock")
                || lowerRes.contains("hour") || lowerRes.contains("minute")) {
            return false;
        }
        return lowerRes.contains("date")
                || lowerRes.contains("week")
                || lowerRes.contains("calendar")
                || lowerRes.contains("lunar");
    }

    private boolean isPureClockResId(String lowerRes) {
        if (lowerRes == null || lowerRes.isEmpty()) return false;
        if (lowerRes.contains("date") || lowerRes.contains("week")
                || lowerRes.contains("calendar") || lowerRes.contains("lunar")) {
            return false;
        }
        return lowerRes.contains("hour")
                || lowerRes.contains("minute")
                || lowerRes.contains("time_view")
                || lowerRes.contains("clock_text")
                || lowerRes.contains("clock_time")
                || lowerRes.contains("digital_clock")
                || lowerRes.contains("time_num");
    }

    private boolean isDateText(String lowerTxt) {
        if (lowerTxt == null || lowerTxt.isEmpty() || lowerTxt.length() > 28) return false;
        if (lowerTxt.contains("周") || lowerTxt.contains("星期")) return true;
        if (lowerTxt.contains("/") && lowerTxt.length() <= 16) {
            int slash = lowerTxt.indexOf('/');
            if (slash > 0 && slash < lowerTxt.length() - 1
                    && Character.isDigit(lowerTxt.charAt(slash - 1))
                    && Character.isDigit(lowerTxt.charAt(slash + 1))) {
                return true;
            }
        }
        return lowerTxt.contains("月") && lowerTxt.contains("日");
    }

    private boolean isClockText(String lowerTxt) {
        if (lowerTxt == null || lowerTxt.isEmpty() || lowerTxt.length() > 8) return false;
        if (lowerTxt.contains(":")) {
            String stripped = lowerTxt.replace(":", "").trim();
            return isAllDigits(stripped) && stripped.length() >= 3 && stripped.length() <= 4;
        }
        return isAllDigits(lowerTxt) && (lowerTxt.length() == 2 || lowerTxt.length() == 1);
    }

    private boolean isDateIndicator(String lowerTxt, String lowerRes) {
        if (isDateText(lowerTxt)) return true;
        return isPureDateResId(lowerRes);
    }

    private boolean isClockIndicator(String lowerTxt, String lowerRes) {
        if (isClockText(lowerTxt)) return true;
        return isPureClockResId(lowerRes);
    }

    private boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private boolean isClockWeatherWidgetContainer(View v, String lowerCls, String lowerRes) {
        boolean nameMatch = lowerCls.contains("clock") || lowerCls.contains("weather")
                || lowerRes.contains("clock") || lowerRes.contains("weather");
        if (!nameMatch) return false;
        return v.getWidth() > 120 && v.getHeight() > 120;
    }

    private void hookLauncherActivityLaunches(ClassLoader cl) {
        Class<?> ctxImpl = XposedHelpers.findClassIfExists("android.app.ContextImpl", cl);
        if (ctxImpl != null) {
            hookLauncherStartMethod(ctxImpl, "startActivity", true);
            hookLauncherStartMethod(ctxImpl, "startActivityAsUser", true);
        }

        hookLauncherStartMethod(Activity.class, "startActivityForResult", true);
        hookLauncherStartMethod(Instrumentation.class, "execStartActivity", true);

        // 若挂件通过 PendingIntent 预构建跳转，创建时同样做重定向（不取消，避免空指针）
        hookLauncherStartMethod(PendingIntent.class, "getActivity", false);
        hookLauncherStartMethod(PendingIntent.class, "getActivityAsUser", false);
    }

    private void hookLauncherStartMethod(Class<?> clazz, String methodName, boolean allowCancel) {
        XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null) return;
                for (Object arg : param.args) {
                    if (arg instanceof Intent) {
                        int action = handleLauncherIntent((Intent) arg, allowCancel);
                        if (action == LAUNCHER_INTENT_CANCEL && allowCancel) {
                            param.setResult(null);
                            return;
                        }
                    }
                }
            }
        });
    }

    private int handleLauncherIntent(Intent intent, boolean consumeTap) {
        if (intent == null) return LAUNCHER_INTENT_PASS;

        ComponentName cn = intent.getComponent();
        String targetPkg = (cn != null) ? cn.getPackageName() : intent.getPackage();
        String action = intent.getAction();
        String type = intent.getType();
        String dataStr = intent.getDataString();

        // 已重定向好的谷歌时钟/日历标准启动不再重复干预
        if ((GOOGLE_CLOCK_PKG.equals(targetPkg) || GOOGLE_CAL_PKG.equals(targetPkg))
                && Intent.ACTION_MAIN.equals(action)
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            return LAUNCHER_INTENT_PASS;
        }

        int recentTap = getRecentLauncherWidgetTap();

        // 1. 直接指向 vivo 日历
        if (VIVO_CALENDAR.equals(targetPkg)) {
            resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
            if (consumeTap) clearRecentLauncherWidgetTap();
            XposedBridge.log(TAG + "[Launcher] Redirected vivo Calendar -> Google Calendar");
            return LAUNCHER_INTENT_REWRITTEN;
        }

        // 2. 直接指向 vivo 时钟（若用户明确点击了日期区域则跳谷歌日历，否则跳谷歌时钟）
        if (VIVO_CLOCK.equals(targetPkg)) {
            if (recentTap == TAP_DATE) {
                resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
                XposedBridge.log(TAG + "[Launcher] Date tap on clock widget -> Google Calendar");
            } else {
                resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
                XposedBridge.log(TAG + "[Launcher] Redirected vivo Clock -> Google Clock");
            }
            if (consumeTap) clearRecentLauncherWidgetTap();
            return LAUNCHER_INTENT_REWRITTEN;
        }

        // 3. 检测 vivo 桌面触发的「未安装内置应用恢复/安装」异常 Intent（导致 InstallerX 弹出“分析失败”）
        boolean isStandardLauncherIcon = Intent.ACTION_MAIN.equals(action)
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER);
        boolean isVivoWeather = VIVO_WEATHER.equals(targetPkg);
        boolean isBrokenInstallOrRestore = !isStandardLauncherIcon
                && isLauncherRestoreOrInstallIntent(intent, targetPkg, action, type, dataStr);

        if (isVivoWeather || isBrokenInstallOrRestore) {
            String summary = describeIntentForMatch(intent, targetPkg, action, type, dataStr);
            String lower = summary.toLowerCase(Locale.ROOT);
            XposedBridge.log(TAG + "[Launcher] Intercepted widget/restore intent (tap=" + recentTap + "): " + summary);

            if (recentTap == TAP_DATE) {
                resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
                if (consumeTap) clearRecentLauncherWidgetTap();
                return LAUNCHER_INTENT_REWRITTEN;
            }
            if (recentTap == TAP_CLOCK) {
                resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
                if (consumeTap) clearRecentLauncherWidgetTap();
                return LAUNCHER_INTENT_REWRITTEN;
            }

            if (lower.contains("bbk.calendar") || lower.contains("calendar")) {
                resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
                return LAUNCHER_INTENT_REWRITTEN;
            }
            if (lower.contains("bbkclock") || lower.contains("clock")) {
                resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
                return LAUNCHER_INTENT_REWRITTEN;
            }

            // 未安装天气或无效的内置应用恢复安装请求：直接拦截取消，不再触发 InstallerX 报错
            if (consumeTap) clearRecentLauncherWidgetTap();
            XposedBridge.log(TAG + "[Launcher] Cancelled invalid restore/install intent to prevent InstallerX error");
            return LAUNCHER_INTENT_CANCEL;
        }

        return LAUNCHER_INTENT_PASS;
    }

    private int getRecentLauncherWidgetTap() {
        long now = SystemClock.uptimeMillis();
        if (sLastLauncherWidgetTap != TAP_NONE && (now - sLastLauncherWidgetTapMs) <= 1500L) {
            return sLastLauncherWidgetTap;
        }
        return TAP_NONE;
    }

    private void clearRecentLauncherWidgetTap() {
        sLastLauncherWidgetTap = TAP_NONE;
        sLastLauncherWidgetTapMs = 0L;
    }

    private boolean isLauncherRestoreOrInstallIntent(
            Intent intent, String targetPkg, String action, String type, String dataStr) {
        String lowerAct = (action != null) ? action.toLowerCase(Locale.ROOT) : "";
        String lowerPkg = (targetPkg != null) ? targetPkg.toLowerCase(Locale.ROOT) : "";
        String lowerType = (type != null) ? type.toLowerCase(Locale.ROOT) : "";
        String lowerData = (dataStr != null) ? dataStr.toLowerCase(Locale.ROOT) : "";

        if (Intent.ACTION_INSTALL_PACKAGE.equals(action)) return true;
        if (lowerType.contains("vnd.android.package-archive")) return true;
        if (lowerPkg.contains("packageinstaller")
                || lowerPkg.contains("com.rosan.installer.x")
                || lowerPkg.contains("apprecovery")
                || lowerPkg.contains("apprestore")) {
            return true;
        }
        if (lowerAct.contains("install") || lowerAct.contains("restore") || lowerAct.contains("recover")) {
            return true;
        }
        if (lowerData.startsWith("package:") && (lowerData.contains("bbkclock")
                || lowerData.contains("calendar") || lowerData.contains("weather"))) {
            return true;
        }
        if ((lowerPkg.contains("bbk.appstore") || lowerPkg.contains("vivo.appstore"))
                && getRecentLauncherWidgetTap() != TAP_NONE) {
            return true;
        }
        if (Intent.ACTION_VIEW.equals(action) && getRecentLauncherWidgetTap() != TAP_NONE) {
            return true;
        }
        return false;
    }

    private String describeIntentForMatch(
            Intent intent, String targetPkg, String action, String type, String dataStr) {
        StringBuilder sb = new StringBuilder();
        sb.append("act=").append(action)
                .append(" pkg=").append(targetPkg)
                .append(" cmp=").append(intent.getComponent())
                .append(" type=").append(type)
                .append(" data=").append(dataStr);
        try {
            Bundle extras = intent.getExtras();
            if (extras != null && !extras.isEmpty()) {
                sb.append(" extras={");
                int count = 0;
                for (String key : extras.keySet()) {
                    if (count++ >= 12) break;
                    Object val = extras.get(key);
                    sb.append(key).append('=').append(val).append(", ");
                }
                sb.append('}');
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    // ==================== 4C. 直接 Hook com.vivo.timerwidget 进程（双保险） ====================

    private void hookTimerWidgetProviderProcess(ClassLoader cl, String processPkg) {
        // 1. 源头擦除 RemoteViews 中的「未安装天气」文本
        XposedBridge.hookAllMethods(RemoteViews.class, "setTextViewText", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 2) return;
                if (!(param.args[1] instanceof CharSequence)) return;
                String s = param.args[1].toString();
                if (s.contains("未安装天气")) {
                    param.args[1] = stripWeatherText(s);
                }
            }
        });

        // 2. 包查询重定向：让时间组件认为谷歌时钟与日历已安装（不篡改天气的 getPackageInfo 以免影响渲染）
        Class<?> apm = XposedHelpers.findClassIfExists("android.app.ApplicationPackageManager", cl);
        if (apm != null) {
            String[] safePkgMethods = {
                    "getPackageInfo",
                    "getApplicationInfo",
                    "getApplicationEnabledSetting"
            };
            for (String m : safePkgMethods) {
                XposedBridge.hookAllMethods(apm, m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length == 0) return;
                        Object arg0 = param.args[0];
                        if (VIVO_CLOCK.equals(arg0)) {
                            param.args[0] = GOOGLE_CLOCK_PKG;
                        } else if (VIVO_CALENDAR.equals(arg0)) {
                            param.args[0] = GOOGLE_CAL_PKG;
                        }
                    }
                });
            }

            XposedBridge.hookAllMethods(apm, "getLaunchIntentForPackage", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0) return;
                    Object arg0 = param.args[0];
                    if (VIVO_CLOCK.equals(arg0)) {
                        param.args[0] = GOOGLE_CLOCK_PKG;
                    } else if (VIVO_CALENDAR.equals(arg0) || VIVO_WEATHER.equals(arg0)) {
                        param.args[0] = GOOGLE_CAL_PKG;
                    }
                }
            });

            String[] resolveMethods = {
                    "resolveActivity",
                    "resolveActivityAsUser",
                    "queryIntentActivities",
                    "queryIntentActivitiesAsUser"
            };
            for (String m : resolveMethods) {
                hookTimerWidgetIntentMethod(apm, m, false);
            }
        }

        // 3. 记录组件点击广播上下文（区分时间点击还是日期/天气点击）
        XposedBridge.hookAllMethods(BroadcastReceiver.class, "onReceive", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 2) return;
                if (!(param.args[1] instanceof Intent)) return;
                Intent in = (Intent) param.args[1];
                String act = in.getAction();
                if (act == null) return;
                String lowerAct = act.toLowerCase(Locale.ROOT);
                if (lowerAct.contains("click") || lowerAct.contains("jump")
                        || lowerAct.contains("open") || lowerAct.contains("clock")
                        || lowerAct.contains("date") || lowerAct.contains("weather")
                        || lowerAct.contains("calendar")) {
                    String desc = describeIntentForMatch(in, in.getPackage(), act, in.getType(), in.getDataString());
                    sLastTimerBroadcastDesc = desc.toLowerCase(Locale.ROOT);
                    sLastTimerBroadcastMs = SystemClock.uptimeMillis();
                    XposedBridge.log(TAG + "[" + processPkg + "] Broadcast: " + desc);
                }
            }
        });

        // 4. Hook RemoteViews.setOnClickPendingIntent：若视图 ID 明确区分时钟/日期，直接绑定谷歌时钟或日历
        XposedBridge.hookAllMethods(RemoteViews.class, "setOnClickPendingIntent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("TimerWidget.SetClickPI", () -> {
                    if (param.args == null || param.args.length < 2) return;
                    if (!(param.args[0] instanceof Integer)) return;
                    int viewId = (Integer) param.args[0];
                    Context appCtx = resolveCurrentAppContext();
                    if (appCtx == null) return;
                    String entry = "";
                    try {
                        entry = appCtx.getResources().getResourceEntryName(viewId).toLowerCase(Locale.ROOT);
                    } catch (Throwable ignored) {
                    }
                    if (entry.isEmpty()) return;

                    int targetTap = classifyTimerWidgetViewId(entry);
                    if (targetTap == TAP_NONE) return;

                    String targetPkg = (targetTap == TAP_DATE) ? GOOGLE_CAL_PKG : GOOGLE_CLOCK_PKG;
                    String targetCls = (targetTap == TAP_DATE) ? GOOGLE_CAL_CLS : GOOGLE_CLOCK_CLS;
                    Intent launchIntent = new Intent(Intent.ACTION_MAIN);
                    resetToGoogle(launchIntent, targetPkg, targetCls);
                    int reqCode = 0x5100 + (viewId & 0x0FFF);
                    PendingIntent replaced = PendingIntent.getActivity(
                            appCtx,
                            reqCode,
                            launchIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    if (replaced != null) {
                        param.args[1] = replaced;
                        XposedBridge.log(TAG + "[" + processPkg + "] Rebound viewId=" + entry + " -> " + targetPkg);
                    }
                });
            }
        });

        // 5. 拦截所有 Activity 启动与 PendingIntent 构建，彻底杜绝发往 InstallerX 的异常恢复安装请求
        Class<?> ctxImpl = XposedHelpers.findClassIfExists("android.app.ContextImpl", cl);
        if (ctxImpl != null) {
            hookTimerWidgetIntentMethod(ctxImpl, "startActivity", true);
            hookTimerWidgetIntentMethod(ctxImpl, "startActivityAsUser", true);
        }
        hookTimerWidgetIntentMethod(Activity.class, "startActivityForResult", true);
        hookTimerWidgetIntentMethod(Instrumentation.class, "execStartActivity", true);
        hookTimerWidgetIntentMethod(PendingIntent.class, "getActivity", false);
        hookTimerWidgetIntentMethod(PendingIntent.class, "getActivityAsUser", false);
    }

    private int classifyTimerWidgetViewId(String lowerEntry) {
        if (lowerEntry == null || lowerEntry.isEmpty()) return TAP_NONE;
        if (lowerEntry.contains("timeweather") || lowerEntry.contains("time_weather")
                || lowerEntry.contains("root") || lowerEntry.contains("widget_bg")
                || lowerEntry.contains("container") || lowerEntry.contains("layout")) {
            return TAP_NONE;
        }
        boolean hasDateWord = lowerEntry.contains("date")
                || lowerEntry.contains("week")
                || lowerEntry.contains("lunar")
                || lowerEntry.contains("calendar");
        boolean hasClockWord = lowerEntry.contains("clock")
                || lowerEntry.contains("hour")
                || lowerEntry.contains("minute")
                || lowerEntry.contains("time_text")
                || lowerEntry.contains("time_view");
        if (hasDateWord && !hasClockWord) return TAP_DATE;
        if (hasClockWord && !hasDateWord) return TAP_CLOCK;
        return TAP_NONE;
    }

    private void hookTimerWidgetIntentMethod(Class<?> clazz, String methodName, boolean allowCancel) {
        XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null) return;
                for (Object arg : param.args) {
                    if (arg instanceof Intent) {
                        int action = handleTimerWidgetIntent((Intent) arg);
                        if (action == LAUNCHER_INTENT_CANCEL && allowCancel) {
                            param.setResult(null);
                            return;
                        }
                    }
                }
            }
        });
    }

    private int handleTimerWidgetIntent(Intent intent) {
        if (intent == null) return LAUNCHER_INTENT_PASS;
        ComponentName cn = intent.getComponent();
        String targetPkg = (cn != null) ? cn.getPackageName() : intent.getPackage();
        String action = intent.getAction();
        String type = intent.getType();
        String dataStr = intent.getDataString();

        if ((GOOGLE_CLOCK_PKG.equals(targetPkg) || GOOGLE_CAL_PKG.equals(targetPkg))
                && Intent.ACTION_MAIN.equals(action)
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            return LAUNCHER_INTENT_PASS;
        }

        if (VIVO_CLOCK.equals(targetPkg)) {
            resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
            XposedBridge.log(TAG + "[TimerWidget] Redirected vivo Clock -> Google Clock");
            return LAUNCHER_INTENT_REWRITTEN;
        }
        if (VIVO_CALENDAR.equals(targetPkg) || VIVO_WEATHER.equals(targetPkg)) {
            resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
            XposedBridge.log(TAG + "[TimerWidget] Redirected " + targetPkg + " -> Google Calendar");
            return LAUNCHER_INTENT_REWRITTEN;
        }

        String summary = describeIntentForMatch(intent, targetPkg, action, type, dataStr);
        String lower = summary.toLowerCase(Locale.ROOT);
        boolean recentBroadcastValid = (SystemClock.uptimeMillis() - sLastTimerBroadcastMs) <= 2000L;
        String ctxDesc = recentBroadcastValid ? (lower + " " + sLastTimerBroadcastDesc) : lower;

        boolean looksLikeRestoreOrInstall = isLauncherRestoreOrInstallIntent(intent, targetPkg, action, type, dataStr)
                || lower.contains("bbk.appstore")
                || lower.contains("vivo.appstore")
                || lower.contains("bbkclock")
                || lower.contains("bbk.calendar")
                || lower.contains("vivo.weather");

        if (looksLikeRestoreOrInstall) {
            XposedBridge.log(TAG + "[TimerWidget] Intercepted restore/install intent: " + summary);
            String cleanedCtx = ctxDesc
                    .replace("timeweatherwidgetprovider", "")
                    .replace("timeweatherhorizontalwidgetprovider", "")
                    .replace("timeweather", "")
                    .replace("time_weather", "");
            if (cleanedCtx.contains("bbkclock") || cleanedCtx.contains("deskclock")
                    || cleanedCtx.contains("clock") || cleanedCtx.contains("alarm")) {
                resetToGoogle(intent, GOOGLE_CLOCK_PKG, GOOGLE_CLOCK_CLS);
                return LAUNCHER_INTENT_REWRITTEN;
            }
            if (cleanedCtx.contains("bbk.calendar") || cleanedCtx.contains("calendar")
                    || cleanedCtx.contains("date") || cleanedCtx.contains("lunar")
                    || cleanedCtx.contains("vivo.weather")) {
                resetToGoogle(intent, GOOGLE_CAL_PKG, GOOGLE_CAL_CLS);
                return LAUNCHER_INTENT_REWRITTEN;
            }
            XposedBridge.log(TAG + "[TimerWidget] Cancelled unknown restore/install intent");
            return LAUNCHER_INTENT_CANCEL;
        }

        return LAUNCHER_INTENT_PASS;
    }

    private Context resolveCurrentAppContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = XposedHelpers.callStaticMethod(at, "currentApplication");
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ==================== 5. 长按电源键 0.5 秒打开 VISTrigger ====================

    private void hookPowerKeyLongPressAssist(ClassLoader cl) {
        String[] pwmClasses = {
                "com.android.server.policy.PhoneWindowManager",
                "com.android.server.policy.VivoPhoneWindowManager"
        };
        boolean hookedAnyPwm = false;

        for (String name : pwmClasses) {
            Class<?> pwmCls = XposedHelpers.findClassIfExists(name, cl);
            if (pwmCls == null) continue;
            hookedAnyPwm = true;

            XposedBridge.hookAllMethods(pwmCls, "interceptKeyBeforeQueueing", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) return;
                    if (!(param.args[0] instanceof KeyEvent) || !(param.args[1] instanceof Integer)) return;
                    KeyEvent event = (KeyEvent) param.args[0];
                    int policyFlags = (Integer) param.args[1];
                    safeRun("PowerKey.Intercept", () -> handlePowerKeyEvent(param.thisObject, event, policyFlags));
                }
            });

            XposedBridge.hookAllMethods(pwmCls, "powerPress", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (SystemClock.uptimeMillis() < sSuppressPowerSleepUntilMs) {
                        XposedBridge.log(TAG + "Suppressed powerPress after 0.5s VISTrigger");
                        param.setResult(null);
                    }
                }
            });

            XposedBridge.hookAllMethods(pwmCls, "sleepDefaultDisplayFromPowerButton", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (SystemClock.uptimeMillis() < sSuppressPowerSleepUntilMs) {
                        XposedBridge.log(TAG + "Suppressed sleepDefaultDisplayFromPowerButton after 0.5s VISTrigger");
                        param.setResult(null);
                    }
                }
            });
        }

        XposedBridge.hookAllMethods(PowerManager.class, "goToSleep", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (SystemClock.uptimeMillis() < sSuppressPowerSleepUntilMs && isPowerButtonSleepCall(param.args)) {
                    XposedBridge.log(TAG + "Suppressed PowerManager.goToSleep(POWER_BUTTON) after 0.5s VISTrigger");
                    param.setResult(null);
                }
            }
        });

        Class<?> pmsCls = XposedHelpers.findClassIfExists("com.android.server.power.PowerManagerService", cl);
        if (pmsCls != null) {
            XposedBridge.hookAllMethods(pmsCls, "goToSleepInternal", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (SystemClock.uptimeMillis() < sSuppressPowerSleepUntilMs && isPowerButtonSleepCall(param.args)) {
                        XposedBridge.log(TAG + "Suppressed PowerManagerService.goToSleepInternal(POWER_BUTTON)");
                        param.setResult(null);
                    }
                }
            });
        }

        XposedBridge.log(TAG + "PowerKeyAssist hook installed (pwmFound=" + hookedAnyPwm + ")");
    }

    private boolean isPowerButtonSleepCall(Object[] args) {
        if (args == null || args.length < 2) return false;
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i] instanceof Long && args[i + 1] instanceof Integer) {
                if (((Integer) args[i + 1]) == GO_TO_SLEEP_REASON_POWER_BUTTON) {
                    return true;
                }
            }
        }
        return false;
    }

    private void handlePowerKeyEvent(Object pwm, KeyEvent event, int policyFlags) {
        if (event == null) return;
        if ((policyFlags & POLICY_FLAG_INJECTED) != 0) return;

        int keyCode = event.getKeyCode();
        int action = event.getAction();

        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            synchronized (POWER_KEY_LOCK) {
                if (action == KeyEvent.ACTION_DOWN) {
                    sVolumeKeyDown = true;
                    sPowerPressSeq++;
                    cancelPendingAssistLocked();
                } else if (action == KeyEvent.ACTION_UP) {
                    sVolumeKeyDown = false;
                }
            }
            return;
        }

        if (keyCode != KeyEvent.KEYCODE_POWER) return;

        long eventTime = event.getEventTime();
        synchronized (POWER_KEY_LOCK) {
            if (eventTime == sLastPowerEventTime && action == sLastPowerEventAction) {
                return;
            }
            sLastPowerEventTime = eventTime;
            sLastPowerEventAction = action;
        }

        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() > 0) return;

            Context ctx = resolveSystemContext(pwm);
            boolean interactive = isDeviceInteractive(ctx, policyFlags);
            boolean ringing = isPhoneRinging(ctx);

            synchronized (POWER_KEY_LOCK) {
                sSuppressPowerSleepUntilMs = 0L;
                sPowerDownActive = true;
                sAssistTriggeredThisPress = false;
                sPowerPressSeq++;
                cancelPendingAssistLocked();

                if (interactive && !sVolumeKeyDown && !ringing) {
                    final long seq = sPowerPressSeq;
                    final Object pwmRef = pwm;
                    Runnable task = () -> {
                        synchronized (POWER_KEY_LOCK) {
                            if (!sPowerDownActive || sVolumeKeyDown || seq != sPowerPressSeq) {
                                return;
                            }
                            sAssistTriggeredThisPress = true;
                            sSuppressPowerSleepUntilMs = SystemClock.uptimeMillis() + 1500L;
                        }
                        safeRun("PowerKey.LaunchVISTrigger", () -> launchVisTrigger(pwmRef));
                    };
                    sPendingAssistTask = task;
                    getMainHandler().postDelayed(task, POWER_ASSIST_HOLD_MS);
                }
            }
        } else if (action == KeyEvent.ACTION_UP) {
            boolean shouldSuppress = false;
            synchronized (POWER_KEY_LOCK) {
                sPowerDownActive = false;
                sPowerPressSeq++;
                cancelPendingAssistLocked();
                if (sAssistTriggeredThisPress) {
                    sAssistTriggeredThisPress = false;
                    sSuppressPowerSleepUntilMs = SystemClock.uptimeMillis() + 750L;
                    shouldSuppress = true;
                }
            }
            if (shouldSuppress) {
                XposedBridge.log(TAG + "Power 0.5s UP: suppressing sleep for 750ms");
            }
        }
    }

    private void cancelPendingAssistLocked() {
        if (sPendingAssistTask != null && sMainHandler != null) {
            sMainHandler.removeCallbacks(sPendingAssistTask);
        }
        sPendingAssistTask = null;
    }

    private Handler getMainHandler() {
        if (sMainHandler == null) {
            sMainHandler = new Handler(Looper.getMainLooper());
        }
        return sMainHandler;
    }

    private Context resolveSystemContext(Object pwm) {
        if (pwm != null) {
            try {
                Object ctx = XposedHelpers.getObjectField(pwm, "mContext");
                if (ctx instanceof Context) return (Context) ctx;
            } catch (Throwable ignored) {
            }
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object current = XposedHelpers.callStaticMethod(at, "currentActivityThread");
            if (current != null) {
                Object sysCtx = XposedHelpers.callMethod(current, "getSystemContext");
                if (sysCtx instanceof Context) return (Context) sysCtx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private boolean isDeviceInteractive(Context ctx, int policyFlags) {
        if (ctx != null) {
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) return pm.isInteractive();
            } catch (Throwable ignored) {
            }
        }
        return (policyFlags & POLICY_FLAG_INTERACTIVE) != 0;
    }

    private boolean isPhoneRinging(Context ctx) {
        if (ctx == null) return false;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.getMode() == AudioManager.MODE_RINGTONE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void performTriggerHaptic(Context ctx) {
        if (ctx == null) return;
        safeRun("PowerKey.Haptic", () -> {
            Vibrator vibrator = null;
            VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) {
                vibrator = vm.getDefaultVibrator();
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK));
            }
        });
    }

    private void launchVisTrigger(Object pwm) {
        Context ctx = resolveSystemContext(pwm);
        if (ctx == null) {
            XposedBridge.log(TAG + "launchVisTrigger aborted: null Context");
            return;
        }
        if (!isDeviceInteractive(ctx, POLICY_FLAG_INTERACTIVE)) {
            return;
        }

        performTriggerHaptic(ctx);

        Intent intent = buildVisTriggerIntent(ctx);
        if (intent == null) {
            XposedBridge.log(TAG + "launchVisTrigger aborted: unable to build intent");
            return;
        }

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);

        long token = Binder.clearCallingIdentity();
        try {
            UserHandle currentUser = (UserHandle) XposedHelpers.getStaticObjectField(UserHandle.class, "CURRENT");
            XposedHelpers.callMethod(ctx, "startActivityAsUser", intent, currentUser);
            sLastVisTriggerSeenMs = SystemClock.uptimeMillis();
            XposedBridge.log(TAG + "Power 0.5s launched VISTrigger: " + intent);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "startActivityAsUser failed, using fallback: " + t);
            ctx.startActivity(intent);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private Intent buildVisTriggerIntent(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        if (pm != null) {
            try {
                Intent launch = pm.getLaunchIntentForPackage(VISTRIGGER_PKG);
                if (launch != null) {
                    return launch;
                }
            } catch (Throwable ignored) {
            }

            try {
                PackageInfo pi = pm.getPackageInfo(VISTRIGGER_PKG, PackageManager.GET_ACTIVITIES);
                if (pi != null && pi.activities != null && pi.activities.length > 0) {
                    ActivityInfo chosen = null;
                    for (ActivityInfo ai : pi.activities) {
                        if (ai != null && ai.exported) {
                            chosen = ai;
                            break;
                        }
                    }
                    if (chosen == null) chosen = pi.activities[0];
                    if (chosen != null) {
                        Intent explicit = new Intent(Intent.ACTION_MAIN);
                        explicit.setComponent(new ComponentName(VISTRIGGER_PKG, chosen.name));
                        return explicit;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        XposedBridge.log(TAG + "Package " + VISTRIGGER_PKG + " not found, fallback to ACTION_VOICE_COMMAND");
        return new Intent(Intent.ACTION_VOICE_COMMAND);
    }

    // ==================== 6. 定向关闭 Gemini 浮层与 InstallerX 退出动画 ====================

    private void hookShellTransitionNoExitAnim(ClassLoader cl) {
        Class<?> transitionsCls = XposedHelpers.findClassIfExists(
                "com.android.wm.shell.transition.Transitions", cl);
        if (transitionsCls == null) {
            XposedBridge.log(TAG + "ShellTransition class not found in SystemUI");
            return;
        }

        int hookedDispatch = XposedBridge.hookAllMethods(transitionsCls, "dispatchTransition", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("ShellTransition.Dispatch", () -> maybeSkipShellTransition(param));
            }
        }).size();

        XposedBridge.log(TAG + "ShellTransition hook installed (dispatchTransition=" + hookedDispatch + ")");
    }

    private void maybeSkipShellTransition(XC_MethodHook.MethodHookParam param) {
        if (param.args == null || param.args.length < 5) return;

        Object info = null;
        Object startT = null;
        Object finishT = null;
        Object finishCB = null;

        for (Object arg : param.args) {
            if (arg == null) continue;
            String cn = arg.getClass().getName();
            if (info == null && "android.window.TransitionInfo".equals(cn)) {
                info = arg;
            } else if ("android.view.SurfaceControl$Transaction".equals(cn)) {
                if (startT == null) {
                    startT = arg;
                } else if (finishT == null) {
                    finishT = arg;
                }
            } else if (finishCB == null && findOnTransitionFinishedMethod(arg) != null) {
                finishCB = arg;
            }
        }

        if (info == null || startT == null || finishCB == null) return;

        int type = (Integer) XposedHelpers.callMethod(info, "getType");
        Object changesObj = XposedHelpers.callMethod(info, "getChanges");
        if (!(changesObj instanceof List)) return;
        List<?> changes = (List<?>) changesObj;
        if (changes.isEmpty()) return;

        boolean hasClosingChange = false;
        boolean allClosingAreTargets = true;
        boolean hasOpeningChange = false;
        boolean allOpeningAreMictsTargets = true;
        boolean hasSilentTriggerAnyMode = false;
        boolean hasRelevantAppForLog = false;
        StringBuilder logSummary = new StringBuilder();

        for (Object change : changes) {
            if (change == null) continue;
            int mode = (Integer) XposedHelpers.callMethod(change, "getMode");
            int flags = (Integer) XposedHelpers.callMethod(change, "getFlags");
            if ((flags & CHANGE_FLAG_IS_WALLPAPER) != 0) continue;

            String infoStr = extractChangeDescriptor(change);
            String lower = infoStr.toLowerCase(Locale.ROOT);
            boolean isTranslucent = (flags & CHANGE_FLAG_TRANSLUCENT) != 0;

            if (lower.contains(VISTRIGGER_PKG)) {
                sLastVisTriggerSeenMs = SystemClock.uptimeMillis();
                hasSilentTriggerAnyMode = true;
            }

            if (isMictsTrigger(lower)) {
                sLastMictsSeenMs = SystemClock.uptimeMillis();
                hasSilentTriggerAnyMode = true;
            }

            if (lower.contains(VISTRIGGER_PKG)
                    || lower.contains(MICTS_PKG)
                    || lower.contains("com.rosan.installer.x")
                    || lower.contains("googlequicksearchbox")
                    || lower.contains("apps.bard")) {
                hasRelevantAppForLog = true;
            }

            if (logSummary.length() > 0) logSummary.append(" | ");
            logSummary.append("m=").append(mode)
                    .append(" f=0x").append(Integer.toHexString(flags))
                    .append(" ").append(infoStr);

            boolean isOpeningMode = (mode == TRANSIT_OPEN_CONST || mode == TRANSIT_TO_FRONT_CONST);
            if (isOpeningMode) {
                hasOpeningChange = true;
                if (!isTargetMictsOpenTransition(lower)) {
                    allOpeningAreMictsTargets = false;
                }
            }

            boolean isClosingMode = (mode == TRANSIT_CLOSE_CONST || mode == TRANSIT_TO_BACK_CONST);
            if (isClosingMode) {
                hasClosingChange = true;
                if (!isTargetExitTransition(lower, isTranslucent)) {
                    allClosingAreTargets = false;
                }
            }
        }

        boolean isOpenType = (type == TRANSIT_OPEN_CONST || type == TRANSIT_TO_FRONT_CONST);
        boolean isCloseType = (type == TRANSIT_CLOSE_CONST || type == TRANSIT_TO_BACK_CONST);
        boolean shouldSkip = (hasSilentTriggerAnyMode && (isOpenType || isCloseType))
                || (isOpenType && hasOpeningChange && allOpeningAreMictsTargets)
                || (isCloseType && hasClosingChange && allClosingAreTargets);

        if (hasRelevantAppForLog) {
            XposedBridge.log(TAG + "ShellTransition type=" + type
                    + " skip=" + shouldSkip + " changes=[" + logSummary + "]");
        }

        if (!shouldSkip) return;

        Object fallbackHandler = getFallbackTransitionHandler(param.thisObject);
        Method finishMethod = findOnTransitionFinishedMethod(finishCB);
        if (fallbackHandler == null || finishMethod == null) {
            XposedBridge.log(TAG + "ShellTransition skip aborted: handler or finishCB missing");
            return;
        }

        // 标记无动画并立即应用 startT，随后在当前 Shell 线程下一帧回调 finishCB 应用 finishT
        for (Object change : changes) {
            if (change == null) continue;
            try {
                int curFlags = (Integer) XposedHelpers.callMethod(change, "getFlags");
                XposedHelpers.callMethod(change, "setFlags", curFlags | CHANGE_FLAG_NO_ANIMATION);
            } catch (Throwable ignored) {
            }
        }

        XposedHelpers.callMethod(startT, "apply");

        final Object cbRef = finishCB;
        final Method methodRef = finishMethod;
        Runnable finishTask = () -> {
            try {
                methodRef.setAccessible(true);
                int pCount = methodRef.getParameterTypes().length;
                if (pCount == 1) {
                    methodRef.invoke(cbRef, new Object[]{null});
                } else if (pCount == 2) {
                    methodRef.invoke(cbRef, new Object[]{null, null});
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + "ShellTransition.InstantFinish error: " + t);
            }
        };

        Looper myLooper = Looper.myLooper();
        if (myLooper != null) {
            new Handler(myLooper).post(finishTask);
        } else {
            Object exec = null;
            try {
                exec = XposedHelpers.getObjectField(param.thisObject, "mMainExecutor");
            } catch (Throwable ignored) {
            }
            if (exec instanceof Executor) {
                ((Executor) exec).execute(finishTask);
            } else {
                finishTask.run();
            }
        }

        param.setResult(fallbackHandler);
    }

    private Object getFallbackTransitionHandler(Object transitionsObj) {
        if (transitionsObj == null) return null;
        try {
            Object handlers = XposedHelpers.getObjectField(transitionsObj, "mHandlers");
            if (handlers instanceof List && !((List<?>) handlers).isEmpty()) {
                return ((List<?>) handlers).get(0);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Method findOnTransitionFinishedMethod(Object obj) {
        if (obj == null) return null;
        for (Method m : obj.getClass().getMethods()) {
            if ("onTransitionFinished".equals(m.getName())) {
                int count = m.getParameterTypes().length;
                if (count == 1 || count == 2) {
                    return m;
                }
            }
        }
        for (Method m : obj.getClass().getDeclaredMethods()) {
            if ("onTransitionFinished".equals(m.getName())) {
                int count = m.getParameterTypes().length;
                if (count == 1 || count == 2) {
                    return m;
                }
            }
        }
        return null;
    }

    private String extractChangeDescriptor(Object change) {
        StringBuilder sb = new StringBuilder();
        try {
            Object taskInfo = XposedHelpers.callMethod(change, "getTaskInfo");
            if (taskInfo != null) {
                appendComponentField(taskInfo, "topActivity", sb);
                appendComponentField(taskInfo, "baseActivity", sb);
                appendComponentField(taskInfo, "realActivity", sb);
                appendComponentField(taskInfo, "origActivity", sb);
            }
        } catch (Throwable ignored) {
        }
        try {
            Object actComp = XposedHelpers.callMethod(change, "getActivityComponent");
            if (actComp instanceof ComponentName) {
                sb.append(" act=").append(((ComponentName) actComp).flattenToShortString());
            }
        } catch (Throwable ignored) {
        }
        try {
            Object leash = XposedHelpers.callMethod(change, "getLeash");
            if (leash != null) {
                sb.append(" leash=").append(leash.toString());
            }
        } catch (Throwable ignored) {
        }
        return sb.toString().trim();
    }

    private void appendComponentField(Object obj, String fieldName, StringBuilder sb) {
        try {
            Object val = XposedHelpers.getObjectField(obj, fieldName);
            if (val instanceof ComponentName) {
                String flat = ((ComponentName) val).flattenToShortString();
                if (sb.indexOf(flat) < 0) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(flat);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean isMictsTrigger(String lowerDescriptor) {
        if (lowerDescriptor == null || lowerDescriptor.isEmpty()) return false;
        return lowerDescriptor.contains(MICTS_PKG) && !lowerDescriptor.contains("setting");
    }

    private boolean isTargetMictsOpenTransition(String lowerDescriptor) {
        if (lowerDescriptor == null || lowerDescriptor.isEmpty()) return false;

        if (isMictsTrigger(lowerDescriptor) || lowerDescriptor.contains(VISTRIGGER_PKG)) {
            return true;
        }

        boolean isGoogleApp = lowerDescriptor.contains("com.google.android.googlequicksearchbox");
        boolean isBardApp = lowerDescriptor.contains("com.google.android.apps.bard");
        if (isGoogleApp || isBardApp) {
            if (lowerDescriptor.contains("omnient")) {
                return true;
            }
            long now = SystemClock.uptimeMillis();
            if (sLastMictsSeenMs > 0L && (now - sLastMictsSeenMs) <= 3000L) {
                return true;
            }
        }

        return false;
    }

    private boolean isTargetExitTransition(String lowerDescriptor, boolean isTranslucent) {
        if (lowerDescriptor == null || lowerDescriptor.isEmpty()) return false;

        // 1. VISTrigger / MiCTS 触发页自身始终静默无动画
        if (lowerDescriptor.contains(VISTRIGGER_PKG) || isMictsTrigger(lowerDescriptor)) {
            return true;
        }

        // 2. InstallerX / InstallerX-Revived 退出时关闭动画
        if (lowerDescriptor.contains("com.rosan.installer.x")) {
            return true;
        }

        // 3. Gemini / 圈定即搜浮层（仅匹配透明浮层 / 助理界面 / 近期经 VISTrigger 或 MiCTS 唤醒，不影响常规 Google App）
        boolean isGoogleApp = lowerDescriptor.contains("com.google.android.googlequicksearchbox");
        boolean isBardApp = lowerDescriptor.contains("com.google.android.apps.bard");
        if (isGoogleApp || isBardApp) {
            if (isTranslucent) return true;
            if (lowerDescriptor.contains("robin")
                    || lowerDescriptor.contains("assist")
                    || lowerDescriptor.contains("voice")
                    || lowerDescriptor.contains("overlay")
                    || lowerDescriptor.contains("omnient")
                    || lowerDescriptor.contains("nga")
                    || lowerDescriptor.contains("opa")
                    || lowerDescriptor.contains("modal")
                    || lowerDescriptor.contains("dialog")
                    || lowerDescriptor.contains("deeplink")) {
                return true;
            }
            long now = SystemClock.uptimeMillis();
            if ((sLastVisTriggerSeenMs > 0L && (now - sLastVisTriggerSeenMs) <= 180000L)
                    || (sLastMictsSeenMs > 0L && (now - sLastMictsSeenMs) <= 180000L)) {
                return true;
            }
        }

        return false;
    }

    // 兜底：若 OriginOS 4 某条路径走传统 AppTransition，同样仅对上述目标关闭退出动画
    private void hookLegacyAppTransitionNoExitAnim(ClassLoader cl) {
        Class<?> appTransitionCls = XposedHelpers.findClassIfExists(
                "com.android.server.wm.AppTransition", cl);
        if (appTransitionCls == null) return;

        XposedBridge.hookAllMethods(appTransitionCls, "loadAnimation", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                safeRun("AppTransition.LoadAnim", () -> {
                    if (param.args == null || param.args.length < 3) return;
                    StringBuilder desc = new StringBuilder();
                    boolean isExitOrClose = (param.args[2] instanceof Boolean) && !((Boolean) param.args[2]);
                    boolean isTranslucent = false;

                    for (Object arg : param.args) {
                        if (arg == null) continue;
                        if (arg instanceof WindowManager.LayoutParams) {
                            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                            if (lp.packageName != null) desc.append(' ').append(lp.packageName);
                            if (lp.getTitle() != null) desc.append(' ').append(lp.getTitle());
                            if (lp.format == android.graphics.PixelFormat.TRANSLUCENT
                                    || lp.format == android.graphics.PixelFormat.TRANSPARENT) {
                                isTranslucent = true;
                            }
                        } else {
                            String cn = arg.getClass().getName();
                            if (cn.contains("ActivityRecord") || cn.contains("Task") || cn.contains("WindowState")) {
                                desc.append(' ').append(arg.toString());
                            }
                        }
                    }

                    String lower = desc.toString().toLowerCase(Locale.ROOT);
                    if (lower.contains(VISTRIGGER_PKG)) {
                        sLastVisTriggerSeenMs = SystemClock.uptimeMillis();
                        param.setResult(null);
                        return;
                    }
                    if (isMictsTrigger(lower)) {
                        sLastMictsSeenMs = SystemClock.uptimeMillis();
                        param.setResult(null);
                        return;
                    }
                    if (!isExitOrClose && isTargetMictsOpenTransition(lower)) {
                        XposedBridge.log(TAG + "Suppressed legacy AppTransition MiCTS open anim: " + desc);
                        param.setResult(null);
                        return;
                    }
                    if (isExitOrClose && isTargetExitTransition(lower, isTranslucent)) {
                        XposedBridge.log(TAG + "Suppressed legacy AppTransition exit anim: " + desc);
                        param.setResult(null);
                    }
                });
            }
        });
    }

    // ==================== 通用工具 ====================

    private void dumpViewTree(View v, int depth) {
        if (v == null || depth > 8) return;
        String res = getResEntryName(v);
        String txt = extractViewText(v);
        if (!res.isEmpty() || !txt.isEmpty() || depth <= 2) {
            XposedBridge.log(TAG + "  d=" + depth + " " + v.getClass().getSimpleName()
                    + " id=" + res + " vis=" + v.getVisibility() + " txt=" + txt);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                dumpViewTree(vg.getChildAt(i), depth + 1);
            }
        }
    }

    private String extractViewText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null) sb.append(t).append(' ');
        }
        CharSequence desc = v.getContentDescription();
        if (desc != null) sb.append(desc);
        return sb.toString().trim().toLowerCase(Locale.ROOT);
    }

    private String getResEntryName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "";
        try {
            Resources res = v.getResources();
            if (res == null) return "";
            return res.getResourceEntryName(id).toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void safeRun(String label, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            XposedBridge.log(TAG + label + " error: " + t);
        }
    }
}
