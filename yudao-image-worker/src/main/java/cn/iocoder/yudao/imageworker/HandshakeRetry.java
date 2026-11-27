package cn.iocoder.yudao.imageworker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** 只用于模型 POST；独立连接且请求体从未订阅，才允许初始握手 EOF 重试。 */
final class HandshakeRetry {
    private static final Logger LOG = LoggerFactory.getLogger(HandshakeRetry.class);
    @FunctionalInterface interface Sleeper { void sleep(long millis) throws InterruptedException; }
    private final Sleeper sleeper;
    private final LongSupplier clock;

    HandshakeRetry() { this(Thread::sleep, System::nanoTime); }
    HandshakeRetry(Sleeper sleeper, LongSupplier clock) { this.sleeper = sleeper; this.clock = clock; }

    HttpResponse<byte[]> send(Supplier<HttpClient> freshClient, HttpRequest request, long maximum,
                              Duration budget, Runnable guard, String context) throws Exception {
        long start = clock.getAsLong();
        for (int attempt = 1; ; attempt++) {
            check(guard);
            long remaining = budget.toNanos() - (clock.getAsLong() - start);
            if (remaining <= 0) throw new TimeoutException("模型调用总截止时间已到，禁止新调用");
            AtomicBoolean subscribed = new AtomicBoolean();
            HttpRequest.BodyPublisher body = request.bodyPublisher().orElseThrow();
            HttpRequest.BodyPublisher tracked = new HttpRequest.BodyPublisher() {
                public long contentLength() { return body.contentLength(); }
                public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                    subscribed.set(true);
                    body.subscribe(subscriber);
                }
            };
            HttpRequest current = HttpRequest.newBuilder(request, (name, value) -> true)
                    .timeout(Duration.ofNanos(remaining)).POST(tracked).build();
            // 不复用已有 TLS 连接，排除发送后的重协商；客户端必须禁止重定向。
            HttpClient client = freshClient.get();
            check(guard);
            remaining = budget.toNanos() - (clock.getAsLong() - start);
            if (remaining <= 0) throw new TimeoutException("模型调用总截止时间已到，禁止新调用");
            try {
                return BoundedHttp.send(client, current, maximum, Duration.ofNanos(remaining));
            } catch (Exception error) {
                check(guard);
                if (attempt >= 3 || subscribed.get() || !initialHandshakeEof(error)) throw error;
                long delay = attempt == 1 ? 5000 : 15000;
                remaining = budget.toNanos() - (clock.getAsLong() - start);
                if (remaining <= TimeUnit.MILLISECONDS.toNanos(delay)) throw error;
                LOG.warn("{} 模型初始握手中断且请求体未发送，attempt={}/3，等待 {} 秒后重试",
                        context, attempt, delay / 1000);
                try { sleeper.sleep(delay); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
            }
        }
    }

    private static void check(Runnable guard) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("模型调用已中断");
        guard.run();
    }

    static boolean initialHandshakeEof(Throwable error) {
        // 只拆异步包装，不从任意业务/读取异常的根因中寻找 SSL 异常。
        int depth = 0;
        while (error instanceof ExecutionException || error instanceof CompletionException) {
            if (++depth > 8) return false;
            error = error.getCause();
        }
        if (!(error instanceof SSLHandshakeException)) return false;
        while (error != null && ++depth <= 16) {
            if (error instanceof SSLHandshakeException) {
                if (!"Remote host terminated the handshake".equals(error.getMessage())
                        && !"Remote host terminated handshake".equals(error.getMessage())) return false;
            } else if (!(error instanceof EOFException)) {
                return false; // 包含证书、协议、配置或其他原因时不自动重试。
            }
            error = error.getCause();
        }
        return error == null;
    }
}