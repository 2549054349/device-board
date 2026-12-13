package com.handmade.devinfo;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Size;
import android.view.Display;
import android.view.WindowManager;
import android.webkit.WebSettings;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 纯手工采集设备信息，只用系统公开 API。
 * 除了「序列号」这一项（Android 10 起系统只给系统应用/特权进程），
 * 其余全部是普通应用权限就能读的，不需要 adb，也不需要 Shizuku。
 */
public class InfoCollector {

    public static class Item {
        public final String label;
        public final String value;

        Item(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    public static class Section {
        public final String title;
        public final List<Item> items = new ArrayList<>();

        Section(String title) {
            this.title = title;
        }

        Section add(String label, String value) {
            items.add(new Item(label, value == null || value.trim().isEmpty() ? "—" : value));
            return this;
        }
    }

    public static List<Section> collect(Context ctx) {
        List<Section> out = new ArrayList<>();
        try {
            collectInner(ctx, out);
        } catch (Throwable fatal) {
            // 兜底：出问题也只是少几行信息，绝不能让整个应用崩掉
            Section err = new Section("读取异常");
            err.add("异常类型", fatal.getClass().getName());
            err.add("信息", String.valueOf(fatal.getMessage()));
            err.add("说明", "已采集到的部分照常显示，未采集的被跳过");
            out.add(err);
        }
        return out;
    }

    private static void collectInner(Context ctx, List<Section> out) {
        PackageManager pm = ctx.getPackageManager();
        String me = ctx.getPackageName();

        // ---------- 1 设备 ----------
        Section dev = new Section("设备身份");
        try {
        dev.add("厂商", Build.MANUFACTURER);
        dev.add("品牌", Build.BRAND);
        dev.add("型号", Build.MODEL);
        dev.add("设备代号", Build.DEVICE);
        dev.add("产品名", Build.PRODUCT);
        dev.add("主板", Build.BOARD);
        dev.add("硬件平台", Build.HARDWARE);
        dev.add("构建指纹", Build.FINGERPRINT);
        dev.add("序列号", serial(ctx));
        dev.add("Android ID", androidId(ctx));
        dev.add("是否模拟器", isEmulator() ? "是" : "不是");
        dev.add("Root 痕迹", rootHint());
        dev.add("系统分区标识", Build.TAGS == null ? "—" : Build.TAGS);
        out.add(dev);
        } catch (Throwable t) {
            addErr(out, "设备身份", t);
        }

        // ---------- 2 系统 ----------
        Section sys = new Section("系统版本");
        try {
        sys.add("Android 版本", Build.VERSION.RELEASE);
        sys.add("API 级别", String.valueOf(Build.VERSION.SDK_INT));
        sys.add("版本代号", Build.VERSION.CODENAME);
        sys.add("安全补丁", Build.VERSION.SECURITY_PATCH);
        sys.add("构建号", Build.ID);
        sys.add("构建类型", Build.TYPE);
        sys.add("构建时间", Build.TIME > 0
                ? new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(Build.TIME)) : "—");
        sys.add("内核版本", System.getProperty("os.version"));
        sys.add("系统语言", Locale.getDefault().toString());
        sys.add("语言列表", languageList(ctx));
        sys.add("时区", TimeZone.getDefault().getID());
        sys.add("开机时长", duration(SystemClock.elapsedRealtime()));
        sys.add("当前时间", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()));
        out.add(sys);
        } catch (Throwable t) {
            addErr(out, "系统版本", t);
        }

        // ---------- 3 处理器 ----------
        Section cpu = new Section("处理器 CPU");
        try {
        cpu.add("核心数", String.valueOf(Runtime.getRuntime().availableProcessors()));
        cpu.add("架构 ABI", join(Build.SUPPORTED_ABIS));
        cpu.add("64 位支持", Build.SUPPORTED_64_BIT_ABIS.length > 0 ? "支持" : "不支持");
        cpu.add("32 位支持", Build.SUPPORTED_32_BIT_ABIS.length > 0 ? "支持" : "不支持");
        cpu.add("当前频率", cpuFreqCurrent());
        cpu.add("频率范围", cpuFreqRange());
        cpu.add("GPU 型号", gpuRenderer());
        out.add(cpu);
        } catch (Throwable t) {
            addErr(out, "处理器 CPU", t);
        }

