package com.phonei.app;

import java.io.OutputStream;
import java.util.Arrays;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/** Explicit settings-only status and one-time activation. No polling or app-level retry. */
final class GatewayStatusClient implements AutoCloseable {
    interface Reply {
        void done(GatewayOnboarding.SessionStatus status, GatewayOnboarding.Code error);
    }
    interface ActivationReply {
        void done(GatewayOnboarding.ActivationCredential credential, GatewayOnboarding.Code error);
    }
    interface ConnectionFactory {
        HttpsURLConnection open(URL url) throws IOException;
    }

    private static final int CONNECT_MS = 6000, READ_MS = 6000, TOTAL_MS = 12000;
    private static final String STATUS_PATH = "/v1/session/status", ACTIVATE_PATH = "/v1/session/activate";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService disconnecter = Executors.newSingleThreadExecutor();
    private final Consumer<Runnable> poster;
    private final ConnectionFactory factory;
    private final int timeoutMs;
    private Attempt pending;
    private boolean closed;

    GatewayStatusClient(Consumer<Runnable> poster) {
        this(poster, url -> (HttpsURLConnection)url.openConnection(), TOTAL_MS);
    }
    GatewayStatusClient(Consumer<Runnable> poster, ConnectionFactory factory, int timeoutMs) {
        this.poster = poster;
        this.factory = factory;
        this.timeoutMs = timeoutMs;
    }

    /** Called on the UI thread; never changes the live credential or admits quota. */
    synchronized void check(String endpoint, GatewaySession session, Reply reply) {
        cancel();
        if (closed) return;
        String origin = GatewaySession.originOf(endpoint);
        String token = session.tokenFor(endpoint);
        Attempt attempt = new Attempt(new HttpTransport(factory), null);
        pending = attempt;
        GatewaySession snapshot = new GatewaySession();
        snapshot.set(origin, token);
        attempt.deadline = timer.schedule(() -> {
            finish(attempt, session, origin, token, reply, null, GatewayOnboarding.Code.UNAVAILABLE);
            attempt.stop(disconnecter);
        }, timeoutMs, TimeUnit.MILLISECONDS);
        attempt.job = worker.submit(() -> {
            GatewayOnboarding.SessionStatus status = null;
            GatewayOnboarding.Code error = null;
            try {
                status = GatewayOnboarding.fetchStatus(endpoint, snapshot, attempt.transport);
            } catch (GatewayOnboarding.Failure e) {
                error = e.code;
            } finally {
                snapshot.set(null, "");
                attempt.transport.close();
            }
            finish(attempt, session, origin, token, reply, status, error);
        });
    }

    /** Takes ownership of the explicitly reviewed one-use invitation. Never replays it. */
    synchronized void activate(String endpoint, GatewaySession session,
                               GatewayOnboarding.ActivationAttempt reviewed, ActivationReply reply) {
        cancel();
        if (closed) { reviewed.close(); return; }
        String origin = GatewaySession.originOf(endpoint);
        String previousToken = session.tokenFor(endpoint);
        Attempt attempt = new Attempt(new HttpTransport(factory), reviewed);
        pending = attempt;
        attempt.deadline = timer.schedule(() -> {
            if (finishActivation(attempt, session, origin, previousToken, reply, null,
                                GatewayOnboarding.Code.ACTIVATION_UNCERTAIN)) attempt.stop(disconnecter);
        }, timeoutMs, TimeUnit.MILLISECONDS);
        attempt.job = worker.submit(() -> {
            GatewayOnboarding.ActivationCredential credential = null;
            GatewayOnboarding.Code error = null;
            try {
                credential = reviewed.execute(endpoint, attempt.transport);
            } catch (GatewayOnboarding.Failure e) {
                error = e.code;
            } finally {
                reviewed.close();
                attempt.transport.close();
            }
            finishActivation(attempt, session, origin, previousToken, reply, credential, error);
        });
    }

    private boolean finishActivation(Attempt attempt, GatewaySession original, String origin,
            String previousToken, ActivationReply reply, GatewayOnboarding.ActivationCredential credential,
            GatewayOnboarding.Code error) {
        synchronized (this) {
            if (pending != attempt || attempt.completed) {
                if (credential != null) credential.close();
                return false;
            }
            attempt.completed = true;
            attempt.hold(credential);
            if (attempt.deadline != null) attempt.deadline.cancel(false);
        }
        poster.accept(() -> {
            GatewayOnboarding.ActivationCredential result;
            synchronized (this) {
                if (pending != attempt) return;
                pending = null;
                result = attempt.claim();
            }
            try {
                if (origin == null || !previousToken.equals(original.tokenFor(origin))) return;
                reply.done(result, error);
            } finally {
                if (result != null) result.close();
            }
        });
        return true;
    }

    private void finish(Attempt attempt, GatewaySession original, String origin, String token,
                        Reply reply, GatewayOnboarding.SessionStatus status, GatewayOnboarding.Code error) {
        synchronized (this) {
            if (pending != attempt || attempt.completed) return;
            attempt.completed = true;
            if (attempt.deadline != null) attempt.deadline.cancel(false);
        }
        poster.accept(() -> {
            synchronized (this) {
                if (pending != attempt) return;
                pending = null;
            }
            // This callback is on the UI owner thread. A changed token is never
            // treated as authenticated merely because the preceding request succeeded.
            if (origin != null && !token.equals(original.tokenFor(origin))) return;
            reply.done(status, error);
        });
    }
    synchronized void cancel() {
        Attempt old = pending;
        pending = null;
        if (old != null) old.stop(disconnecter);
    }
    @Override public synchronized void close() {
        closed = true;
        cancel();
        worker.shutdownNow();
        timer.shutdownNow();
        disconnecter.shutdown();
    }

