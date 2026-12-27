package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Vod;

import java.util.List;

/** What the source listed for a title without its season; items is null when it gave no answer. */
public record VodSeasonResult(String key, String keyword, List<Vod> items) {
}
