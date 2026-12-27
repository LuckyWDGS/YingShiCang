package com.fongmi.android.tv.maintenance;

import com.fongmi.android.tv.api.config.VodConfig;

/**
 * What an upload does about the address of the configuration in use. It goes along with every upload, by hand or
 * automatic, and is the only thing of the user's that does (user 2026-12-26: 自动上传或者手动上传只加入他们的配置地址；
 * 不涉及到ip和网盘cookie): the settings say so beside 上传日志. An address that can hold somebody's key, or that points to
 * their home, stays on the device (AddressSafety). This is the only way an address gets into an upload: the log's own
 * lines lose every one (LogSanitizer).
 */
public final class UploadAddress {

    /** No configuration in use: nothing goes along and there is nothing to tell. */
    public static final UploadAddress NONE = new UploadAddress("", "");
    private static final String LINE = "config_address";

    private final String address, kept;

    private UploadAddress(String address, String kept) {
        this.address = address;
        this.kept = kept;
    }

    /** @param address the configuration in use, "" for none */
    public static UploadAddress of(String address) {
        if (address == null || address.isEmpty()) return NONE;
        String problem = AddressSafety.problem(address);
        return problem.isEmpty() ? new UploadAddress(address, "") : new UploadAddress("", problem);
    }

    /** The VOD configuration's; also the one a failed or paused load was for, which is when it is wanted most. */
    static UploadAddress inUse() {
        try {
            return of(VodConfig.getUrl());
        } catch (RuntimeException e) {
            // The database would not answer: the log is sent all the same, and may say why.
            return NONE;
        }
    }

    /** For the device facts, which say only that there is an address in the log, or AddressSafety's word for why not. */
    String fact() {
        return !address.isEmpty() ? "attached" : kept.isEmpty() ? "" : "kept:" + kept;
    }

    /** The line at the end of the uploaded log, "" for none. */
    String line(String now) {
        return address.isEmpty() ? "" : now + "\t" + LINE + "\turl=" + address + "\n";
    }

    /** What the user is told with the result, "" for nothing. */
    String note() {
        if (!address.isEmpty()) return "配置地址也一起发给作者了。";
        return switch (kept) {
            case "" -> "";
            // Nothing secret in these: they lead nowhere from outside, or to somebody's home.
            case "scheme", "lan", "ip", "dynamic" -> "配置地址可能指向本机、局域网或家里的网络，没有附上。";
            default -> "配置地址里可能带有个人口令，没有附上。";
        };
    }
}
