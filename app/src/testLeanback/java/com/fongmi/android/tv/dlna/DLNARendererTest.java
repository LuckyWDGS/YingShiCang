package com.fongmi.android.tv.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.jupnp.UpnpServiceImpl;
import org.jupnp.binding.annotations.AnnotationLocalServiceBinder;
import org.jupnp.model.DefaultServiceManager;
import org.jupnp.model.Namespace;
import org.jupnp.model.gena.CancelReason;
import org.jupnp.model.gena.LocalGENASubscription;
import org.jupnp.model.meta.DeviceDetails;
import org.jupnp.model.meta.DeviceIdentity;
import org.jupnp.model.meta.LocalDevice;
import org.jupnp.model.meta.LocalService;
import org.jupnp.model.types.UDADeviceType;
import org.jupnp.model.types.UDAServiceType;
import org.jupnp.model.types.UDN;
import org.jupnp.model.types.UnsignedIntegerFourBytes;
import org.jupnp.protocol.ProtocolFactory;
import org.jupnp.registry.Registry;
import org.jupnp.support.avtransport.lastchange.AVTransportLastChangeParser;
import org.jupnp.support.connectionmanager.ConnectionManagerService;
import org.jupnp.support.lastchange.LastChangeAwareServiceManager;
import org.jupnp.support.renderingcontrol.lastchange.RenderingControlLastChangeParser;
import org.jupnp.transport.Router;
import org.jupnp.transport.RouterImpl;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The TV's casting services behind jUPnP itself and the app's HTTP server, asked the way a phone asks them. What needs
 * a running app (playing, the volume, discovery) is not reached here.
 */
public class DLNARendererTest {

    private static final String SAX_DRIVER = "org.xml.sax.driver";

    private final DLNAAvTransportImpl transport = new DLNAAvTransportImpl(null);
    private final String saxDriver = System.getProperty(SAX_DRIVER);
    private SocketHttpStreamServer server;
    private UpnpServiceImpl upnp;
    private LocalDevice device;

    @Before
    public void start() throws Exception {
        upnp = new UpnpServiceImpl(new DLNAServiceConfiguration()) {
            @Override
            protected Router createRouter(ProtocolFactory protocolFactory, Registry registry) {
                return new RouterImpl(getConfiguration(), protocolFactory) {
                    @Override
                    public boolean enable() {
                        return true;
                    }
                };
            }
        };
        upnp.startup();
        device = new LocalDevice(new DeviceIdentity(new UDN("tv")), new UDADeviceType("MediaRenderer", 1), new DeviceDetails("客厅电视"), new LocalService[]{avTransport(), connectionManager(), renderingControl()});
        upnp.getRegistry().addDevice(device);
        server = new SocketHttpStreamServer(new SocketHttpStreamServer.Configuration(0));
        server.init(InetAddress.getLoopbackAddress(), upnp.getRouter());
        Thread loop = new Thread(server);
        loop.setDaemon(true);
        loop.start();
    }

    @After
    public void stop() {
        server.stop();
        upnp.shutdown();
        if (saxDriver == null) System.clearProperty(SAX_DRIVER);
        else System.setProperty(SAX_DRIVER, saxDriver);
    }

