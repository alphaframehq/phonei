package com.phonei.app;

import java.io.IOException;
import java.net.*;
import java.util.*;
import javax.net.SocketFactory;
import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.Response;

/** Tests the real OkHttp route selection; all resolutions and dial attempts are synthetic. */
public final class ResearchTransportTest {
    private static final String HOST = "reader.example.org";
    private static final String URL = "https://" + HOST + "/page";
    private static int checks;

    public static void main(String[] args) throws Exception {
        InetAddress good = v4(8, 8, 8, 8);
        InetAddress local = v4(10, 0, 0, 1);

        Fixture valid = new Fixture(Collections.singletonList(good));
        Call call = ResearchTransport.create(URL, valid, valid.dialer);
        check(call.request().url().host().equals(HOST));
        check(call.request().header("Accept-Encoding").equals("identity"));
        check(call.request().header("Authorization") == null);
        check(call.request().header("Cookie") == null);
        failExecute(call);
        check(valid.names.equals(Collections.singletonList(HOST)));
        check(valid.connected.size() == 1);
        check(valid.connected.get(0).getPort() == 443);
        check(!valid.connected.get(0).isUnresolved());
        check(valid.connected.get(0).getAddress().equals(good));

        deny(Collections.singletonList(local));
        deny(Arrays.asList(good, local));
        deny(Collections.emptyList());
        deny(null);
        deny(Arrays.asList(good, null));

        Fixture down = new Fixture(Collections.singletonList(good));
        down.failResolution = true;
        failExecute(ResearchTransport.create(URL, down, down.dialer));
        check(down.names.equals(Collections.singletonList(HOST)));
        check(down.connected.isEmpty());

        for (String address : Arrays.asList(
                "http://reader.example.org/", "https://127.0.0.1/",
                "https://[::1]/", "https://2130706433/", "https://reader.123/",
                "https://localhost/", "https://reader.example.org:8443/",
                "https://user@reader.example.org/", "https://reader.example.org./",
                "https://reader.example.org/a\u202eb", "https://reader.example.org/a\u2067b")) {
            Fixture blocked = new Fixture(Collections.singletonList(good));
            try {
                ResearchTransport.create(address, blocked, blocked.dialer);
                throw new AssertionError("Unsafe URL reached connector construction");
            } catch (IOException expected) {
                check(blocked.names.isEmpty());
                check(blocked.connected.isEmpty());
            }
        }

        System.out.println(checks + " research transport route checks passed (no network)");
    }

    private static void deny(List<InetAddress> addresses) throws Exception {
        Fixture fixture = new Fixture(addresses);
        failExecute(ResearchTransport.create(URL, fixture, fixture.dialer));
        check(fixture.names.equals(Collections.singletonList(HOST)));
        check(fixture.connected.isEmpty());
    }

    private static void failExecute(Call call) throws Exception {
        try (Response ignored = call.execute()) {
            throw new AssertionError("Synthetic socket must never return an HTTP response");
        } catch (IOException expected) {
            checks++;
        }
    }

    private static InetAddress v4(int a, int b, int c, int d) throws Exception {
        return InetAddress.getByAddress(new byte[]{(byte)a, (byte)b, (byte)c, (byte)d});
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError("Route check " + (checks + 1) + " failed");
        checks++;
    }

    private static final class Fixture implements Dns {
        final List<InetAddress> addresses;
        final List<String> names = new ArrayList<>();
        final List<InetSocketAddress> connected = new ArrayList<>();
        boolean failResolution;

        Fixture(List<InetAddress> addresses) { this.addresses = addresses; }

        @Override public List<InetAddress> lookup(String host) throws UnknownHostException {
            names.add(host);
            if (failResolution || !HOST.equals(host)) throw new UnknownHostException();
            return addresses;
        }

        // The real route selector calls this socket factory; connect records the resolved
        // socket address and fails before any operating-system connection can be made.
        final SocketFactory dialer = new SocketFactory() {
            @Override public Socket createSocket() {
                return new Socket() {
                    @Override public void setSoTimeout(int timeout) {}
                    @Override public void connect(SocketAddress endpoint, int timeout) throws IOException {
                        if (!(endpoint instanceof InetSocketAddress)) throw new AssertionError("Unexpected socket address");
                        connected.add((InetSocketAddress) endpoint);
                        throw new IOException("Synthetic dial stopped");
                    }
                    @Override public void connect(SocketAddress endpoint) throws IOException { connect(endpoint, 0); }
                    @Override public synchronized void close() {}
                };
            }

            @Override public Socket createSocket(String host, int port) { throw new AssertionError("Hostname dial"); }
            @Override public Socket createSocket(String host, int port, InetAddress local, int lp) { throw new AssertionError("Hostname dial"); }
            @Override public Socket createSocket(InetAddress host, int port) { throw new AssertionError("Unexpected dial overload"); }
            @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int lp) { throw new AssertionError("Unexpected dial overload"); }
        };
    }
}
