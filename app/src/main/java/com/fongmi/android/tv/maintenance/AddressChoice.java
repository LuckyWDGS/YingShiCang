package com.fongmi.android.tv.maintenance;

/**
 * What one upload does about the address of the configuration in use (user 2026-12-26: 方便我后续获取测试他们的配置). The
 * address goes along only with an upload the user starts by hand, after a question that shows it and is asked every time;
 * the answer is kept nowhere. The object that was shown is the one that is sent, and this is the only way an address gets
 * into an upload: the log's own lines lose every address (LogSanitizer).
 */
public final class AddressChoice {

    /** Nothing asked and nothing to tell: an automatic upload, or no address in use. */
    public static final AddressChoice NONE = new AddressChoice("", "", false);
    private static final String LINE = "config_address";

    private final String address, kept;
    private final boolean attached;

    private AddressChoice(String address, String kept, boolean attached) {
        this.address = address;
        this.kept = kept;
        this.attached = attached;
    }

    /** @param address the configuration in use, "" for none */
    public static AddressChoice of(String address) {
        if (address == null || address.isEmpty()) return NONE;
        String problem = AddressSafety.problem(address);
        return problem.isEmpty() ? new AddressChoice(address, "", false) : new AddressChoice("", problem, false);
    }

    /** Whether there is an address to ask about. */
    public boolean asks() {
        return !address.isEmpty();
    }

    /** The address to show with the question, character for character what {@link #attached} sends. */
    public String address() {
        return address;
    }

    /** The user's yes, to the address shown. */
    public AddressChoice attached() {
        return asks() ? new AddressChoice(address, "", true) : this;
    }

    public boolean isAttached() {
        return attached;
    }

    /**
     * What goes along once the upload begins. The yes was to the address shown; when another configuration is in use by
     * then, a phone can have changed it, the device facts sent with the log are of that one, and none goes along.
     */
    AddressChoice against(String inUse) {
        return attached && !address.equals(inUse) ? new AddressChoice("", "changed", false) : this;
    }

    /** Why it was not offered (AddressSafety's word) or not sent after a yes (changed); "" when it was, or when there is none. */
    public String kept() {
        return kept;
    }

    /** For the device facts, which say only that there is an address in the log or why there is none. */
    String fact() {
        return attached ? "attached" : asks() ? "declined" : kept.isEmpty() ? "" : "kept:" + kept;
    }

    /** The line at the end of the uploaded log, "" without the user's yes. */
    String line(String now) {
        return attached ? now + "\t" + LINE + "\turl=" + address + "\n" : "";
    }

    /** What the user is told with the result, "" for nothing. */
    String note() {
        if (attached) return "配置地址也一起发给作者了。";
        return switch (kept) {
            case "" -> "";
            case "changed" -> "配置已经换了，没有附上地址。";
            // Nothing secret in these: they lead nowhere from outside, or to somebody's home.
            case "scheme", "lan", "ip", "dynamic" -> "配置地址可能指向本机、局域网或家里的网络，没有附上。";
            default -> "配置地址里可能带有个人口令，没有附上。";
        };
    }
}