        // ---------- 4 内存 ----------
        Section mem = new Section("内存 RAM");
        try {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            mem.add("总内存", gb(mi.totalMem));
            mem.add("可用内存", gb(mi.availMem));
            mem.add("已用比例", String.format(Locale.US, "%.0f%%",
                    (mi.totalMem - mi.availMem) * 100.0 / Math.max(1, mi.totalMem)));
            mem.add("低内存阈值", gb(mi.threshold));
            mem.add("当前低内存", mi.lowMemory ? "是（系统在杀后台）" : "否");
        }
        String[] mi = meminfo();
        if (mi != null) {
            mem.add("交换分区", mi[0]);
            mem.add("缓存/可回收", mi[1]);
            mem.add("内核占用", mi[2]);
        }
        out.add(mem);
        } catch (Throwable t) {
            addErr(out, "内存 RAM", t);
        }

        // ---------- 5 存储 ----------
        Section store = new Section("存储空间");
        try {
        StatFs data = new StatFs(Environment.getDataDirectory().getPath());
        long total = data.getTotalBytes();
        long free = data.getAvailableBytes();
        store.add("内部数据分区", gb(total) + "，可用 " + gb(free));
        store.add("已用", gb(total - free) + "（"
                + String.format(Locale.US, "%.0f%%", (total - free) * 100.0 / Math.max(1, total)) + "）");
        StatFs cache = new StatFs(ctx.getCacheDir().getPath());
        store.add("缓存分区", gb(cache.getTotalBytes()) + "，可用 " + gb(cache.getAvailableBytes()));
        File ext = Environment.getExternalStorageDirectory();
        store.add("外部存储路径", ext == null ? "—" : ext.getAbsolutePath());
        store.add("外部存储可读写", Environment.getExternalStorageState());
        store.add("是否模拟存储", Environment.isExternalStorageEmulated() ? "是" : "否");
        store.add("主要挂载点", mounts());
        out.add(store);
        } catch (Throwable t) {
            addErr(out, "存储空间", t);
        }