    private static final class Attempt {
        final HttpTransport transport;
        final GatewayOnboarding.ActivationAttempt reviewed;
        private GatewayOnboarding.ActivationCredential result;
        volatile Future<?> job;
        volatile ScheduledFuture<?> deadline;
        boolean completed;
        Attempt(HttpTransport transport, GatewayOnboarding.ActivationAttempt reviewed) {
            this.transport = transport;
            this.reviewed = reviewed;
        }
        synchronized void hold(GatewayOnboarding.ActivationCredential value) { result = value; }
        synchronized GatewayOnboarding.ActivationCredential claim() {
            GatewayOnboarding.ActivationCredential value = result;
            result = null;
            return value;
        }
        void stop(Executor disconnecter) {
            if (deadline != null) deadline.cancel(false);
            if (job != null) job.cancel(true);
            if (reviewed != null) reviewed.close();
            GatewayOnboarding.ActivationCredential value = claim();
            if (value != null) value.close();
            transport.abort(disconnecter);
        }
    }

    /** Platform TLS and hostname verification, exact status and activation routes
     * only, fixed-length POST streaming, no redirects or server error bodies. */
    static final class HttpTransport implements GatewayOnboarding.Transport, AutoCloseable {
        private final ConnectionFactory factory;
        private HttpsURLConnection active;
        private boolean cancelled;
        HttpTransport(ConnectionFactory factory) { this.factory = factory; }

        @Override public GatewayOnboarding.Response exchange(GatewayOnboarding.Request request) throws IOException {
            URL url = new URL(request.url);
            String origin = originOf(url), path = url.getPath();
            boolean status = "GET".equals(request.method) && STATUS_PATH.equals(path)
                && request.authorization() != null && request.contentType() == null;
            boolean activation = "POST".equals(request.method) && ACTIVATE_PATH.equals(path)
                && request.authorization() == null && "application/json".equals(request.contentType());
            if (origin == null || (!status && !activation) || url.getQuery() != null || url.getRef() != null
                || request.allowRedirects()) throw new IOException("Invalid gateway request");
            synchronized (this) { if (cancelled) throw new IOException("Cancelled"); }
            HttpsURLConnection connection = factory.open(url);
            try {
                synchronized (this) {
                    if (cancelled) throw new IOException("Cancelled");
                    active = connection;
                }
                connection.setRequestMethod(request.method);
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setConnectTimeout(CONNECT_MS);
                connection.setReadTimeout(READ_MS);
                if (status) connection.setRequestProperty("Authorization", request.authorization());
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Cache-Control", "no-store");
                connection.setRequestProperty("Connection", "close");
                if (activation) {
                    byte[] body = request.body();
                    try {
                        if (body.length == 0 || body.length > 128) throw new IOException("Invalid invitation body");
                        synchronized (this) { if (cancelled) throw new IOException("Cancelled"); }
                        connection.setDoOutput(true);
                        connection.setRequestProperty("Content-Type", "application/json");
                        // Streaming mode prevents buffering a replayable request body and
                        // automatic HTTP authentication/redirect handling on Android.
                        connection.setFixedLengthStreamingMode(body.length);
                        try (OutputStream output = connection.getOutputStream()) { output.write(body); }
                    } finally { Arrays.fill(body, (byte)0); }
                }
                int code = connection.getResponseCode();
                URL actual = connection.getURL();
                String actualOrigin = originOf(actual);
                boolean redirected = (code >= 300 && code < 400)
                    || !GatewaySession.sameOrigin(origin, actualOrigin) || !path.equals(actual.getPath())
                    || actual.getQuery() != null || actual.getRef() != null;
                if (redirected || code != 200)
                    return new GatewayOnboarding.Response(actualOrigin, code, new byte[0], redirected);
                String encoding = connection.getContentEncoding();
                if (encoding != null && !encoding.equalsIgnoreCase("identity"))
                    throw new IOException("Invalid content encoding");
                String type = connection.getContentType();
                if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json"))
                    throw new IOException("Invalid content type");
                long length = connection.getHeaderFieldLong("Content-Length", -1L);
                if (length > GatewayOnboarding.MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                byte[] buffer = new byte[GatewayOnboarding.MAX_RESPONSE_BYTES + 1];
                try (InputStream input = connection.getInputStream()) {
                    int used = 0, count;
                    while ((count = input.read(buffer, used, buffer.length - used)) != -1) {
                        synchronized (this) { if (cancelled) throw new IOException("Cancelled"); }
                        used += count;
                        if (used > GatewayOnboarding.MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                    }
                    byte[] body = Arrays.copyOf(buffer, used);
                    try { return new GatewayOnboarding.Response(actualOrigin, code, body, false); }
                    finally { Arrays.fill(body, (byte)0); }
                } finally { Arrays.fill(buffer, (byte)0); }
            } finally {
                connection.disconnect();
                synchronized (this) { if (active == connection) active = null; }
            }
        }
        private static String originOf(URL url) {
            if (!"https".equalsIgnoreCase(url.getProtocol())) return null;
            return GatewaySession.originOf("https://" + url.getAuthority());
        }
        private synchronized HttpsURLConnection detach() {
            cancelled = true;
            HttpsURLConnection connection = active;
            active = null;
            return connection;
        }
        void abort(Executor disconnecter) {
            HttpsURLConnection connection = detach();
            if (connection == null) return;
            // Invalidate synchronously, but the platform's disconnect may block.
            // Do not perform it on the screen's UI owner thread.
            try { disconnecter.execute(connection::disconnect); }
            catch (RejectedExecutionException e) { connection.disconnect(); }
        }
        @Override public void close() {
            HttpsURLConnection connection = detach();
            if (connection != null) connection.disconnect();
        }
    }
}
