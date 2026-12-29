package com.phonei.app;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.net.SocketFactory;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.CookieJar;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Dedicated one-shot, direct HTTPS reader transport. No cross-request connection pool. */
final class ResearchTransport {
    private static final Pattern HOSTNAME = Pattern.compile(
        "(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");

    private ResearchTransport() {}

    static Call newCall(String address) throws IOException {
        return create(address, Dns.SYSTEM, null);
    }

    /** Shared production path with injectable resolver and dialer for no-network tests. */
    static Call create(String address, Dns resolver, SocketFactory dialer) throws IOException {
        if (address == null || !Command.safeWebUrl(address)) throw unavailable();
        URI uri = URI.create(address);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        // Numeric and bracketed literals must never bypass OkHttp's custom DNS hook.
        if (host.length() > 253 || !HOSTNAME.matcher(host).matches()) throw unavailable();

        final Request request;
        try {
            request = new Request.Builder().url(address).get()
                .header("Accept", "text/html,text/plain;q=0.9")
                .header("Accept-Encoding", "identity").build();
        } catch (IllegalArgumentException e) {
            throw unavailable();
        }
        if (!request.url().isHttps() || request.url().port() != 443
                || !request.url().host().equals(host)
                || !request.url().username().isEmpty() || !request.url().password().isEmpty())
            throw unavailable();

        ReviewedDns reviewedDns = new ReviewedDns(host, resolver);
        AtomicBoolean sent = new AtomicBoolean();
        OkHttpClient.Builder client = new OkHttpClient.Builder()
            .dns(reviewedDns)
            .proxy(Proxy.NO_PROXY)
            .proxyAuthenticator(Authenticator.NONE)
            .authenticator(Authenticator.NONE)
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .addNetworkInterceptor(chain -> {
                // The resolver already restricts sockets before connection. Also confirm the
                // connected peer, and reject automatic HTTP follow-ups before sending a request.
                if (!sent.compareAndSet(false, true) || chain.connection() == null
                        || !reviewedDns.isVetted(chain.connection().socket().getInetAddress()))
                    throw unavailable();
                return chain.proceed(chain.request());
            });
        // Only tests inject a socket factory. Normal TLS trust and hostname verification
        // are left at library/platform defaults in all cases.
        if (dialer != null) client.socketFactory(dialer);
        return client.build().newCall(request);
    }

    private static IOException unavailable() { return new IOException("Research source unavailable"); }

    private static final class ReviewedDns implements Dns {
        private final String host;
        private final Dns resolver;
        private List<InetAddress> vetted;

        ReviewedDns(String host, Dns resolver) {
            this.host = host;
            this.resolver = resolver;
        }

        @Override public synchronized List<InetAddress> lookup(String hostname) throws UnknownHostException {
            if (!host.equals(hostname)) throw denied();
            if (vetted != null) return vetted;
            List<InetAddress> resolved = resolver.lookup(hostname);
            if (resolved == null) throw denied();
            // Return the exact checked address objects to the HTTP route selector.
            // Do not connect by name again or silently discard a disallowed answer.
            List<InetAddress> snapshot = new ArrayList<>(resolved);
            if (!ResearchAddressPolicy.allPublicCandidates(snapshot.toArray(new InetAddress[0]))) throw denied();
            vetted = Collections.unmodifiableList(snapshot);
            return vetted;
        }

        synchronized boolean isVetted(InetAddress address) {
            return address != null && vetted != null && vetted.contains(address);
        }

        private static UnknownHostException denied() {
            return new UnknownHostException("Research DNS candidates unavailable");
        }
    }
}
