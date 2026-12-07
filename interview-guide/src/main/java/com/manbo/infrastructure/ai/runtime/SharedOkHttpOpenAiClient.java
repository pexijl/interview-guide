package com.manbo.infrastructure.ai.runtime;

import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.core.http.*;
import com.openai.core.http.Headers;
import com.openai.errors.OpenAIIoException;
import okhttp3.*;
import okio.BufferedSink;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * 复用全局共享 {@link OkHttpClient} 连接池的 OpenAI SDK {@link HttpClient} 适配器。
 *
 * <p>本对象是轻量无状态包装，{@link #close()} 为空操作；底层连接池与 Dispatcher 统一由
 * {@link AiClientFactory#destroy()} 在应用停机时释放。</p>
 */
final class SharedOkHttpOpenAiClient implements HttpClient {

    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;
    private static final RequestBody EMPTY_BODY = RequestBody.create(new byte[0], null);

    private final OkHttpClient sharedClient;
    private final int defaultReadTimeoutMs;

    SharedOkHttpOpenAiClient(OkHttpClient sharedClient, int defaultReadTimeoutMs) {
        this.sharedClient = Objects.requireNonNull(sharedClient, "sharedClient must not be null");
        this.defaultReadTimeoutMs = defaultReadTimeoutMs > 0 ? defaultReadTimeoutMs : 30_000;
    }

    private static Request toOkHttpRequest(HttpRequest request) {
        RequestBody body = toOkHttpRequestBody(request.body());
        if (body == null && requiresBody(request.method())) {
            body = EMPTY_BODY;
        }
        Request.Builder builder = new Request.Builder()
                .url(request.url())
                .method(request.method().name(), body);

        Headers headers = request.headers();
        for (String name : headers.names()) {
            for (String value : headers.values(name)) {
                builder.addHeader(name, value);
            }
        }
        return builder.build();
    }

    private static RequestBody toOkHttpRequestBody(HttpRequestBody body) {
        if (body == null) {
            return null;
        }
        MediaType mediaType = body.contentType() != null ? MediaType.parse(Objects.requireNonNull(body.contentType())) : null;
        return new RequestBody() {
            @Override
            public MediaType contentType() {
                return mediaType;
            }

            @Override
            public long contentLength() {
                return body.contentLength();
            }

            @Override
            public boolean isOneShot() {
                return !body.repeatable();
            }

            @Override
            public void writeTo(@NonNull BufferedSink sink) {
                body.writeTo(sink.outputStream());
            }
        };
    }

    private static boolean requiresBody(HttpMethod method) {
        return method == HttpMethod.POST
                || method == HttpMethod.PUT
                || method == HttpMethod.PATCH;
    }

    private static HttpResponse toHttpResponse(Response response) {
        Headers.Builder headersBuilder = Headers.builder();
        for (Map.Entry<String, List<String>> entry : response.headers().toMultimap().entrySet()) {
            headersBuilder.put(entry.getKey(), entry.getValue());
        }
        Headers headers = headersBuilder.build();
        ResponseBody responseBody = response.body();

        return new HttpResponse() {
            @Override
            public int statusCode() {
                return response.code();
            }

            @Override
            public @NonNull Headers headers() {
                return headers;
            }

            @Override
            public @NonNull InputStream body() {
                return responseBody != null ? responseBody.byteStream() : InputStream.nullInputStream();
            }

            @Override
            public void close() {
                response.close();
            }
        };
    }

    private static void closeRequestBodyQuietly(HttpRequestBody body) {
        if (body != null) {
            try {
                body.close();
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    @Override
    public @NonNull HttpResponse execute(@NonNull HttpRequest request, @NonNull RequestOptions requestOptions) {
        Call call = newCall(request, requestOptions);
        try {
            return toHttpResponse(call.execute());
        } catch (IOException e) {
            throw new OpenAIIoException("Request failed", e);
        } finally {
            closeRequestBodyQuietly(request.body());
        }
    }

    @Override
    public @NonNull CompletableFuture<HttpResponse> executeAsync(
            @NonNull HttpRequest request,
            @NonNull RequestOptions requestOptions
    ) {
        CompletableFuture<HttpResponse> future = new CompletableFuture<>();
        Call call = newCall(request, requestOptions);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call c, @NonNull IOException e) {
                future.completeExceptionally(new OpenAIIoException("Request failed", e));
            }

            @Override
            public void onResponse(@NonNull Call c, @NonNull Response response) {
                future.complete(toHttpResponse(response));
            }
        });
        future.whenComplete((resp, err) -> {
            if (future.isCancelled()) {
                call.cancel();
            }
            closeRequestBodyQuietly(request.body());
        });
        return future;
    }

    @Override
    public void close() {
        // 共享底层 ConnectionPool 与 Dispatcher，严禁单个轻量包装对象关闭全局池
    }

    private Call newCall(HttpRequest request, RequestOptions requestOptions) {
        OkHttpClient.Builder builder = sharedClient.newBuilder();
        Timeout timeout = requestOptions.getTimeout();
        if (timeout != null) {
            builder.connectTimeout(timeout.connect())
                    .readTimeout(timeout.read())
                    .writeTimeout(timeout.write())
                    .callTimeout(timeout.request());
        } else {
            int connectMs = Math.min(DEFAULT_CONNECT_TIMEOUT_MS, defaultReadTimeoutMs);
            builder.connectTimeout(Duration.ofMillis(connectMs))
                    .readTimeout(Duration.ofMillis(defaultReadTimeoutMs));
        }
        OkHttpClient derived = builder.build();
        return derived.newCall(toOkHttpRequest(request));
    }
}
