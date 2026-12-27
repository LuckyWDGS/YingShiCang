package com.fongmi.android.tv.discovery;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** A native source catalog: labels are displayed, original ids/keys/values are sent unchanged. */
public final class AiDramaCatalog {
    public static final String CATEGORY = "__category";
    public static final String SORT = "sort";
    public static final String LATEST = "online_time";

    public static final class Option {
        public final String label, value;
        public Option(String label, String value) {
            this.label = text(label).trim(); this.value = text(value);
        }
    }

    public static final class Group {
        public final String key, label, initial;
        public final List<Option> options;
        public Group(String key, String label, String initial, List<Option> options) {
            this.key = text(key); this.label = text(label).trim(); this.initial = text(initial);
            Map<String, Option> unique = new LinkedHashMap<>();
            if (options != null) for (Option option : options)
                if (option != null && !option.label.isEmpty()) unique.putIfAbsent(option.value, option);
            this.options = List.copyOf(unique.values());
        }
        Option option(String value) {
            return options.stream().filter(option -> option.value.equals(value)).findFirst().orElse(null);
        }
        Option named(String label) {
            return options.stream().filter(option -> option.label.equals(label)).findFirst().orElse(null);
        }
        String defaultValue() {
            return option(initial) != null ? initial : options.isEmpty() ? "" : options.get(0).value;
        }
    }

    public static final class Category {
        public final String id, label;
        public final List<Group> groups;
        public Category(String id, String label, List<Group> groups) {
            this.id = text(id); this.label = text(label).trim();
            Map<String, Group> unique = new LinkedHashMap<>();
            if (groups != null) for (Group group : groups)
                if (group != null && !group.key.isEmpty() && !group.key.equals(CATEGORY)
                        && !group.options.isEmpty()) unique.putIfAbsent(group.key, group);
            this.groups = List.copyOf(unique.values());
        }
    }

    private final List<Category> categories;
    private final Group categoryGroup;
    private final boolean complete;

    public AiDramaCatalog(List<Category> categories) {
        this(categories, true);
    }

    public AiDramaCatalog(List<Category> categories, boolean complete) {
        this.complete = complete;
        Map<String, Category> unique = new LinkedHashMap<>();
        if (categories != null) for (Category category : categories)
            if (category != null && !category.id.isEmpty() && !category.label.isEmpty()) unique.putIfAbsent(category.id, category);
        this.categories = List.copyOf(unique.values());
        categoryGroup = new Group(CATEGORY, "类型", "", this.categories.stream()
                .map(category -> new Option(category.label, category.id)).toList());
    }

    public List<Category> categories() { return categories; }
    public boolean isEmpty() { return categories.isEmpty(); }
    public boolean complete() { return complete; }
    public Category category(String id) {
        return categories.stream().filter(category -> category.id.equals(id)).findFirst().orElse(null);
    }
    public List<Group> groups(State state) {
        if (isEmpty() || state == null) return List.of();
        Category category = category(state.categoryId());
        if (category == null) return List.of();
        List<Group> result = new ArrayList<>(); result.add(categoryGroup); result.addAll(category.groups);
        return List.copyOf(result);
    }

    /** Saved choices are accepted only after the same source scope supplies their current declaration. */
    public static final class State {
        private final AiDramaCatalog catalog;
        private final String scope;
        private String categoryId;
        private final Map<String, String> values = new LinkedHashMap<>();
        // Names of saved choices the source no longer has (restore), "" for one saved without: by 3.8.1, which kept ids only.
        private final List<String> missing = new ArrayList<>();

