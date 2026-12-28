package com.fongmi.android.tv.bean;

import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Trans;
import com.google.gson.annotations.SerializedName;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Episode implements Parcelable, Diffable<Episode> {

    // No \p{Is…}: Android 7 to 9 refuse it, and then no title opens (OldAndroidPatternsTest).
    private static final Pattern PART = Pattern.compile("[0-9零一二三四五六七八九十百集话話期回]\\s*[(（\\[【·:：_-]?\\s*([上中下])(?:集|部|篇|半[场場部集]?)?(?=$|[^\\u4e00-\\u9fff])");
    private static final Pattern SEASON = Pattern.compile("(?i)(?<![a-z])s(\\d{1,2})e\\d|第(\\d{1,2})季|第([一二三四五六七八九十])季");

    @SerializedName("name")
    private String name;
    @SerializedName("desc")
    private String desc;
    @SerializedName("url")
    private String url;

    private int index;
    private int number;
    private boolean selected;
    // The address this episode had before the source's own answer replaced it (see refreshUrl).
    private transient String staleUrl;

    private Episode(String name, String desc, String url) {
        this.number = Util.getNumber(name);
        this.name = name;
        this.desc = desc;
        this.url = url;
    }

    public Episode() {
    }

    protected Episode(Parcel in) {
        this.name = in.readString();
        this.desc = in.readString();
        this.url = in.readString();
        this.number = in.readInt();
        this.selected = in.readByte() != 0;
    }

    public static Episode create(String name, String url) {
        return new Episode(name, "", url).trans();
    }

    public static Episode create(String name, String desc, String url) {
        return new Episode(name, desc, url).trans();
    }

    public String getName() {
        return TextUtils.isEmpty(name) ? "" : name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDesc() {
        return TextUtils.isEmpty(desc) ? "" : desc;
    }

    public String getUrl() {
        return TextUtils.isEmpty(url) ? "" : url;
    }

    /**
     * The source's fresh address takes the place of the one from the kept copy of the detail. A request
     * already made with the old one still belongs to this episode.
     */
    public void refreshUrl(String fresh) {
        if (TextUtils.isEmpty(fresh) || fresh.equals(getUrl())) return;
        staleUrl = getUrl();
        url = fresh;
    }

    public boolean hadUrl(String value) {
        return staleUrl != null && staleUrl.equals(value);
    }

    public int getIndex() {
        return index;
    }

    public void setIndex(int index) {
        this.index = index;
    }

    public int getNumber() {
        return number;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    public void deselect() {
        setSelected(false);
    }

    public int getScore(String name, int number) {
        if (getName().equalsIgnoreCase(name)) return 100;
        if (number != -1 && getNumber() == number) return partsDiffer(getName(), name) || seasonsDiffer(getName(), name) ? 0 : 80;
        if (number == -1 && name.length() >= 2 && getName().toLowerCase().contains(name.toLowerCase())) return 70;
        if (number == -1 && getName().length() >= 2 && name.toLowerCase().contains(getName().toLowerCase())) return 60;
        return 0;
    }

    /** 第5集上 and 05下 are two episodes of one number; 第5集 can be either. */
    public static boolean partsDiffer(String one, String other) {
        String part = part(one), of = part(other);
        return !part.isEmpty() && !of.isEmpty() && !part.equals(of);
    }

    /** 上, 中 or 下 behind an episode's number (第5集下, 05上), or nothing. */
    public static String part(String name) {
        Matcher matcher = PART.matcher(name);
        return matcher.find() ? matcher.group(1) : "";
    }

    /** Both state a season, and not the same: S01E05 is not S02E05. */
    public static boolean seasonsDiffer(String one, String other) {
        int season = season(one), of = season(other);
        return season != -1 && of != -1 && season != of;
    }

    /** The season a name states (S02E05, 第二季), -1 when it states none. */
    public static int season(String name) {
        Matcher matcher = SEASON.matcher(name);
        if (!matcher.find()) return -1;
        if (matcher.group(1) != null) return Integer.parseInt(matcher.group(1));
        if (matcher.group(2) != null) return Integer.parseInt(matcher.group(2));
        return "一二三四五六七八九十".indexOf(matcher.group(3)) + 1;
    }

    public boolean matchesName(Episode other) {
        if (other == null) return false;
        return getName().equalsIgnoreCase(other.getName());
    }

    public Episode trans() {
        if (Trans.pass()) return this;
        this.name = Trans.s2t(name);
        this.desc = Trans.s2t(desc);
        return this;
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Episode it)) return false;
        return Objects.equals(getName(), it.getName()) && Objects.equals(getUrl(), it.getUrl());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), getUrl());
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(this.name);
        dest.writeString(this.desc);
        dest.writeString(this.url);
        dest.writeInt(this.number);
        dest.writeByte(this.selected ? (byte) 1 : (byte) 0);
    }

    @Override
    public boolean isSameItem(Episode other) {
        return equals(other);
    }

    @Override
    public boolean isSameContent(Episode other) {
        return getUrl().equals(other.getUrl()) && getDesc().equals(other.getDesc());
    }

    public record Rule(Episode episode, int score) {

        public boolean find() {
            return score > 0;
        }
    }

    public static final Creator<Episode> CREATOR = new Creator<>() {
        @Override
        public Episode createFromParcel(Parcel source) {
            return new Episode(source);
        }

        @Override
        public Episode[] newArray(int size) {
            return new Episode[size];
        }
    };
}