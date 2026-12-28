package com.fongmi.android.tv.bean;

import androidx.room.InvalidationTracker;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.db.dao.DeviceDao;
import com.fongmi.android.tv.db.dao.HistoryDao;
import com.fongmi.android.tv.db.dao.KeepDao;
import com.fongmi.android.tv.db.dao.LiveDao;
import com.fongmi.android.tv.db.dao.SiteDao;
import com.fongmi.android.tv.db.dao.TrackDao;
import com.fongmi.android.tv.playback.vod.VodHistoryPolicy;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** A history is read, made and brought together with others within the configuration it is of, whichever is in use then. */
public class HistoryConfigTest {

    private final List<History> rows = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        database(new Database());
    }

    @After
    public void tearDown() throws Exception {
        database(null);
        VodConfig.get().config(null);
        sites(null);
    }

    private static void database(AppDatabase database) throws Exception {
        Field instance = AppDatabase.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, database);
    }

    private static void inUse(int cid) throws Exception {
        Config config = new Config();
        config.setId(cid);
        VodConfig.get().config(config);
        sites(new ArrayList<>(List.of(Site.get("site", ""), Site.get("other", ""))));
    }

    private static void sites(List<Site> items) throws Exception {
        Field sites = VodConfig.class.getDeclaredField("sites");
        sites.setAccessible(true);
        sites.set(VodConfig.get(), items);
    }

    private History row(String site, int cid) {
        History row = new History();
        row.setKey(site + "@@@id@@@" + cid);
        row.setCid(cid);
        row.setVodName("QA");
        row.setVodFlag("线路一");
        row.setPosition(600_000);
        row.setDuration(2_400_000);
        return row;
    }

    @Test
    public void anotherSourcesRowOfTheSameConfigurationIsTakenIn() throws Exception {
        inUse(1);
        rows.add(row("other", 1));
        rows.add(row("other", 2));
        row("site", 1).merge();
        assertEquals("the other configuration's stays", List.of("other@@@id@@@2"), rows.stream().map(History::getKey).toList());
    }

    /** A film left after a phone had put another configuration in place: that one's history of the title was deleted. */
    @Test
    public void theRowsOfTheConfigurationPutInPlaceMeanwhileStay() throws Exception {
        inUse(2);
        rows.add(row("other", 1));
        rows.add(row("other", 2));
        row("site", 1).merge();
        // What kind of source it was of cannot be told by now, so it is put aside and not deleted.
        assertEquals(List.of("other@@@id@@@2"), rows.stream().filter(row -> !row.isAside()).map(History::getKey).toList());
    }

    @Test
    public void aRowIsNotTakenInByItself() throws Exception {
        inUse(1);
        rows.add(row("site", 1));
        row("site", 1).merge();
        assertEquals(1, rows.size());
    }

    /** The page keeps its configuration's number when another is put in place, and its title is looked up by it. */
    @Test
    public void aTitlesHistoryIsFoundInItsOwnConfiguration() throws Exception {
        inUse(2);
        rows.add(row("site", 1));
        History found = new VodHistoryPolicy().findOrCreate("site@@@id@@@1", 1, null, title());
        assertTrue("A new one was made", rows.get(0) == found);
    }

    /** A new one goes on where the title was left at another source of the same configuration, no other's. */
    @Test
    public void aTitlesNewHistoryIsOfItsOwnConfiguration() throws Exception {
        inUse(2);
        rows.add(row("other", 1));
        rows.get(0).setVodRemarks("第2集");
        rows.add(row("other", 2));
        rows.get(1).setVodRemarks("第3集");
        History made = new VodHistoryPolicy().findOrCreate("site@@@id@@@1", 1, null, title());
        assertEquals(1, made.getCid());
        assertEquals("site@@@id@@@1", made.getKey());
        assertEquals("第2集", made.getVodRemarks());
        assertEquals(600_000, made.getPosition());
    }

    private static Vod title() {
        Flag flag = new Flag("线路一");
        for (int i = 1; i <= 3; i++) flag.getEpisodes().add(Episode.create("第" + i + "集", "线路一/" + i));
        Vod vod = new Vod() {
            @Override public String getName() { return "QA"; }
        };
        vod.getFlags().add(flag);
        return vod;
    }

    @Test
    public void aRowWithoutALineHasNoneInsteadOfNull() {
        History row = new com.google.gson.Gson().fromJson("{\"key\":\"a@@@1@@@1\",\"vodName\":\"QA\"}", History.class);
        assertEquals("", row.getVodFlag());
        assertEquals("", row.getFlag().getFlag());
    }

    private final class Rows extends HistoryDao {
        @Override public List<History> findAll() { return rows; }
        @Override public List<History> find(int cid, long createTime) { return rows.stream().filter(row -> row.getCid() == cid).toList(); }
        @Override public History find(int cid, String key) { return rows.stream().filter(row -> row.getCid() == cid && row.getKey().equals(key)).findFirst().orElse(null); }
        @Override public List<History> findByName(int cid, String vodName) { return rows.stream().filter(row -> row.getCid() == cid && row.getVodName().equals(vodName)).toList(); }
        @Override public List<History> findElsewhere(int cid, String vodName, long createTime) { return rows.stream().filter(row -> row.getCid() != cid && row.getCreateTime() >= createTime && row.getVodName() != null && row.getVodName().contains(vodName)).toList(); }
        @Override public void delete(int cid, String key) { rows.removeIf(row -> row.getCid() == cid && row.getKey().equals(key)); }
        @Override public void delete(int cid) { rows.removeIf(row -> row.getCid() == cid); }
        @Override public void delete() { rows.clear(); }
        @Override public Long insert(History item) { if (rows.stream().anyMatch(row -> row.getKey().equals(item.getKey()))) return -1L; rows.add(item); return 1L; }
        @Override public List<Long> insert(List<History> items) { rows.addAll(items); return List.of(); }
        @Override public void update(History item) {}
        @Override public void update(List<History> items) {}
    }

    private static final class Tracks extends TrackDao {
        @Override public List<Track> find(String key) { return List.of(); }
        @Override public Long insert(Track item) { return 1L; }
        @Override public List<Long> insert(List<Track> items) { return List.of(); }
        @Override public void update(Track item) {}
        @Override public void update(List<Track> items) {}
        @Override public void delete(String key) {}
    }

    private final class Database extends AppDatabase {
        private final HistoryDao histories = new Rows();
        private final TrackDao tracks = new Tracks();
        @Override public HistoryDao getHistoryDao() { return histories; }
        @Override public TrackDao getTrackDao() { return tracks; }
        @Override public KeepDao getKeepDao() { return null; }
        @Override public SiteDao getSiteDao() { return null; }
        @Override public LiveDao getLiveDao() { return null; }
        @Override public ConfigDao getConfigDao() { return null; }
        @Override public DeviceDao getDeviceDao() { return null; }
        @Override protected InvalidationTracker createInvalidationTracker() { return null; }
        @Override public void clearAllTables() {}
    }
}
