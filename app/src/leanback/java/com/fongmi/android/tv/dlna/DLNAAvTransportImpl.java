package com.fongmi.android.tv.dlna;

import android.content.Context;
import android.content.Intent;

import androidx.media3.common.Player;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.ui.activity.CastActivity;
import com.fongmi.android.tv.utils.Task;
import com.google.common.math.IntMath;
import com.google.gson.reflect.TypeToken;

import org.jupnp.model.types.UnsignedIntegerFourBytes;
import org.jupnp.support.avtransport.AbstractAVTransportService;
import org.jupnp.support.avtransport.lastchange.AVTransportVariable;
import org.jupnp.support.contentdirectory.DIDLParser;
import org.jupnp.support.lastchange.LastChange;
import org.jupnp.support.model.DIDLContent;
import org.jupnp.support.model.DIDLObject;
import org.jupnp.support.model.DeviceCapabilities;
import org.jupnp.support.model.MediaInfo;
import org.jupnp.support.model.PlayMode;
import org.jupnp.support.model.PositionInfo;
import org.jupnp.support.model.RecordQualityMode;
import org.jupnp.support.model.SeekMode;
import org.jupnp.support.model.StorageMedium;
import org.jupnp.support.model.TransportAction;
import org.jupnp.support.model.TransportInfo;
import org.jupnp.support.model.TransportSettings;
import org.jupnp.support.model.TransportState;
import org.jupnp.support.model.TransportStatus;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class DLNAAvTransportImpl extends AbstractAVTransportService {

    // jUPnP sends a subscriber an event every 200 ms at most and drops what comes sooner, for good; a little over that.
    private static final long EVENT_GAP_MS = 250;

    private final Context context;
    private final CastSeek castSeek = new CastSeek();
    private final AtomicBoolean telling = new AtomicBoolean();

    private volatile PlayerManager player;
    private volatile PlayMode currentPlayMode = PlayMode.NORMAL;
    private volatile TransportState currentState = TransportState.NO_MEDIA_PRESENT;

    private volatile String nextURI = "";
    private volatile String currentURI = "";
    private volatile String nextMetaData = "";
    private volatile String currentMetaData = "";

    private volatile boolean dlnaActive;
    private volatile long cachedPosition = -1;
    private volatile long cachedDuration = -1;
    private volatile float cachedSpeed = 1f;
    private volatile long toldAt = now() - EVENT_GAP_MS;

    public DLNAAvTransportImpl(Context context) {
        this.context = context;
    }

    public void setPlayerManager(PlayerManager player) {
        this.player = player;
        if (player == null) reset();
    }

    public void setDlnaActive(boolean active) {
        this.dlnaActive = active;
    }

    public void reset() {
        nextURI = "";
        currentURI = "";
        nextMetaData = "";
        castSeek.film("");
        cachedPosition = -1;
        cachedDuration = -1;
        cachedSpeed = 1f;
        currentMetaData = "";
        currentPlayMode = PlayMode.NORMAL;
        fireStateChange(RenderState.IDLE);
    }

    // Called on the main thread; UPnP actions run on jUPnP threads and must not touch the player directly.
    public void updatePositionCache(long position, long duration, float speed) {
        cachedPosition = position;
        cachedDuration = duration;
        cachedSpeed = speed;
    }

    /** Where the film the page is about to start is to begin, when a phone has said so already; -1 otherwise. */
    public long takeSeekMs(String address) {
        return castSeek.take(address);
    }

    /** Goes to the place a phone asked for if there is one and the film is ready for it; whether so. On the main thread. */
    public boolean seekIfReady() {
        PlayerManager local = player;
        return local != null && dlnaActive && castSeek.go(local.getKey(), local::isReadyToSeek, local::seekTo);
    }

    @Override
    public UnsignedIntegerFourBytes[] getCurrentInstanceIds() {
        return new UnsignedIntegerFourBytes[]{getDefaultInstanceID()};
    }

    @Override
    public synchronized void setAVTransportURI(UnsignedIntegerFourBytes instanceId, String currentURI, String currentURIMetaData) {
        this.nextURI = "";
        this.nextMetaData = "";
        this.dlnaActive = false;
        this.currentURI = currentURI != null ? currentURI : "";
        this.castSeek.film(this.currentURI);
        this.currentMetaData = currentURIMetaData != null ? currentURIMetaData : "";
        startCastActivity(new CastAction(this.currentURI, this.currentMetaData, parseHeaders(this.currentMetaData)));
    }

    private Map<String, String> parseHeaders(String metaData) {
        try {
            DIDLContent content = new DIDLParser().parse(metaData);
            return content.getItems().stream().flatMap(item -> item.getProperties().stream()).filter(p -> p instanceof DIDLObject.Property.DC.DESCRIPTION).findFirst().map(p -> App.gson().<Map<String, String>>fromJson(p.getValue().toString(), TypeToken.getParameterized(Map.class, String.class, String.class).getType())).orElse(new HashMap<>());
        } catch (Exception ignored) {
            return new HashMap<>();
        }
    }

    @Override
    public synchronized void setNextAVTransportURI(UnsignedIntegerFourBytes instanceId, String nextURI, String nextURIMetaData) {
        this.nextURI = nextURI != null ? nextURI : "";
        this.nextMetaData = nextURIMetaData != null ? nextURIMetaData : "";
    }

    @Override
    public MediaInfo getMediaInfo(UnsignedIntegerFourBytes instanceId) {
        String nURI = nextURI.isEmpty() ? "" : nextURI;
        String nMeta = nextURI.isEmpty() ? "" : nextMetaData;
        String durStr = cachedDuration > 0 ? formatMs(cachedDuration) : "00:00:00";
        return new MediaInfo(currentURI, currentMetaData, nURI, nMeta, new UnsignedIntegerFourBytes(1), durStr, StorageMedium.NETWORK);
    }

    @Override
    public TransportInfo getTransportInfo(UnsignedIntegerFourBytes instanceId) {
        return new TransportInfo(currentState, TransportStatus.OK, dlnaActive ? speedText(cachedSpeed) : "1");
    }

    /** UPnP writes a speed as a whole number or a fraction: 1, 3/2. jUPnP refuses a subscription over any other text. */
    private String speedText(float speed) {
        int hundredths = Math.round(speed * 100);
        int divisor = IntMath.gcd(hundredths, 100);
        return divisor == 100 ? String.valueOf(hundredths / 100) : hundredths / divisor + "/" + 100 / divisor;
    }

    /**
     * What a subscription starts with. jUPnP makes a java.net.URI of the address cast and refuses the subscription when that
     * fails: a space or a | in it is enough, and such an address plays. The event then goes out without the address.
     */
    @Override
    public void appendCurrentState(LastChange lastChange, UnsignedIntegerFourBytes instanceId) throws Exception {
        toldAt = now();
        try {
            super.appendCurrentState(lastChange, instanceId);
        } catch (IllegalArgumentException refused) {
            TransportInfo transport = getTransportInfo(instanceId);
            PositionInfo position = getPositionInfo(instanceId);
            lastChange.setEventedValue(instanceId,
                    new AVTransportVariable.TransportState(transport.getCurrentTransportState()),
                    new AVTransportVariable.TransportStatus(transport.getCurrentTransportStatus()),
                    new AVTransportVariable.TransportPlaySpeed(transport.getCurrentSpeed()),
                    new AVTransportVariable.CurrentTransportActions(getCurrentTransportActions(instanceId)),
                    new AVTransportVariable.CurrentTrackDuration(position.getTrackDuration()),
                    new AVTransportVariable.CurrentTrackMetaData(position.getTrackMetaData()));
        }
    }

    @Override
    public PositionInfo getPositionInfo(UnsignedIntegerFourBytes instanceId) {
        long posMs = cachedPosition;
        long durMs = cachedDuration;
        if (posMs < 0) return new PositionInfo(1, currentMetaData, currentURI);
        String relTime = formatMs(posMs);
        String durStr = durMs > 0 ? formatMs(durMs) : "00:00:00";
        return new PositionInfo(1, durStr, currentMetaData, currentURI, relTime, relTime, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    public DeviceCapabilities getDeviceCapabilities(UnsignedIntegerFourBytes instanceId) {
        return new DeviceCapabilities(new StorageMedium[]{StorageMedium.NETWORK});
    }

    @Override
    public TransportSettings getTransportSettings(UnsignedIntegerFourBytes instanceId) {
        return new TransportSettings(currentPlayMode, RecordQualityMode.NOT_IMPLEMENTED);
    }

    @Override
    public void stop(UnsignedIntegerFourBytes instanceId) {
        castSeek.forget();
        fireStateChange(RenderState.STOPPED);
        App.post(() -> {
            if (player != null && dlnaActive) player.stop();
        });
    }

    @Override
    public void play(UnsignedIntegerFourBytes instanceId, String speed) {
        App.post(() -> {
            if (player == null || !dlnaActive) return;
            int state = player.getPlaybackState();
            if (!currentURI.isEmpty() && (state == Player.STATE_ENDED || state == Player.STATE_IDLE)) {
                startCastActivity(new CastAction(currentURI, currentMetaData, parseHeaders(currentMetaData)));
            } else {
                player.play();
            }
        });
    }

    @Override
    public void pause(UnsignedIntegerFourBytes instanceId) {
        App.post(() -> {
            if (player != null && dlnaActive) player.pause();
        });
    }

    @Override
    public void record(UnsignedIntegerFourBytes instanceId) {
        throw new UnsupportedOperationException("Recording not supported");
    }

    @Override
    public void seek(UnsignedIntegerFourBytes instanceId, String unit, String target) {
        if (!SeekMode.REL_TIME.toString().equals(unit) && !SeekMode.ABS_TIME.toString().equals(unit)) return;
        seekTo(parseTimeToMs(target));
    }

    private void seekTo(long ms) {
        castSeek.ask(ms);
        if (player != null) App.post(this::seekIfReady);
    }

    @Override
    public void next(UnsignedIntegerFourBytes instanceId) {
        if (!canNext()) return;
        CastAction action = popNext();
        if (action != null) startCastActivity(action);
    }

    @Override
    public void previous(UnsignedIntegerFourBytes instanceId) {
        seekTo(0);
    }

    @Override
    public void setPlayMode(UnsignedIntegerFourBytes instanceId, String newPlayMode) {
        boolean repeat = PlayMode.REPEAT_ONE.name().equals(newPlayMode);
        currentPlayMode = repeat ? PlayMode.REPEAT_ONE : PlayMode.NORMAL;
        App.post(() -> {
            if (player != null && dlnaActive) player.setRepeatOne(repeat);
        });
    }

    @Override
    public void setRecordQualityMode(UnsignedIntegerFourBytes instanceId, String newRecordQualityMode) {
        throw new UnsupportedOperationException("Recording not supported");
    }

    @Override
    protected TransportAction[] getCurrentTransportActions(UnsignedIntegerFourBytes instanceId) {
        return switch (currentState) {
            case PLAYING -> withNext(TransportAction.Pause, TransportAction.Stop, TransportAction.Seek);
            case PAUSED_PLAYBACK -> withNext(TransportAction.Play, TransportAction.Stop, TransportAction.Seek);
            default -> withNext(TransportAction.Play);
        };
    }

    private boolean canNext() {
        return dlnaActive && !currentURI.isEmpty() && hasNext();
    }

    private TransportAction[] withNext(TransportAction... actions) {
        if (!canNext()) return actions;
        TransportAction[] result = Arrays.copyOf(actions, actions.length + 1);
        result[actions.length] = TransportAction.Next;
        return result;
    }

    private void startCastActivity(CastAction action) {
        Intent intent = new Intent(context, CastActivity.class);
        intent.putExtra(CastAction.KEY_EXTRA, action);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }

    public boolean hasNext() {
        return !nextURI.isEmpty();
    }

    public synchronized CastAction popNext() {
        if (nextURI.isEmpty()) return null;
        currentURI = nextURI;
        currentMetaData = nextMetaData;
        nextURI = "";
        nextMetaData = "";
        castSeek.film(currentURI);
        return new CastAction(currentURI, currentMetaData, parseHeaders(currentMetaData));
    }

    public void fireStateChange(RenderState state) {
        TransportState changed = toTransportState(state);
        if (changed == currentState) return;
        currentState = changed;
        if (telling.compareAndSet(false, true)) tellStateIn(0);
    }

    private void tellStateIn(long delay) {
        Task.schedule(this::tellState, delay, TimeUnit.MILLISECONDS);
    }

    /**
     * Tells the phones the state of this moment, as soon as jUPnP lets an event through: told right away, a start or a seek
     * over within 200 ms left them at "loading" while the TV played. Only the scheduler's one thread fires, because firing
     * waits for the lock an action holds, and an action that fired itself would wait for the firing.
     */
    private void tellState() {
        long wait = toldAt + EVENT_GAP_MS - now();
        if (wait > 0) {
            tellStateIn(wait);
            return;
        }
        telling.set(false);
        // An event that reads like the last one is left out otherwise, but a phone that came in between needs it.
        getLastChange().reset();
        getLastChange().setEventedValue(AbstractAVTransportService.getDefaultInstanceID(), new AVTransportVariable.TransportState(currentState));
        getLastChange().fire(propertyChangeSupport);
        toldAt = now();
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private TransportState toTransportState(RenderState state) {
        return switch (state) {
            case PLAYING -> TransportState.PLAYING;
            case PAUSED -> TransportState.PAUSED_PLAYBACK;
            case STOPPED -> TransportState.STOPPED;
            case PREPARING -> TransportState.TRANSITIONING;
            default -> TransportState.NO_MEDIA_PRESENT;
        };
    }

    private long parseTimeToMs(String time) {
        try {
            String[] parts = time.split(":");
            if (parts.length != 3) return 0;
            int dot = parts[2].indexOf('.');
            long secs = Long.parseLong(dot >= 0 ? parts[2].substring(0, dot) : parts[2]);
            long frac = dot >= 0 ? Math.round(Double.parseDouble("0" + parts[2].substring(dot)) * 1000) : 0;
            return (Long.parseLong(parts[0]) * 3600 + Long.parseLong(parts[1]) * 60 + secs) * 1000 + frac;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String formatMs(long ms) {
        if (ms <= 0) return "00:00:00";
        long s = ms / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }
}
