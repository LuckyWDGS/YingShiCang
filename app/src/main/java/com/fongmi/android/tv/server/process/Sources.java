package com.fongmi.android.tv.server.process;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.source.CatalogStore;
import com.fongmi.android.tv.source.SourceManager;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.server.impl.Process;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Map;
import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

public final class Sources implements Process {
    /** Within the page's own wait for a save (sources.js). */
    private static final long WAIT_SECONDS = 75;
    @Override public boolean isRequest(IHTTPSession session, String url) { return url.startsWith("/api/sources"); }
    private Response reply(Response.Status status, String message, JsonObject data) {
        data.addProperty("message", message);
        Response response = NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", data.toString());
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Content-Type-Options", "nosniff");
        return response;
    }
    @Override public Response doResponse(IHTTPSession session, String url, Map<String,String> files) {
        Map<String,String> params = session.getParms();
        JsonObject data = new JsonObject();
        if (!url.equals("/api/sources")) return reply(Response.Status.NOT_FOUND, "接口不存在", data);
        try {
            if (session.getMethod() == NanoHTTPD.Method.POST) {
                Config item = SourceManager.save(params.get("name"), params.get("url"));
                data.addProperty("name", item.getDesc());
                if (item.getUrl().equals(VodConfig.getUrl())) return reply(Response.Status.OK, "已保存，电视正在使用该线路", data);
                if (SourceManager.busy()) return reply(Response.Status.OK, "已保存，电视正在切换其他线路，请稍后在「线路」中选择", data);
                // A newly added line is used right away; a failed switch rolls back and stays listed in 线路.
                // The page waits for the outcome (#57 report: it said 正在切换 while the TV had gone back to the
                // old line); the TV shows it too. A catalog tries one line and keeps the rest for 线路.
                String address = item.getUrl();
                String name = item.getDesc();
                java.util.concurrent.CompletableFuture<String[]> outcome = new java.util.concurrent.CompletableFuture<>();
                App.post(() -> SourceManager.activate(item, new Callback() {
                    @Override public void success() {
                        boolean catalog = CatalogStore.contains(address);
                        String text = catalog ? "已导入「" + name + "」，电视正在使用「" + VodConfig.getDesc() + "」，可在电视的「线路」里换" : "电视已切换到「" + VodConfig.getDesc() + "」";
                        Notify.show(text);
                        outcome.complete(new String[]{text, ""});
                    }
                    @Override public void error(String message) {
                        boolean catalog = CatalogStore.contains(address);
                        String text = catalog ? "已导入「" + name + "」，先试的线路没有连上，请在电视的「线路」里换一条。" + message : message;
                        Notify.show(text);
                        outcome.complete(new String[]{text, "failed"});
                    }
                }));
                try {
                    String[] result = outcome.get(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
                    if (!result[1].isEmpty()) data.addProperty("failed", true);
                    return reply(Response.Status.OK, result[0], data);
                } catch (java.util.concurrent.TimeoutException timeout) {
                    return reply(Response.Status.OK, "已保存，电视仍在切换，请稍后在电视上查看", data);
                }
            }
            if (session.getMethod() != NanoHTTPD.Method.GET) return reply(Response.Status.METHOD_NOT_ALLOWED, "请求方式不支持", data);
            JsonArray list = new JsonArray();
            // A catalog's own address is no line; the catalog is listed by name with what it holds.
            com.fongmi.android.tv.source.CatalogBook book = CatalogStore.read();
            java.util.Set<String> catalogs = book.catalogsOnly();
            java.util.Set<String> listed = book.listedLines();
            for (Config item : Config.getAll(0)) {
                boolean active = item.getUrl().equals(VodConfig.getUrl());
                // A catalog's lines are listed by the TV under the catalog; here only the one in use.
                if (catalogs.contains(item.getUrl()) || listed.contains(item.getUrl()) && !active) continue;
                JsonObject row = new JsonObject(); row.addProperty("name", item.getDesc());
                row.addProperty("active", active); list.add(row);
            }
            for (com.fongmi.android.tv.source.CatalogBook.Subscription item : book.subscriptions()) {
                JsonObject row = new JsonObject();
                boolean own = item.stores.size() == 1 && item.stores.get(0).url.equals(item.url);
                row.addProperty("name", "订阅「" + item.name + "」：" + (own ? item.stores.get(0).lines.size() + " 条线路" : item.stores.size() + " 个仓库"));
                row.addProperty("active", false); list.add(row);
            }
            data.add("items", list);
            return reply(Response.Status.OK, "", data);
        } catch (IllegalArgumentException error) { return reply(Response.Status.BAD_REQUEST, error.getMessage(), data); }
        catch (Exception error) { return reply(Response.Status.INTERNAL_ERROR,
                session.getMethod() == NanoHTTPD.Method.POST ? "保存失败，请重试" : "读取线路失败，请重试", data); }
    }
}
