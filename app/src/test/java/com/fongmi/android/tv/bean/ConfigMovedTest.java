package com.fongmi.android.tv.bean;

import androidx.room.InvalidationTracker;

import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.db.dao.DeviceDao;
import com.fongmi.android.tv.db.dao.HistoryDao;
import com.fongmi.android.tv.db.dao.KeepDao;
import com.fongmi.android.tv.db.dao.LiveDao;
import com.fongmi.android.tv.db.dao.SiteDao;
import com.fongmi.android.tv.db.dao.TrackDao;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** 修改 of the address in use: the row is only written once the new address has loaded. */
public class ConfigMovedTest {

    private final List<Config> written = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        database(new Database());
    }

    @After
    public void tearDown() throws Exception {
        database(null);
    }

    private static void database(AppDatabase database) throws Exception {
        Field instance = AppDatabase.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, database);
    }

    @Test
    public void theNewAddressIsUnderTheOldIdAndNothingIsWritten() {
        Config moved = Config.moved("http://qa/old", "http://qa/new", 0);
        assertEquals(7, moved.getId());
        assertEquals("http://qa/new", moved.getUrl());
        assertEquals("家", moved.getName());
        assertEquals(List.of(), written);
    }

    /** Only its name is new: the same address again, under the same id. */
    @Test
    public void aNewNameAloneIsNotWrittenEither() {
        Config moved = Config.moved("http://qa/old", "http://qa/old", 0).name("新名字");
        assertEquals(7, moved.getId());
        assertEquals("http://qa/old", moved.getUrl());
        assertEquals(List.of(), written);
    }

    @Test
    public void withNoRowToMoveItIsAnAddressTypedIn() {
        Config typed = Config.moved("", "http://qa/new", 0);
        assertEquals("http://qa/new", typed.getUrl());
        assertEquals(1, written.size());
    }

    /** Under this id the line of that address would be pushed out, and its history would belong to nothing. */
    @Test
    public void anAddressThatIsALineAlreadyIsThatLine() {
        Config taken = Config.moved("http://qa/old", "http://qa/taken", 0);
        assertEquals(9, taken.getId());
        assertEquals("http://qa/taken", taken.getUrl());
        assertEquals(List.of(), written);
    }

    private final class Rows extends ConfigDao {
        @Override public Config find(String url, int type) {
            if ("http://qa/taken".equals(url)) {
                Config other = Config.create(0).url(url).name("别人");
                other.setId(9);
                return other;
            }
            if (!"http://qa/old".equals(url) || type != 0) return null;
            Config row = Config.create(0).url(url).name("家");
            row.setId(7);
            return row;
        }
        @Override public List<Config> findAll() { return List.of(); }
        @Override public List<Config> findByType(int type) { return List.of(); }
        @Override public List<Config> findUrlByType(int type) { return List.of(); }
        @Override public Config findById(int id) { return null; }
        @Override public Config findOne(int type) { return null; }
        @Override public void delete(String url, int type) {}
        @Override public void delete(String url) {}
        @Override public Long insert(Config item) { written.add(item); return 8L; }
        @Override public List<Long> insert(List<Config> items) { written.addAll(items); return List.of(); }
        @Override public void update(Config item) { written.add(item); }
        @Override public void update(List<Config> items) { written.addAll(items); }
    }

    private final class Database extends AppDatabase {
        private final ConfigDao configs = new Rows();
        @Override public ConfigDao getConfigDao() { return configs; }
        @Override public HistoryDao getHistoryDao() { return null; }
        @Override public TrackDao getTrackDao() { return null; }
        @Override public KeepDao getKeepDao() { return null; }
        @Override public SiteDao getSiteDao() { return null; }
        @Override public LiveDao getLiveDao() { return null; }
        @Override public DeviceDao getDeviceDao() { return null; }
        @Override protected InvalidationTracker createInvalidationTracker() { return null; }
        @Override public void clearAllTables() {}
    }
}
