package com.fongmi.android.tv.diagnostics;

import android.app.ActivityManager;
import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.view.Display;
import android.view.WindowManager;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.github.catvod.utils.Path;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import okio.ByteString;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Device facts that explain playback bugs on real hardware: model, Android version, display and
 * the video decoders' declared limits. It holds no account, network, location or media data; of the configuration in
 * use it says which one it is by a mark and how its load went, never the address (ConfigReport).
 */
public final class DeviceReport {
    private static final String[] VIDEO_TYPES = {"video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01", "video/dolby-vision"};
    private static final int MAX_DECODERS_PER_TYPE = 4;
    /**
     * The receivers take 8192 characters and LogUploader sends 8000 with "upload" added. Aliyun allows 8 KB for all of a
     * request's headers together (its documentation, not tried), so some stays free. The longest seen by 2026-12-26: 3738.
     */
    static final int MAX_ENCODED_LENGTH = 7000;
    /** As LogUploader writes it again: an "=" is one character, not six. */
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private DeviceReport() {}

    /** Base64url JSON for the X-Device-Info upload header; empty when it cannot be built. */
    public static String encode(Context context) {
        try {
            return encode(collect(context));
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    /** Within the limit, without the decoders if need be; empty when that is still too long. */
    static String encode(Map<String, Object> report) {
        String encoded = base64(report);
        if (encoded.length() <= MAX_ENCODED_LENGTH) return encoded;
        Map<String, Object> shorter = new LinkedHashMap<>(report);
        shorter.remove("decoders");
        encoded = base64(shorter);
        return encoded.length() > MAX_ENCODED_LENGTH ? "" : encoded;
    }

    private static String base64(Map<String, Object> report) {
        return ByteString.encodeUtf8(GSON.toJson(report)).base64Url().replace("=", "");
    }

    private static Map<String, Object> collect(Context context) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("app", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") " + BuildConfig.FLAVOR);
        report.put("manufacturer", Build.MANUFACTURER);
        report.put("brand", Build.BRAND);
        report.put("model", Build.MODEL);
        report.put("device", Build.DEVICE);
        report.put("hardware", Build.HARDWARE);
        report.put("android", Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        report.put("abis", android.text.TextUtils.join(",", Build.SUPPORTED_ABIS));
        report.put("display", display(context));
        report.put("memory", memory(context));
        report.put("player", "engine=" + (PlayerSetting.isMpv() ? "mpv" : "exo")
                + " render=" + (PlayerSetting.getRender() == PlayerSetting.RENDER_TEXTURE ? "texture" : "surface")
                + " highestQuality=" + PlayerSetting.isHighestQualityPreferred());
        // Only whether DNS-over-HTTPS is on: its resolver address is a user setting and never reported.
        report.put("network", "doh=" + (com.fongmi.android.tv.setting.Setting.getDoh().isEmpty() ? "off" : "on"));
        report.put("notifications", androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() ? "on" : "off");
        report.put("install", install(context));
        report.put("webview", webview());
        report.put("uptime", "boot=" + android.os.SystemClock.elapsedRealtime() / 60_000 + "m");
        report.put("storage", storage(context));
        report.put("config", ConfigReport.collect());
        report.put("decoders", decoders());
        return report;
    }

    /**
     * How this copy came (user 2026-12-17): the package name, the installer's package, the first 16 hex digits of the
     * signing certificate's SHA-256 (a repackaged build signs with another key) and days since installed and updated.
     */
    static String install(Context context) {
        StringBuilder text = new StringBuilder("package=").append(context.getPackageName());
        try {
            android.content.pm.PackageManager manager = context.getPackageManager();
            String name = context.getPackageName();
            String installer;
            if (Build.VERSION.SDK_INT >= 30) installer = manager.getInstallSourceInfo(name).getInstallingPackageName();
            else installer = manager.getInstallerPackageName(name);
            text.append(" installer=").append(installer == null ? "none" : installer);
            android.content.pm.Signature[] signatures;
            if (Build.VERSION.SDK_INT >= 28) {
                android.content.pm.SigningInfo signing = manager.getPackageInfo(name, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
                signatures = signing == null ? null : signing.getApkContentsSigners();
            } else {
                signatures = manager.getPackageInfo(name, android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            }
            text.append(" signer=").append(signatures == null || signatures.length == 0 ? "none" : digest(signatures[0].toByteArray()));
            android.content.pm.PackageInfo info = manager.getPackageInfo(name, 0);
            long now = System.currentTimeMillis();
            text.append(" installedDays=").append((now - info.firstInstallTime) / 86_400_000L)
                    .append(" updatedDays=").append((now - info.lastUpdateTime) / 86_400_000L);
        } catch (Throwable unreadable) {
            text.append(" error=").append(unreadable.getClass().getSimpleName());
        }
        return text.toString();
    }

    static String digest(byte[] certificate) throws java.security.NoSuchAlgorithmException {
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(certificate);
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 8; i++) hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 255));
        return hex.toString();
    }

    /** The WebView in use (package and version): plugins and the danmaku search lean on it. */
    static String webview() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo info = android.webkit.WebView.getCurrentWebViewPackage();
                if (info != null) return info.packageName + " " + info.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "unknown";
    }