        public State(AiDramaCatalog catalog, String scope) {
            this.catalog = Objects.requireNonNull(catalog); this.scope = text(scope);
            categoryId = catalog.isEmpty() ? "" : catalog.categories.get(0).id;
            defaults();
        }
        public String categoryId() { return categoryId; }
        public String value(String key) { return CATEGORY.equals(key) ? categoryId : values.getOrDefault(key, ""); }
        public Map<String, String> extend() { return Collections.unmodifiableMap(new LinkedHashMap<>(values)); }
        public List<Group> groups() { return catalog.groups(this); }
        public List<String> missing() { return List.copyOf(missing); }
        /** The names of what is missing, never an id: 求生 · 最新. */
        public String missingLabels() { return missing.stream().filter(name -> !name.isEmpty()).collect(Collectors.joining(" · ")); }

        /** Whether anything but the type and the sort is off its first choice. */
        public boolean narrowed() {
            Category category = catalog.category(categoryId);
            if (category != null) for (Group group : category.groups)
                if (!SORT.equals(group.key) && !value(group.key).equals(group.defaultValue())) return true;
            return false;
        }

        /** The names of the choices that are off their first one: 玄幻 · 最新. */
        public String labels() {
            return String.join(" · ", off().values());
        }

        private Map<String, String> off() {
            Map<String, String> result = new LinkedHashMap<>();
            Category category = catalog.category(categoryId);
            if (category != null) for (Group group : category.groups) {
                Option option = value(group.key).equals(group.defaultValue()) ? null : group.option(value(group.key));
                if (option != null) result.put(group.key, option.label);
            }
            return result;
        }

        public boolean select(String key, String value) {
            if (CATEGORY.equals(key)) {
                Category next = catalog.category(value), previous = catalog.category(categoryId);
                if (next == null || categoryId.equals(value)) return false;
                Map<String, Option> compatible = new LinkedHashMap<>();
                if (previous != null) for (Group group : previous.groups) {
                    Option option = group.option(values.get(group.key));
                    if (option != null) compatible.put(group.key, option);
                }
                categoryId = value; defaults();
                for (Group group : next.groups) {
                    Option old = compatible.get(group.key), match = old == null ? null : group.option(old.value);
                    if (match != null && match.label.equals(old.label)) values.put(group.key, match.value);
                }
                return true;
            }
            Category category = catalog.category(categoryId);
            if (category == null) return false;
            Group group = category.groups.stream().filter(item -> item.key.equals(key)).findFirst().orElse(null);
            if (group == null || group.option(value) == null || value.equals(values.get(key))) return false;
            // 题材 and 排序 are independent: 最新 within a topic is served by the native feed
            // narrowed to that topic's category ids (2026-10-23; they used to reset each other).
            values.put(key, value);
            return true;
        }

        private void defaults() {
            values.clear();
            Category category = catalog.category(categoryId);
            if (category != null) for (Group group : category.groups) values.put(group.key, group.defaultValue());
        }
        public State snapshot() {
            State copy = new State(catalog, scope);
            copy.categoryId = categoryId; copy.values.clear(); copy.values.putAll(values); copy.missing.addAll(missing);
            return copy;
        }
        public String serialize() {
            JsonObject json = new JsonObject(), extend = new JsonObject();
            json.addProperty("scope", scope); json.addProperty("category", categoryId);
            values.forEach(extend::addProperty); json.add("extend", extend);
            // The names beside the ids: a source that numbers its topics anew still has 求生 under another id.
            Category category = catalog.category(categoryId);
            if (category != null) json.addProperty(TYPE_NAME, category.label);
            JsonObject names = new JsonObject();
            off().forEach(names::addProperty); json.add(NAMES, names);
            return json.toString();
        }
        public void restore(String saved) {
            if (saved == null || saved.isEmpty() || scope.isEmpty()) return;
            try {
                JsonElement parsed = JsonParser.parseString(saved);
                if (!parsed.isJsonObject()) return;
                JsonObject json = parsed.getAsJsonObject();
                if (!scope.equals(string(json.get("scope")))) return;
                String restored = string(json.get("category")), typeName = string(json.get(TYPE_NAME));
                if (restored == null || restored.isEmpty()) return;
                Option type = typeName == null ? null : catalog.categoryGroup.named(typeName);
                if (type == null) type = catalog.categoryGroup.option(restored);
                if (type == null) { missing.add(text(typeName)); return; }
                categoryId = type.value; defaults();
                JsonElement extend = json.get("extend");
                if (extend == null || !extend.isJsonObject()) return;
                JsonObject names = json.get(NAMES) != null && json.get(NAMES).isJsonObject() ? json.getAsJsonObject(NAMES) : null;
                Category category = catalog.category(categoryId);
                for (var entry : extend.getAsJsonObject().entrySet()) {
                    String value = string(entry.getValue()), name = names == null ? null : string(names.get(entry.getKey()));
                    if (value == null || CATEGORY.equals(entry.getKey())) continue;
                    Group group = category.groups.stream().filter(item -> item.key.equals(entry.getKey())).findFirst().orElse(null);
                    Option option = group == null ? null : group.option(value);
                    // An id that stands for another topic now is not the one that was picked.
                    if (group != null && name != null && (option == null || !option.label.equals(name))) option = group.named(name);
                    if (option != null) values.put(entry.getKey(), option.value);
                    else if (!value.isEmpty() && (names == null || name != null)) missing.add(text(name));
                }
            } catch (RuntimeException ignored) { /* Damaged or obsolete choices retain real defaults. */ }
        }
    }