    @Test
    public void describesItselfAndItsServices() throws Exception {
        String description = get(namespace().getDescriptorPath(device));
        assertTrue(description, description.startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(description, description.contains("<friendlyName>客厅电视</friendlyName>"));
        assertTrue(description, description.contains("urn:schemas-upnp-org:device:MediaRenderer:1"));
        for (String type : new String[]{"AVTransport", "ConnectionManager", "RenderingControl"}) {
            assertTrue(type, description.contains("urn:schemas-upnp-org:service:" + type + ":1"));
        }
        String service = get(namespace().getDescriptorPath(service("AVTransport")));
        for (String action : new String[]{"SetAVTransportURI", "Play", "Pause", "Seek", "Stop", "GetPositionInfo", "GetTransportInfo"}) {
            assertTrue(action, service.contains("<name>" + action + "</name>"));
        }
    }

    @Test
    public void answersWhatAPhoneAsksWhilePlaying() throws Exception {
        assertAnswer("NO_MEDIA_PRESENT", "CurrentTransportState", action("GetTransportInfo", ""));
        transport.fireStateChange(RenderState.PLAYING);
        transport.updatePositionCache(61_000, 3_600_000, 1f);
        assertAnswer("PLAYING", "CurrentTransportState", action("GetTransportInfo", ""));
        String position = action("GetPositionInfo", "");
        assertAnswer("00:01:01", "RelTime", position);
        assertAnswer("01:00:00", "TrackDuration", position);
    }

    /** A subscription starts with an event of the whole state, and jUPnP refuses it (500) over one value it does not take. */
    @Test
    public void aPhoneSubscribesWhileSomethingPlays() throws Exception {
        assertSubscribed("NO_MEDIA_PRESENT", "1");
        cast("http://192.168.1.5:8080/a.mp4?id=1&t=2", 1f);
        assertSubscribed("PLAYING", "1");
        assertTrue(state(), state().contains("<AVTransportURI val=\"http://192.168.1.5:8080/a.mp4?id=1&#38;t=2\"/>"));
    }

    /** UPnP writes a speed as a whole number or a fraction. */
    @Test
    public void theSpeedIsAWholeNumberOrAFraction() throws Exception {
        String[] texts = {"1/10", "1/2", "4/5", "1", "6/5", "3/2", "2", "5/2", "5"};
        float[] speeds = {0.1f, 0.5f, 0.8f, 1f, 1.2f, 1.5f, 2f, 2.5f, 5f};
        for (int i = 0; i < speeds.length; i++) {
            cast("http://192.168.1.5:8080/a.mp4", speeds[i]);
            assertAnswer(texts[i], "CurrentSpeed", action("GetTransportInfo", ""));
            assertSubscribed("PLAYING", texts[i]);
        }
    }

    /** Such addresses play, only java.net.URI refuses them. */
    @Test
    public void aPhoneSubscribesWhateverTheAddress() throws Exception {
        for (String address : new String[]{"http://192.168.1.5:8080/第 1 集.mp4", "http://cdn.example.com/a.m3u8?sign=a|b", "http://cdn.example.com/a.m3u8?q={\"x\":1}&p=100%"}) {
            cast(address, 1f);
            assertSubscribed("PLAYING", "1");
            assertTrue(address, action("GetMediaInfo", "").contains("<CurrentURI>" + address.replace("&", "&amp;")));
        }
    }

    /** jUPnP drops a state that comes within 200 ms of an event or of the subscription; a start or a seek at home is that fast. */
    @Test
    public void aPhoneHearsTheStateThingsEndUpIn() throws Exception {
        Phone phone = new Phone();
        transport.fireStateChange(RenderState.PREPARING);
        transport.fireStateChange(RenderState.PLAYING);
        phone.assertHears("PLAYING");
        transport.fireStateChange(RenderState.PREPARING);
        phone.assertHears("TRANSITIONING");
        transport.fireStateChange(RenderState.PLAYING);
        phone.assertHears("PLAYING");
    }

    /** The player reports one start several times. */
    @Test
    public void aPhoneHearsAStateOnce() throws Exception {
        Phone phone = new Phone();
        transport.fireStateChange(RenderState.PLAYING);
        transport.fireStateChange(RenderState.PLAYING);
        phone.assertHears("PLAYING");
        transport.fireStateChange(RenderState.PLAYING);
        assertNull(phone.heard.poll(500, TimeUnit.MILLISECONDS));
    }

    /** The second phone starts with a state so short that the first one is not told of it. */
    @Test
    public void aPhoneThatComesInBetweenHearsHowItWentOn() throws Exception {
        Phone first = new Phone();
        transport.fireStateChange(RenderState.PLAYING);
        first.assertHears("PLAYING");
        transport.fireStateChange(RenderState.PREPARING);
        Phone second = new Phone();
        assertEquals("TRANSITIONING", second.state());
        transport.fireStateChange(RenderState.PLAYING);
        second.assertHears("PLAYING");
    }

    @Test
    public void seekTakesTimesAndIgnoresOtherUnits() throws Exception {
        assertTrue(action("Seek", "<Unit>REL_TIME</Unit><Target>00:01:30</Target>").startsWith("HTTP/1.1 200 OK\r\n"));
        assertEquals(90_000, transport.takeSeekMs(""));
        assertTrue(action("Seek", "<Unit>X_DLNA_REL_BYTE</Unit><Target>5</Target>").startsWith("HTTP/1.1 200 OK\r\n"));
        assertEquals(-1, transport.takeSeekMs(""));
    }

    /** The place a phone names before the page starts the film goes with that film, not with the one after it. */
    @Test
    public void aSeekIsForTheFilmThatWasCast() throws Exception {
        String film = "http://192.168.1.5:8080/a.mp4";
        String next = "http://192.168.1.5:8080/b.mp4";
        transport.setNextAVTransportURI(new UnsignedIntegerFourBytes(0), film, "");
        transport.popNext();
        action("Seek", "<Unit>REL_TIME</Unit><Target>00:01:30</Target>");
        assertEquals(-1, transport.takeSeekMs(next));
        assertEquals(90_000, transport.takeSeekMs(film));
        action("Seek", "<Unit>ABS_TIME</Unit><Target>00:02:00</Target>");
        transport.setNextAVTransportURI(new UnsignedIntegerFourBytes(0), next, "");
        transport.popNext();
        assertEquals(-1, transport.takeSeekMs(next));
    }

    /** A page in a browser at home reaches the TV under a name of its own (DNS rebinding); a casting app by address. */
    @Test
    public void onlyAnAddressIsServedAsHost() throws Exception {
        URI path = namespace().getDescriptorPath(device);
        assertTrue(send("GET " + path + " HTTP/1.1\r\nHOST: tv.example.com\r\n\r\n").startsWith("HTTP/1.1 400 "));
        assertTrue(send("GET " + path + " HTTP/1.1\r\nHOST: 192.168.1.20:49152\r\n\r\n").startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(send("GET " + path + " HTTP/1.1\r\nHOST: [fe80::1]:49152\r\n\r\n").startsWith("HTTP/1.1 200 OK\r\n"));
    }

    /** What is left on the service once the casting page plays an address; the page itself needs a running app. */
    private void cast(String address, float speed) {
        transport.setNextAVTransportURI(new UnsignedIntegerFourBytes(0), address, "");
        transport.popNext();
        transport.setDlnaActive(true);
        transport.fireStateChange(RenderState.PLAYING);
        transport.updatePositionCache(61_000, 3_600_000, speed);
    }

    private void assertSubscribed(String transportState, String speed) throws Exception {
        String reply = send("SUBSCRIBE " + namespace().getEventSubscriptionPath(service("AVTransport")) + " HTTP/1.1\r\nHOST: 127.0.0.1:" + server.getPort() + "\r\nCALLBACK: <http://127.0.0.1:9/events>\r\nNT: upnp:event\r\nTIMEOUT: Second-300\r\n\r\n");
        assertTrue(reply, reply.startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(reply, reply.toLowerCase(Locale.ROOT).contains("\r\nsid: uuid:"));
        assertTrue(state(), state().contains("<TransportState val=\"" + transportState + "\"/>"));
        assertTrue(state(), state().contains("<TransportPlaySpeed val=\"" + speed + "\"/>"));
    }

    /** A phone's subscription as jUPnP keeps it. What it lets through is kept here and not sent. */
    private class Phone extends LocalGENASubscription {

        private final BlockingQueue<String> heard = new LinkedBlockingQueue<>();

        private Phone() throws Exception {
            super(service("AVTransport"), 300, List.of(URI.create("http://127.0.0.1:9/events").toURL()));
            registerOnService();
        }

        private void assertHears(String expected) throws InterruptedException {
            String state;
            do {
                state = heard.poll(5, TimeUnit.SECONDS);
            } while (state != null && !state.equals(expected));
            assertEquals(expected, state);
        }

        private String state() {
            return getCurrentValues().get("LastChange").toString().replaceAll("(?s).*<TransportState val=\"(\\w+)\".*", "$1");
        }

        @Override
        public void established() {
        }

        @Override
        public void eventReceived() {
            heard.add(state());
        }

        @Override
        public void ended(CancelReason reason) {
        }
    }

    /** What a subscription's first event says. */
    private String state() throws Exception {
        return service("AVTransport").getManager().getCurrentState().iterator().next().toString();
    }

    private void assertAnswer(String value, String name, String reply) {
        assertTrue(reply, reply.startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(reply, reply.contains("<" + name + ">" + value + "</" + name + ">"));
    }

    private Namespace namespace() {
        return upnp.getConfiguration().getNamespace();
    }

    private LocalService<?> service(String type) {
        return device.findService(new UDAServiceType(type, 1));
    }

    private String get(URI path) throws IOException {
        return send("GET " + path + " HTTP/1.1\r\nHOST: 127.0.0.1:" + server.getPort() + "\r\n\r\n");
    }

    private String action(String name, String arguments) throws IOException {
        String type = "urn:schemas-upnp-org:service:AVTransport:1";
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\" xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><u:" + name + " xmlns:u=\"" + type + "\"><InstanceID>0</InstanceID>" + arguments + "</u:" + name + "></s:Body></s:Envelope>";
        return send("POST " + namespace().getControlPath(service("AVTransport")) + " HTTP/1.1\r\nHOST: 127.0.0.1:" + server.getPort() + "\r\nCONTENT-TYPE: text/xml; charset=\"utf-8\"\r\nSOAPACTION: \"" + type + "#" + name + "\"\r\nContent-Length: " + body.length() + "\r\n\r\n" + body);
    }

    private String send(String request) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.getPort())) {
            socket.setSoTimeout(15_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @SuppressWarnings("unchecked")
    private LocalService<DLNAAvTransportImpl> avTransport() {
        LocalService<DLNAAvTransportImpl> service = new AnnotationLocalServiceBinder().read(DLNAAvTransportImpl.class);
        service.setManager(new LastChangeAwareServiceManager<>(service, new AVTransportLastChangeParser()) {
            @Override
            protected DLNAAvTransportImpl createServiceInstance() {
                return transport;
            }
        });
        return service;
    }

    @SuppressWarnings("unchecked")
    private LocalService<ConnectionManagerService> connectionManager() {
        LocalService<ConnectionManagerService> service = new AnnotationLocalServiceBinder().read(ConnectionManagerService.class);
        service.setManager(new DefaultServiceManager<>(service, ConnectionManagerService.class));
        return service;
    }

    @SuppressWarnings("unchecked")
    private LocalService<DLNARenderingControlImpl> renderingControl() {
        LocalService<DLNARenderingControlImpl> service = new AnnotationLocalServiceBinder().read(DLNARenderingControlImpl.class);
        service.setManager(new LastChangeAwareServiceManager<>(service, new RenderingControlLastChangeParser()) {
            @Override
            protected DLNARenderingControlImpl createServiceInstance() {
                return new DLNARenderingControlImpl(null);
            }
        });
        return service;
    }
}
