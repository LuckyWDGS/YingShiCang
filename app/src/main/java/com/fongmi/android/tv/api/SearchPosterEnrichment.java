package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;

import java.util.HashMap;
import java.util.concurrent.Callable;

/**
 * Posters for hits that came without one. Only the picture is taken over: the details name a title in their own way, with
 * another year or type, and a hit replaced by them was then turned away by the search it had answered, on some days and
 * not on others, as the lookup worked or failed (astra, 2026-12-26).
 */
final class SearchPosterEnrichment {
    static Result apply(Result original, Callable<Result> lookup) {
        try {
            Result enriched = lookup.call();
            if (enriched == null) return original;
            var byId = new HashMap<String, Vod>();
            for (Vod item : enriched.getList()) {
                if (item != null && !item.getId().isEmpty() && !item.getName().isEmpty() && !item.getPic().isEmpty())
                    byId.put(item.getId(), item);
            }
            for (Vod item : original.getList()) {
                Vod details = item == null ? null : byId.get(item.getId());
                if (details != null) item.checkPic(details.getPic());
            }
        } catch (Exception ignored) {
            // A source's names/ids are already usable even when its optional detail endpoint fails.
        }
        return original;
    }
}