    /** Where the app's space goes (MB), so a growing cache can be traced to its source; sizes only, no names. */
    static String storage(Context context) {
        File cache = context.getCacheDir();
        long images = Path.size(new File(cache, "image_manager_disk_cache"));
        long plugins = 0;
        for (String name : new String[]{"jar", "js", "py", "chaquopy"}) plugins += Path.size(new File(cache, name));
        for (File file : Path.list(cache)) if (file.isFile() && file.getName().endsWith(".so")) plugins += file.length();
        return "cache=" + mb(Path.size(cache)) + " images=" + mb(images) + " plugins=" + mb(plugins)
                + " epg=" + mb(Path.size(new File(cache, "epg"))) + " exo=" + mb(Path.size(new File(cache, "exo")))
                + " mpv=" + mb(Path.size(new File(cache, "mpv"))) + " files=" + mb(Path.size(context.getFilesDir()))
                + " db=" + mb(Path.size(context.getDatabasePath("tv").getParentFile()))
                + " free=" + mb(cache.getUsableSpace());
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1_048_576.0);
    }

    private static String display(Context context) {
        WindowManager manager = context.getSystemService(WindowManager.class);
        if (manager == null) return "unknown";
        Display display = manager.getDefaultDisplay();
        android.graphics.Point size = new android.graphics.Point();
        display.getRealSize(size);
        StringBuilder text = new StringBuilder(size.x + "x" + size.y + " " + Math.round(display.getRefreshRate()) + "Hz "
                + context.getResources().getDisplayMetrics().densityDpi + "dpi");
        StringBuilder rates = new StringBuilder();
        for (Display.Mode mode : display.getSupportedModes()) {
            if (rates.length() > 0) rates.append(',');
            rates.append(mode.getPhysicalWidth()).append('x').append(mode.getPhysicalHeight()).append('@').append(Math.round(mode.getRefreshRate()));
        }
        return text.append(" modes=").append(rates).toString();
    }

    private static String memory(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return "unknown";
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        return (info.totalMem / 1_048_576) + "MB lowRam=" + manager.isLowRamDevice() + " heap=" + manager.getLargeMemoryClass() + "MB"
                + " search=" + com.fongmi.android.tv.utils.Task.SEARCH_PARALLELISM;
    }

    private static Map<String, List<String>> decoders() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        MediaCodecInfo[] infos = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();
        for (String type : VIDEO_TYPES) {
            List<String> names = new ArrayList<>();
            for (MediaCodecInfo info : infos) {
                if (info.isEncoder() || names.size() >= MAX_DECODERS_PER_TYPE || !supports(info, type)) continue;
                names.add(describe(info, type));
            }
            if (!names.isEmpty()) result.put(type, names);
        }
        return result;
    }

    private static boolean supports(MediaCodecInfo info, String type) {
        for (String supported : info.getSupportedTypes()) if (supported.equalsIgnoreCase(type)) return true;
        return false;
    }

    private static String describe(MediaCodecInfo info, String type) {
        StringBuilder text = new StringBuilder(info.getName());
        if (Build.VERSION.SDK_INT >= 29) text.append(info.isHardwareAccelerated() ? " hw" : " sw");
        try {
            MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
            MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
            if (video != null) {
                text.append(" max=").append(video.getSupportedWidths().getUpper()).append('x').append(video.getSupportedHeights().getUpper());
                text.append(" 4k30=").append(video.areSizeAndRateSupported(3840, 2160, 30));
                text.append(" 4k60=").append(video.areSizeAndRateSupported(3840, 2160, 60));
                text.append(" 1080p60=").append(video.areSizeAndRateSupported(1920, 1080, 60));
            }
            if ("video/hevc".equalsIgnoreCase(type)) text.append(" main10=").append(hasProfile(caps, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10));
        } catch (RuntimeException ignored) {
            text.append(" caps=unavailable");
        }
        return text.toString();
    }

    private static boolean hasProfile(MediaCodecInfo.CodecCapabilities caps, int profile) {
        for (MediaCodecInfo.CodecProfileLevel level : caps.profileLevels) if (level.profile == profile) return true;
        return false;
    }
}
