package io.github.susshruthpothula.pulsevigil.webhook;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;

/**
 * Sends one webhook request. Things that matter for safety:
 * <ul>
 *   <li>every address is checked by {@link GuardedDnsResolver}, and the connection goes to exactly
 *       the addresses it returned (TLS still checks the certificate against the hostname from the URL),</li>
 *   <li>redirects are not followed, a 3xx is just a failed delivery,</li>
 *   <li>no proxy and no system properties, no retries here, no cookies,</li>
 *   <li>the response body is never read, only the status code and a Retry-After header,</li>
 *   <li>the whole request is cancelled after {@code requestTimeout}, even if the server keeps trickling data.</li>
 * </ul>
 */
class WebhookHttpClient implements Closeable {

    static final String USER_AGENT = "PulseVigil-Webhook/1.0";

    private final CloseableHttpClient client;
    private final Duration requestTimeout;

    WebhookHttpClient(Duration connectTimeout, Duration requestTimeout, boolean allowPrivate) {
        this(new GuardedDnsResolver(allowPrivate), SSLContexts.createSystemDefault(), connectTimeout, requestTimeout);
    }

    WebhookHttpClient(DnsResolver resolver, SSLContext sslContext, Duration connectTimeout, Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
        Timeout connect = Timeout.of(connectTimeout);
        Timeout request = Timeout.of(requestTimeout);
        this.client = HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(resolver)
                        .setTlsSocketStrategy(new DefaultClientTlsStrategy(sslContext))
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(connect)
                                .setSocketTimeout(request)
                                .build())
                        .setMaxConnTotal(50)
                        .setMaxConnPerRoute(10)
                        .build())
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(connect)
                        .setResponseTimeout(request)
                        .build())
                .setUserAgent(USER_AGENT)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .build();
    }

    /** The status code, and Retry-After if the receiver sent one (null otherwise). */
    record Response(int status, String retryAfter) {
    }

    /** Throws if no response came back (refused, blocked, timed out...). */
    Response post(String url, Map<String, String> headers, String body) throws IOException {
        HttpPost post = new HttpPost(url);
        headers.forEach(post::setHeader);
        post.setEntity(new StringEntity(body, ContentType.APPLICATION_JSON));

        // the socket timeout is per read, this caps the request as a whole
        CompletableFuture.delayedExecutor(requestTimeout.toMillis(), TimeUnit.MILLISECONDS).execute(post::cancel);
        // closing without reading the body drops the connection instead of reusing it, which is fine here
        try (ClassicHttpResponse response = client.executeOpen(null, post, null)) {
            Header retryAfter = response.getFirstHeader(HttpHeaders.RETRY_AFTER);
            return new Response(response.getCode(), retryAfter != null ? retryAfter.getValue() : null);
        } catch (IOException e) {
            if (post.isCancelled()) {
                InterruptedIOException timedOut =
                        new InterruptedIOException("No response within " + requestTimeout.toMillis() + " ms");
                timedOut.initCause(e);
                throw timedOut;
            }
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        client.close();
    }
}
