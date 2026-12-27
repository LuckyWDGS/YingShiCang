package com.fongmi.android.tv.bean;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.utils.UrlUtil;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;

public class Danmaku {

    private static final Gson GSON = new Gson();

    @SerializedName("name")
    private String name;
    @SerializedName("url")
    private String url;

    private transient boolean selected;
    // Where it came from, for the log: the source's own (the default), the app's search, or pushed by a plugin.
    private transient String origin;

    public static final String SOURCE = "source";
    public static final String API = "api";
    public static final String PUSH = "push";

    public static List<Danmaku> arrayFrom(String str) {
        Type listType = TypeToken.getParameterized(List.class, Danmaku.class).getType();
        List<Danmaku> items = GSON.fromJson(str, listType);
        return items == null ? Collections.emptyList() : items;
    }

    public static Danmaku from(String url) {
        return from(url, url);
    }

    public static Danmaku from(String name, String url) {
        Danmaku danmaku = new Danmaku();
        danmaku.name = name;
        danmaku.url = url;
        return danmaku;
    }

    public String getName() {
        return name == null || name.isEmpty() ? getUrl() : name;
    }

    /** Without a name getName() answers the address, which may carry a token: not to be read, shown or kept as a name. */
    public boolean isNamed() {
        return name != null && !name.trim().isEmpty() && !name.equals(url) && !name.contains("://");
    }

    public String getUrl() {
        return url == null ? "" : url;
    }

    public String getOrigin() {
        return origin == null ? SOURCE : origin;
    }

    public Danmaku origin(String origin) {
        this.origin = origin;
        return this;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    public boolean isEmpty() {
        return getUrl().isEmpty();
    }

    public Uri getUri() {
        return isEmpty() ? null : UrlUtil.uri(getUrl());
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Danmaku it)) return false;
        return getUrl().equals(it.getUrl());
    }

    @Override
    public int hashCode() {
        return getUrl().hashCode();
    }

    @NonNull
    @Override
    public String toString() {
        return GSON.toJson(this);
    }
}