        // ---------- 6 屏幕 ----------
        Section scr = new Section("屏幕显示");
        try {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        scr.add("分辨率", dm.widthPixels + " × " + dm.heightPixels + " px");
        scr.add("密度", dm.densityDpi + " dpi（×" + String.format(Locale.US, "%.2f", dm.density) + "）");
        scr.add("逻辑尺寸", Math.round(dm.widthPixels / dm.density) + " × "
                + Math.round(dm.heightPixels / dm.density) + " dp");
        scr.add("对角线", inch(dm));
        scr.add("字体缩放", String.format(Locale.US, "%.2f", ctx.getResources().getConfiguration().fontScale));
        if (wm != null) {
            Display d = wm.getDefaultDisplay();
            Display.Mode mode = d.getMode();
            scr.add("刷新率", String.format(Locale.US, "%.1f Hz", d.getRefreshRate()));
            if (mode != null) {
                scr.add("物理分辨率", mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight() + " px");
            }
            Display.Mode[] modes = d.getSupportedModes();
            if (modes != null && modes.length > 1) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(6, modes.length); i++) {
                    if (i > 0) sb.append(" / ");
                    sb.append(modes[i].getRefreshRate()).append("Hz");
                }
                scr.add("支持模式", sb.toString());
            }
            if (Build.VERSION.SDK_INT >= 24) {
                try {
                    scr.add("HDR", d.getHdrCapabilities() == null ? "不支持"
                            : "最大亮度 " + Math.round(d.getHdrCapabilities().getDesiredMaxLuminance()) + " nits");
                } catch (Exception ignored) {
                }
            }
        }
        int bright = -1;
        int timeout = -1;
        try {
            bright = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            timeout = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, -1);
        } catch (Exception ignored) {
        }
        scr.add("当前亮度", bright < 0 ? "—" : bright + " / 255");
        scr.add("自动熄屏", timeout < 0 ? "—" : (timeout / 1000) + " 秒");
        out.add(scr);
        } catch (Throwable t) {
            addErr(out, "屏幕显示", t);
        }

        // ---------- 7 电池 ----------
        Section bat = new Section("电池电源");
        try {
        // Android 14 起动态注册必须显式声明导出标志，否则有 SecurityException 风险
        Intent bs;
        if (Build.VERSION.SDK_INT >= 33) {
            bs = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            bs = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        }
        if (bs != null) {
            int level = bs.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bs.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            bat.add("电量", scale > 0 ? (level * 100 / scale) + "%" : "—");
            bat.add("状态", batteryStatus(bs.getIntExtra(BatteryManager.EXTRA_STATUS, -1)));
            bat.add("供电方式", plugType(bs.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)));
            bat.add("健康度", batteryHealth(bs.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)));
            bat.add("温度", String.format(Locale.US, "%.1f ℃",
                    bs.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0));
            bat.add("电压", bs.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) + " mV");
            bat.add("电池技术", bs.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY));
        }
        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            bat.add("剩余电荷", tryInt(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 1000, "mAh"));
            bat.add("瞬时电流", tryInt(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, 1000, "mA"));
            bat.add("循环次数", batteryCycle(bm));
        }
        out.add(bat);
        } catch (Throwable t) {
            addErr(out, "电池电源", t);
        }

        // ---------- 8 网络 ----------
        Section net = new Section("网络连接");
        try {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            Network active = cm.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
            if (caps == null) {
                net.add("连接状态", "未连接");
            } else {
                net.add("连接状态", "已连接");
                net.add("连接类型", netType(caps));
                net.add("下行带宽", caps.getLinkDownstreamBandwidthKbps() / 1000 + " Mbps（估算）");
                net.add("上行带宽", caps.getLinkUpstreamBandwidthKbps() / 1000 + " Mbps（估算）");
                net.add("计费网络", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? "否" : "是");
                net.add("VPN", caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "是" : "否");
                LinkProperties lp = cm.getLinkProperties(active);
                if (lp != null) {
                    net.add("DNS", lp.getDnsServers().isEmpty() ? "—" : lp.getDnsServers().toString());
                    net.add("接口名", lp.getInterfaceName());
                }
            }
            @SuppressWarnings("deprecation")
            NetworkInfo ni = cm.getActiveNetworkInfo();
            if (ni != null) net.add("详细类型", ni.getTypeName() + " / " + ni.getSubtypeName());
        }
        net.add("IP 地址", ipAddresses(ctx));
        net.add("Wi-Fi 名称", wifiSsid(ctx));
        try {
            WifiManager wifi = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                net.add("Wi-Fi 开关", wifi.isWifiEnabled() ? "已开启" : "已关闭");
            }
        } catch (Throwable t) {
            net.add("Wi-Fi 开关", "读不到（" + t.getClass().getSimpleName() + "）");
        }
        out.add(net);
        } catch (Throwable t) {
            addErr(out, "网络连接", t);
        }

        // ---------- 9 硬件外设 ----------
        Section hw = new Section("硬件外设");
        try {
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            List<Sensor> sensors = sm.getSensorList(Sensor.TYPE_ALL);
            hw.add("传感器数量", String.valueOf(sensors.size()));
            hw.add("传感器清单", sensorList(sensors));
        }
        CameraManager cam = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (cam != null) {
            hw.add("摄像头", cameraInfo(cam));
        }
        hw.add("NFC", hasFeature(pm, PackageManager.FEATURE_NFC) ? "支持" : "不支持");
        hw.add("蓝牙", hasFeature(pm, PackageManager.FEATURE_BLUETOOTH) ? "支持" : "不支持");
        hw.add("定位 GPS", hasFeature(pm, PackageManager.FEATURE_LOCATION_GPS) ? "支持" : "不支持");
        hw.add("指纹", hasFeature(pm, PackageManager.FEATURE_FINGERPRINT) ? "支持" : "不支持（或无此功能）");
        android.os.Vibrator vib = (android.os.Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        hw.add("振动马达", vib != null && vib.hasVibrator() ? "支持" : "不支持");
        hw.add("USB OTG", hasFeature(pm, PackageManager.FEATURE_USB_HOST) ? "支持" : "不支持");
        hw.add("红外发射", hasFeature(pm, PackageManager.FEATURE_CONSUMER_IR) ? "支持" : "不支持");
        out.add(hw);
        } catch (Throwable t) {
            addErr(out, "硬件外设", t);
        }

        // ---------- 10 应用环境 ----------
        Section app = new Section("应用环境");
        try {
        try {
            PackageInfo pi = pm.getPackageInfo(me, 0);
            ApplicationInfo ai = pi.applicationInfo;
            app.add("本应用包名", me);
            app.add("版本", pi.versionName + "（" + pi.versionCode + "）");
            app.add("目标 SDK", String.valueOf(ai.targetSdkVersion));
            app.add("安装来源", pm.getInstallerPackageName(me));
            app.add("是否可调试", (ai.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0 ? "是" : "否");
            app.add("签名摘要", signature(pm, me));
        } catch (Exception e) {
            app.add("本应用", "读取失败");
        }
        app.add("进程 UID", String.valueOf(android.os.Process.myUid()));
        app.add("开发者选项", globalInt(ctx, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) == 1 ? "已开启" : "未开启");
        app.add("USB 调试", globalInt(ctx, Settings.Global.ADB_ENABLED) == 1 ? "已开启" : "未开启");
        app.add("可见应用数", String.valueOf(pm.getInstalledApplications(0).size()));
        app.add("WebView", webViewVersion(ctx));
        out.add(app);
        } catch (Throwable t) {
            addErr(out, "应用环境", t);
        }

        // ---------- 11 关于权限 ----------
        Section priv = new Section("关于权限（重点）");
        try {
        priv.add("Shizuku 是否安装", isInstalled(pm, "moe.shizuku.privileged.api") ? "已安装" : "未安装");
        priv.add("Shizuku 连接状态", shizukuState());
        priv.add("为什么需要它", "只为「序列号」这一项：Android 10 起系统只给特权进程");
        priv.add("其余项目", "全部是普通应用权限就能读的，不依赖 Shizuku，也不依赖 adb");
        priv.add("没授权时", "除序列号显示「系统屏蔽」，其它信息照常");
        out.add(priv);
        } catch (Throwable t) {
            addErr(out, "关于权限（重点）", t);
        }
    }

    private static void addErr(List<Section> out, String title, Throwable t) {
        Section e = new Section(title + "（读取失败）");
        e.add("异常", t.getClass().getSimpleName() + "：" + t.getMessage());
        out.add(e);
    }

    // ---------------- 各项采集 ----------------

    private static String serial(Context ctx) {
        try {
            String s = Build.getSerial();
            if (s != null && !s.isEmpty() && !"unknown".equalsIgnoreCase(s)) return s;
        } catch (Throwable ignored) {
        }
        String viaShizuku = shizukuProp("ro.serialno");
        if (viaShizuku != null) return viaShizuku + "（Shizuku 读取）";
        return "系统屏蔽（普通应用读不到；用 Shizuku 授权后可读）";
    }

    /** 借 Shizuku 的特权上下文读系统属性，普通应用读 ro.serialno 一律是空的 */
    private static String shizukuProp(String key) {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) return null;
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return null;
            String v = rikka.shizuku.ShizukuSystemProperties.get(key);
            if (v == null) return null;
            v = v.trim();
            return v.isEmpty() ? null : v;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String shizukuState() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) return "未连接（Shizuku 没在运行，或没装）";
            int perm = rikka.shizuku.Shizuku.checkSelfPermission();
            if (perm != android.content.pm.PackageManager.PERMISSION_GRANTED) return "服务在运行，但本应用还没授权";
            return "已连接且已授权（版本 " + rikka.shizuku.Shizuku.getVersion() + "）";
        } catch (Throwable t) {
            return "未连接（" + t.getClass().getSimpleName() + "）";
        }
    }

    private static String androidId(Context ctx) {
        try {
            String id = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            return id == null || id.isEmpty() ? "—" : id;
        } catch (Exception e) {
            return "—";
        }
    }

    private static boolean isEmulator() {
        String f = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        String m = Build.MODEL == null ? "" : Build.MODEL.toLowerCase(Locale.ROOT);
        return f.startsWith("generic") || f.contains("emulator") || m.contains("sdk")
                || m.contains("emulator") || m.contains("android sdk built for");
    }

    private static String rootHint() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/magisk/.core"};
        for (String p : paths) {
            if (new File(p).exists()) return "发现 " + p;
        }
        String tags = Build.TAGS == null ? "" : Build.TAGS;
        if (tags.contains("test-keys")) return "系统为 test-keys 构建";
        return "未发现";
    }

    private static String languageList(Context ctx) {
        if (Build.VERSION.SDK_INT >= 24) {
            StringBuilder sb = new StringBuilder();
            android.os.LocaleList list = ctx.getResources().getConfiguration().getLocales();
            for (int i = 0; i < list.size(); i++) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(list.get(i).toString());
            }
            return sb.toString();
        }
        return Locale.getDefault().toString();
    }

    private static String cpuFreqCurrent() {
        StringBuilder sb = new StringBuilder();
        int cores = 0;
        for (int i = 0; i < 16; i++) {
            String cur = readFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
            if (cur == null) break;
            cores++;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(khzToGhz(cur));
        }
        return cores == 0 ? "读不到（系统限制）" : sb.toString();
    }

    private static String cpuFreqRange() {
        String min = readFile("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_min_freq");
        String max = readFile("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");
        if (min == null || max == null) return "读不到（系统限制）";
        return khzToGhz(min) + " ~ " + khzToGhz(max);
    }

    private static String khzToGhz(String khz) {
        try {
            long v = Long.parseLong(khz.trim());
            return String.format(Locale.US, "%.2fGHz", v / 1000000.0);
        } catch (Exception e) {
            return "—";
        }
    }

    /** 用 EGL 起一个 1×1 的离屏画布，问驱动要 GPU 名字 */
    private static String gpuRenderer() {
        android.opengl.EGLDisplay dpy = null;
        android.opengl.EGLContext ctx = null;
        android.opengl.EGLSurface surf = null;
        try {
            dpy = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
            if (dpy == null || dpy == android.opengl.EGL14.EGL_NO_DISPLAY) return "初始化失败";
            int[] ver = new int[2];
            if (!android.opengl.EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return "初始化失败";

            int[] cfgAttr = {
                    android.opengl.EGL14.EGL_RENDERABLE_TYPE, 0x0004,   // ES2
                    android.opengl.EGL14.EGL_SURFACE_TYPE, 0x0001,      // PBUFFER
                    android.opengl.EGL14.EGL_RED_SIZE, 8,
                    android.opengl.EGL14.EGL_GREEN_SIZE, 8,
                    android.opengl.EGL14.EGL_BLUE_SIZE, 8,
                    android.opengl.EGL14.EGL_NONE
            };
            android.opengl.EGLConfig[] cfgs = new android.opengl.EGLConfig[1];
            int[] n = new int[1];
            if (!android.opengl.EGL14.eglChooseConfig(dpy, cfgAttr, 0, cfgs, 0, 1, n, 0) || n[0] == 0) {
                return "无合适配置";
            }
            int[] ctxAttr = {android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE};
            ctx = android.opengl.EGL14.eglCreateContext(dpy, cfgs[0], android.opengl.EGL14.EGL_NO_CONTEXT, ctxAttr, 0);
            if (ctx == null || ctx == android.opengl.EGL14.EGL_NO_CONTEXT) return "创建上下文失败";

            int[] sAttr = {android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1,
                    android.opengl.EGL14.EGL_NONE};
            surf = android.opengl.EGL14.eglCreatePbufferSurface(dpy, cfgs[0], sAttr, 0);
            if (!android.opengl.EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) return "绑定失败";

            String vendor = android.opengl.GLES20.glGetString(0x1F00); // GL_VENDOR
            String renderer = android.opengl.GLES20.glGetString(0x1F01); // GL_RENDERER
            String version = android.opengl.GLES20.glGetString(0x1F02); // GL_VERSION
            return (vendor == null ? "" : vendor + " · ") + (renderer == null ? "未知" : renderer)
                    + (version == null ? "" : "\n" + version);
        } catch (Throwable t) {
            return "读不到（" + t.getClass().getSimpleName() + "）";
        } finally {
            try {
                if (dpy != null && dpy != android.opengl.EGL14.EGL_NO_DISPLAY) {
                    android.opengl.EGL14.eglMakeCurrent(dpy, android.opengl.EGL14.EGL_NO_SURFACE,
                            android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_CONTEXT);
                    if (surf != null) android.opengl.EGL14.eglDestroySurface(dpy, surf);
                    if (ctx != null) android.opengl.EGL14.eglDestroyContext(dpy, ctx);
                    android.opengl.EGL14.eglTerminate(dpy);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String[] meminfo() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
            long swapTotal = 0, swapFree = 0, cached = 0, slab = 0;
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("SwapTotal:")) swapTotal = kb(line);
                else if (line.startsWith("SwapFree:")) swapFree = kb(line);
                else if (line.startsWith("Cached:")) cached = kb(line);
                else if (line.startsWith("Slab:")) slab = kb(line);
            }
            return new String[]{
                    swapTotal > 0 ? gb(swapTotal - swapFree) + " / " + gb(swapTotal) : "无交换分区",
                    gb(cached),
                    gb(slab)
            };
        } catch (Exception e) {
            return null;
        }
    }

    private static long kb(String line) {
        String[] p = line.split("\\s+");
        for (String s : p) {
            if (s.matches("\\d+")) return Long.parseLong(s) * 1024L;
        }
        return 0;
    }

    private static String mounts() {
        List<String> keep = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/mounts"))) {
            String line;
            while ((line = r.readLine()) != null && keep.size() < 5) {
                String[] p = line.split("\\s+");
                if (p.length < 2) continue;
                String mp = p[1];
                if (mp.equals("/data") || mp.equals("/cache") || mp.equals("/system")
                        || mp.startsWith("/storage/") || mp.startsWith("/mnt/media_rw")) {
                    if (!keep.contains(mp)) keep.add(mp);
                }
            }
        } catch (Exception ignored) {
        }
        if (keep.isEmpty()) return "—";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keep.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(keep.get(i));
        }
        return sb.toString();
    }

    private static String inch(DisplayMetrics dm) {
        double w = dm.widthPixels / (double) Math.max(1, dm.xdpi);
        double h = dm.heightPixels / (double) Math.max(1, dm.ydpi);
        return String.format(Locale.US, "约 %.2f 英寸", Math.sqrt(w * w + h * h));
    }

    private static String batteryCycle(BatteryManager bm) {
        try {
            int v = bm.getIntProperty(6); // BATTERY_PROPERTY_CYCLE
            return v > 0 ? v + " 次" : "系统未提供";
        } catch (Throwable t) {
            return "系统未提供";
        }
    }

    private static String tryInt(BatteryManager bm, int prop, int div, String unit) {
        try {
            int v = bm.getIntProperty(prop);
            // 只有 MIN_VALUE 才代表「这台机器不支持这个属性」。
            // 0 是真实读数：待机时瞬时电流本来就是 0，满电时剩余电荷也可能是 0，不能当成「未提供」
            if (v == Integer.MIN_VALUE) return "系统未提供";
            long d = Math.max(1, div);
            long rounded = v >= 0 ? (v + d / 2) / d : -((-v + d / 2) / d);
            return rounded + " " + unit;
        } catch (Throwable t) {
            return "系统未提供";
        }
    }

    private static String ipAddresses(Context ctx) {
        StringBuilder sb = new StringBuilder();
        // 按完整地址去重：用子串匹配会把 192.168.3.2 当成 192.168.3.21 的重复
        java.util.Set<String> seenV4 = new java.util.HashSet<>();

        // 1) 走系统的 LinkProperties，这是官方途径，只要 ACCESS_NETWORK_STATE
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
            if (lp != null) {
                String ifName = lp.getInterfaceName() == null ? "当前网络" : lp.getInterfaceName();
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a == null || !(a instanceof Inet4Address)) continue;
                    seenV4.add(a.getHostAddress());
                    sb.append("IPv4 · ").append(ifName).append("：")
                            .append(a.getHostAddress())
                            .append("/").append(la.getPrefixLength()).append("\n");
                }
                for (android.net.RouteInfo r : lp.getRoutes()) {
                    if (r.isDefaultRoute() && r.getGateway() != null) {
                        sb.append("网关：").append(r.getGateway().getHostAddress()).append("\n");
                        break;
                    }
                }
                for (InetAddress dns : lp.getDnsServers()) {
                    sb.append("DNS：").append(dns.getHostAddress()).append("\n");
                    break;
                }
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a != null && a instanceof Inet6Address && !a.isLinkLocalAddress()
                            && !a.isLoopbackAddress()) {
                        sb.append("IPv6：").append(a.getHostAddress()).append("\n");
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 2) 再枚举网卡兜底（有的 ROM 这里能拿到 Wi-Fi 的地址）
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try {
                    if (ni.isLoopback()) continue;
                    for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                        if (!(a instanceof Inet4Address)) continue;
                        String host = a.getHostAddress();
                        if (host == null) continue;
                        if (!seenV4.add(host)) continue;   // 上面已经出现过的跳过
                        sb.append("IPv4 · ").append(ni.getName()).append("：").append(host).append("\n");
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }

        // 3) 老办法兜底：Wi-Fi 管理器自己记的那个 IP（部分 ROM 只认这条路）
        if (sb.indexOf("IPv4") < 0) {
            try {
                WifiManager w = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                int ip = w == null || w.getConnectionInfo() == null ? 0 : w.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    sb.append("IPv4 · Wi-Fi：")
                            .append(ip & 0xff).append(".")
                            .append((ip >> 8) & 0xff).append(".")
                            .append((ip >> 16) & 0xff).append(".")
                            .append((ip >> 24) & 0xff).append("\n");
                }
            } catch (Throwable ignored) {
            }
        }

        if (sb.length() == 0) return "读不到（先确认手机连着 Wi-Fi 或移动数据）";
        return sb.toString().trim();
    }

    private static String wifiSsid(Context ctx) {
        try {
            WifiManager w = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w == null) return "—";
            String s = w.getConnectionInfo() == null ? null : w.getConnectionInfo().getSSID();
            if (s == null) return "—";
            s = s.replace("\"", "");
            if (s.equals("<unknown ssid>") || s.isEmpty()) return "需定位权限才能读到";
            return s;
        } catch (Throwable t) {
            return "需定位权限才能读到";
        }
    }

    private static String sensorList(List<Sensor> sensors) {
        if (sensors.isEmpty()) return "无";
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(18, sensors.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append("\n");
            sb.append("· ").append(sensors.get(i).getName())
                    .append("（").append(sensors.get(i).getVendor()).append("）");
        }
        if (sensors.size() > limit) sb.append("\n… 另有 ").append(sensors.size() - limit).append(" 个");
        return sb.toString();
    }

    private static String cameraInfo(CameraManager cam) {
        try {
            String[] ids = cam.getCameraIdList();
            StringBuilder sb = new StringBuilder();
            for (String id : ids) {
                CameraCharacteristics ch = cam.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                Size px = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                String face = facing == null ? "未知"
                        : facing == CameraCharacteristics.LENS_FACING_BACK ? "后置"
                        : facing == CameraCharacteristics.LENS_FACING_FRONT ? "前置" : "外接";
                if (sb.length() > 0) sb.append("\n");
                sb.append("· ").append(face).append(" #").append(id);
                if (px != null) {
                    double mp = px.getWidth() * (double) px.getHeight() / 1000000.0;
                    sb.append("  ").append(px.getWidth()).append("×").append(px.getHeight())
                            .append("（").append(String.format(Locale.US, "%.1f", mp)).append("MP）");
                }
            }
            return ids.length + " 个\n" + sb;
        } catch (Throwable t) {
            return "读取失败";
        }
    }

    private static String webViewVersion(Context ctx) {
        try {
            String ua = WebSettings.getDefaultUserAgent(ctx);
            int i = ua.indexOf("Chrome/");
            if (i >= 0) {
                int e = ua.indexOf(' ', i);
                return ua.substring(i + 7, e > 0 ? e : ua.length());
            }
            return ua;
        } catch (Throwable t) {
            return "—";
        }
    }

    private static String signature(PackageManager pm, String pkg) {
        try {
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                android.content.pm.SigningInfo si = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
                sigs = si == null ? null : si.getApkContentsSigners();
            } else {
                sigs = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures;
            }
            if (sigs == null || sigs.length == 0) return "—";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(8, d.length); i++) {
                sb.append(String.format(Locale.US, "%02X", d[i]));
                if (i < 7) sb.append(":");
            }
            return sb.append(" …").toString();
        } catch (Exception e) {
            return "—";
        }
    }

    private static int globalInt(Context ctx, String key) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), key, 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String readFile(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? null : s.trim();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- 小工具 ----------------

    private static boolean isInstalled(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean hasFeature(PackageManager pm, String f) {
        try {
            return pm.hasSystemFeature(f);
        } catch (Exception e) {
            return false;
        }
    }

    private static String netType(NetworkCapabilities caps) {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "移动数据";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "以太网";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) return "蓝牙";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
        return "其他";
    }

    private static String batteryStatus(int s) {
        switch (s) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "放电中";
            case BatteryManager.BATTERY_STATUS_FULL: return "已充满";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "未充电";
            default: return "未知";
        }
    }

    private static String plugType(int p) {
        switch (p) {
            case BatteryManager.BATTERY_PLUGGED_AC: return "充电器";
            case BatteryManager.BATTERY_PLUGGED_USB: return "USB";
            case BatteryManager.BATTERY_PLUGGED_WIRELESS: return "无线充电";
            default: return "未插电";
        }
    }

    private static String batteryHealth(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "良好";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "过热";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "损坏";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "过压";
            case BatteryManager.BATTERY_HEALTH_COLD: return "过冷";
            default: return "未知";
        }
    }

    private static String gb(long bytes) {
        double g = bytes / 1024.0 / 1024.0 / 1024.0;
        if (g >= 1) return String.format(Locale.US, "%.2f GB", g);
        return String.format(Locale.US, "%.0f MB", bytes / 1024.0 / 1024.0);
    }

    private static String duration(long ms) {
        long s = ms / 1000;
        long d = s / 86400;
        long h = (s % 86400) / 3600;
        long m = (s % 3600) / 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append(" 天 ");
        if (h > 0) sb.append(h).append(" 小时 ");
        sb.append(m).append(" 分钟");
        return sb.toString();
    }

    private static String join(String[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(" / ");
            sb.append(arr[i]);
        }
        return sb.toString();
    }
}