    /** A saved selection reduced to its type (category), for when it shows nothing; topic and sort fall back to their defaults. */
    public static String typeOnly(String saved) {
        if (saved == null || saved.isEmpty()) return "";
        try {
            JsonElement parsed = JsonParser.parseString(saved);
            if (!parsed.isJsonObject()) return "";
            JsonObject json = parsed.getAsJsonObject();
            json.remove("extend"); json.remove(NAMES);
            return json.toString();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static final String TYPE_NAME = "type", NAMES = "names";

    /** Whether a saved selection holds more than its type and sort: only then can it leave the tab without cards. */
    public static boolean narrows(String saved) {
        JsonObject json = object(saved);
        if (json == null) return false;
        if (json.get(NAMES) != null && json.get(NAMES).isJsonObject())
            return json.getAsJsonObject(NAMES).keySet().stream().anyMatch(key -> !SORT.equals(key));
        JsonElement extend = json.get("extend");
        if (extend == null || !extend.isJsonObject()) return false;
        for (var entry : extend.getAsJsonObject().entrySet()) {
            String value = string(entry.getValue());
            if (value != null && !value.isEmpty() && !SORT.equals(entry.getKey())) return true;
        }
        return false;
    }

    /** The names of what a saved selection narrows by, before its source has answered; empty in one saved without names. */
    public static String labels(String saved) {
        JsonObject json = object(saved);
        if (json == null || json.get(NAMES) == null || !json.get(NAMES).isJsonObject()) return "";
        List<String> names = new ArrayList<>();
        for (var entry : json.getAsJsonObject(NAMES).entrySet()) if (string(entry.getValue()) != null) names.add(string(entry.getValue()));
        return String.join(" · ", names);
    }

    /** Whether a selection was saved under this scope. */
    public static boolean from(String saved, String scope) {
        JsonObject json = object(saved);
        return json != null && !scope.isEmpty() && scope.equals(string(json.get("scope")));
    }

    /** A selection saved for the same source under the scope used until 3.8.1; empty for another source's. */
    static String rescoped(String saved, String before, String scope) {
        JsonObject json = object(saved);
        if (json == null || before.isEmpty() || !before.equals(string(json.get("scope")))) return "";
        json.addProperty("scope", scope);
        return json.toString();
    }

    private static JsonObject object(String saved) {
        if (saved == null || saved.isEmpty()) return null;
        try {
            JsonElement parsed = JsonParser.parseString(saved);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (RuntimeException damaged) {
            return null;
        }
    }

    private static String string(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }
    private static String text(String value) { return value == null ? "" : value; }
}
