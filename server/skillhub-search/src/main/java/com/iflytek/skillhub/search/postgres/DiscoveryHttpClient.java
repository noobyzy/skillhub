package com.iflytek.skillhub.search.postgres;

import com.openai.core.RequestOptions;
import com.openai.core.http.Headers;
import com.openai.core.http.HttpMethod;
import com.openai.core.http.HttpResponse;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * Bound the whole response (including slow bodies), disable redirects and validate
 * every address used by the actual connection, without a second DNS lookup.
 */
final class DiscoveryHttpClient implements com.openai.core.http.HttpClient {
    private final OkHttpClient http;
    private final long maxResponseBytes;

    DiscoveryHttpClient(Duration connect, Duration timeout, long maxBytes, boolean trusted) {
        this.http = new OkHttpClient.Builder().connectTimeout(connect).callTimeout(timeout)
                .readTimeout(timeout).writeTimeout(timeout).followRedirects(false).followSslRedirects(false)
                .proxy(java.net.Proxy.NO_PROXY).retryOnConnectionFailure(false)
                .dns(trusted ? Dns.SYSTEM : DiscoveryHttpClient::publicAddresses).build();
        this.maxResponseBytes = maxBytes;
    }

    static List<InetAddress> publicAddresses(String host) throws UnknownHostException {
        var addresses = Dns.SYSTEM.lookup(host);
        for (InetAddress a : addresses) {
            byte[] ip = a.getAddress();
            int x = ip[0] & 255;
            int y = ip[1] & 255;
            if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress()
                    || a.isLinkLocalAddress() || a.isMulticastAddress()
                    || (ip.length == 16 && ((x & 0xe0) != 0x20 || (x == 32 && y == 2)))
                    || (ip.length == 4 && (x == 0 || x >= 224 || (x == 100 && y >= 64 && y <= 127)
                        || (x == 198 && (y == 18 || y == 19)) || (x == 192 && y == 0)
                        || a.getHostAddress().equals("168.63.129.16")))) {
                throw new UnknownHostException("Untrusted discovery endpoint");
            }
        }
        return addresses;
    }

    @Override
    public HttpResponse execute(com.openai.core.http.HttpRequest request, RequestOptions options) {
        try {
            var builder = new Request.Builder().url(uri(request).toString());
            for (String name : request.headers().names()) {
                for (String value : request.headers().values(name)) builder.addHeader(name, value);
            }
            byte[] body = body(request.body());
            builder.method(method(request.method()), body == null ? null : RequestBody.create(body, okhttp3.MediaType.get("application/json")));
            var response = http.newCall(builder.build()).execute();
            var headers = Headers.builder();
            response.headers().toMultimap().forEach(headers::put);
            return new Response(response.code(), headers.build(), bounded(response.body().byteStream()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(com.openai.core.http.HttpRequest request, RequestOptions options) {
        return CompletableFuture.supplyAsync(() -> execute(request, options));
    }

    @Override
    public void close() {
        http.connectionPool().evictAll();
    }

    private static URI uri(com.openai.core.http.HttpRequest request) {
        String baseUrl = request.baseUrl();
        StringBuilder url = new StringBuilder(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
        for (String segment : request.pathSegments()) {
            url.append('/').append(encode(segment));
        }
        var params = request.queryParams();
        if (!params.isEmpty()) {
            char separator = '?';
            for (String key : params.keys()) {
                for (String value : params.values(key)) {
                    url.append(separator).append(encode(key)).append('=').append(encode(value));
                    separator = '&';
                }
            }
        }
        return URI.create(url.toString());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String method(HttpMethod method) {
        return method.name();
    }

    private static byte[] body(com.openai.core.http.HttpRequestBody body) throws IOException {
        if (body == null) {
            return null;
        }
        try (body; var out = new ByteArrayOutputStream()) {
            body.writeTo(out);
            return out.toByteArray();
        }
    }

    private InputStream bounded(InputStream stream) {
        return new FilterInputStream(stream) {
            private long read;

            @Override
            public int read() throws IOException {
                int value = super.read();
                if (value >= 0) {
                    count(1);
                }
                return value;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int read = super.read(buffer, offset, length);
                count(read);
                return read;
            }

            @Override
            public long skip(long count) throws IOException {
                long skipped = super.skip(count);
                count(skipped);
                return skipped;
            }

            private void count(long bytes) throws IOException {
                if (bytes <= 0) {
                    return;
                }
                read += bytes;
                if (read > maxResponseBytes) {
                    throw new IOException("Discovery provider response exceeded the size limit");
                }
            }
        };
    }

    private record Response(int statusCode, Headers headers, InputStream body) implements HttpResponse {
        @Override
        public void close() {
            try {
                body.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
