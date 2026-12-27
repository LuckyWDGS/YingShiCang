package com.fongmi.android.tv.search;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Sources that come after all others wherever a search is shown or used: Bilibili's (user 2026-12-26: 搜索哔哩哔哩站源放在
 * 最后). What they find under a film's name is mostly clips and talk about it; they stay in the search, as some things are
 * only there. Told by their class or script and by their name, as every configuration calls them something else.
 */
public final class LastSources {

    /** Stable: apart from this the order stays as it was. */
    public static final Comparator<Vod> ORDER = Comparator.comparing(item -> isLast(item.getSite()));
    // Classes write Bili or BiLi, scripts bili; mobility and possibility hold the same letters.
    private static final Pattern API = Pattern.compile("B[iI][lL][iI](?![tT])|(?<![aeiouAEIOU])bili(?!t)|哔哩|嗶哩");
    private static final Pattern NAME = Pattern.compile("(?i)哔哩|嗶哩|哔哔|嗶嗶|B\\s?站|bilibili");

    private LastSources() {
    }

    public static boolean isLast(Site site) {
        if (site == null) return false;
        String api = Objects.toString(site.getApi(), "").replaceFirst("[?#].*$", "").replaceFirst("/+$", "");
        return API.matcher(api.substring(api.lastIndexOf('/') + 1)).find() || NAME.matcher(Objects.toString(site.getName(), "")).find();
    }

    /** The same sources, these behind the others: asked last as well, so that they take no place from one that helps. */
    public static List<Site> behind(List<Site> sites) {
        List<Site> ordered = new ArrayList<>(sites);
        ordered.sort(Comparator.comparing(LastSources::isLast));
        return ordered;
    }
}
