package cn.iocoder.yudao.imageworker;

import org.junit.jupiter.api.Test;
import javax.net.ssl.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HandshakeRetryTest {
    private final HttpRequest request = HttpRequest.newBuilder(URI.create("https://offline.invalid"))
            .POST(HttpRequest.BodyPublishers.ofString("测试请求")).build();

    private static SSLHandshakeException handshake() {
        return new SSLHandshakeException("Remote host terminated the handshake");
    }

    @SuppressWarnings("unchecked")
    private HttpClient failing(Throwable failure, boolean subscribed, AtomicInteger calls) {
        HttpClient client = mock(HttpClient.class);
        when(client.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            calls.incrementAndGet();
            if (subscribed) {
                HttpRequest sent = inv.getArgument(0);
                sent.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
                    public void onSubscribe(Flow.Subscription subscription) { subscription.cancel(); }
                    public void onNext(java.nio.ByteBuffer bytes) { }
                    public void onError(Throwable error) { }
                    public void onComplete() { }
                });
            }
            return CompletableFuture.failedFuture(failure);
        });
        return client;
    }

    @Test void exhaustsExactlyThreeAttemptsWithFiveAndFifteenSeconds() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        HandshakeRetry retry = new HandshakeRetry(sleeps::add, () -> 0L);
        assertThrows(ExecutionException.class, () -> retry.send(
                () -> failing(handshake(), false, calls), request, 1024, Duration.ofSeconds(60), () -> {}, "子项 1"));
        assertEquals(3, calls.get());
        assertEquals(List.of(5000L, 15000L), sleeps);
    }

    @Test @SuppressWarnings("unchecked") void successAfterHandshakeFailureDoesNotRepeatSuccess() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger clients = new AtomicInteger();
        HttpClient success = mock(HttpClient.class);
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(success.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(response));
        assertSame(response, new HandshakeRetry(ms -> {}, () -> 0L).send(
                () -> clients.incrementAndGet() == 1 ? failing(handshake(), false, calls) : success,
                request, 1024, Duration.ofSeconds(60), () -> {}, "子项 1"));
        assertEquals(2, clients.get());
    }

    @Test void rejectsUncertainFailuresAndCertificateErrors() {
        SSLHandshakeException certificate = handshake();
        certificate.initCause(new CertificateException("证书错误"));
        for (Throwable failure : List.of(new HttpTimeoutException("读取超时"), new EOFException(),
                new SSLException("EOF"), new IOException(handshake()), certificate,
                new SSLHandshakeException("protocol_version"))) {
            assertFalse(HandshakeRetry.initialHandshakeEof(failure));
            AtomicInteger calls = new AtomicInteger();
            assertThrows(Exception.class, () -> new HandshakeRetry(ms -> fail("不应等待"), () -> 0L)
                    .send(() -> failing(failure, false, calls), request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
            assertEquals(1, calls.get());
        }
        assertTrue(HandshakeRetry.initialHandshakeEof(new ExecutionException(handshake())));
    }

    @Test void subscribedBodyNeverRetriesEvenWithHandshakeException() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(ExecutionException.class, () -> new HandshakeRetry(ms -> fail("不应等待"), () -> 0L)
                .send(() -> failing(handshake(), true, calls), request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
        assertEquals(1, calls.get());
    }

    @Test void leaseLostDuringBackoffPreventsNextCall() {
        AtomicInteger calls = new AtomicInteger();
        AtomicBoolean lost = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> new HandshakeRetry(ms -> lost.set(true), () -> 0L)
                .send(() -> failing(handshake(), false, calls), request, 1024, Duration.ofSeconds(60),
                        () -> { if (lost.get()) throw new IllegalStateException("租约失联"); }, "测试"));
        assertEquals(1, calls.get());
    }

    @Test void interruptionDuringBackoffIsPreserved() {
        AtomicInteger calls = new AtomicInteger();
        try {
            assertThrows(InterruptedException.class, () -> new HandshakeRetry(ms -> { throw new InterruptedException(); }, () -> 0L)
                    .send(() -> failing(handshake(), false, calls), request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, calls.get());
        } finally { Thread.interrupted(); }
    }

    @Test void stoppedBeforeFirstCallNeverCreatesClient() {
        HandshakeRetry retry = new HandshakeRetry(ms -> fail("不应等待"), () -> 0L);
        assertThrows(IllegalStateException.class, () -> retry.send(() -> { fail("不应创建客户端"); return null; },
                request, 1024, Duration.ofSeconds(60), () -> { throw new IllegalStateException("租约失联"); }, "测试"));
        try {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> retry.send(() -> { fail("不应创建客户端"); return null; },
                    request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }

    @Test @SuppressWarnings("unchecked") void remainingBudgetShrinksAcrossAttempts() {
        AtomicLong time = new AtomicLong();
        List<Duration> timeouts = new ArrayList<>();
        HttpClient client = mock(HttpClient.class);
        when(client.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpRequest sent = inv.getArgument(0);
            timeouts.add(sent.timeout().orElseThrow());
            time.addAndGet(Duration.ofSeconds(2).toNanos());
            return CompletableFuture.failedFuture(handshake());
        });
        assertThrows(ExecutionException.class, () -> new HandshakeRetry(ms -> time.addAndGet(TimeUnit.MILLISECONDS.toNanos(ms)), time::get)
                .send(() -> client, request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
        assertEquals(List.of(Duration.ofSeconds(60), Duration.ofSeconds(53), Duration.ofSeconds(36)), timeouts);
    }

    @Test void deadlineIncludesBackoffAndRejectsInsufficientBudget() {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong time = new AtomicLong();
        assertThrows(TimeoutException.class, () -> new HandshakeRetry(ms -> time.set(Duration.ofSeconds(61).toNanos()), time::get)
                .send(() -> failing(handshake(), false, calls), request, 1024, Duration.ofSeconds(60), () -> {}, "测试"));
        assertEquals(1, calls.get());
        calls.set(0);
        assertThrows(ExecutionException.class, () -> new HandshakeRetry(ms -> fail("预算不足不应等待"), () -> 0L)
                .send(() -> failing(handshake(), false, calls), request, 1024, Duration.ofSeconds(5), () -> {}, "测试"));
        assertEquals(1, calls.get());
    }
}