package cn.iocoder.yudao.imageworker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** 截止时间覆盖连接、响应头及完整响应体；拒绝无界缓存及阻塞流读取。 */
final class BoundedHttp {
    private BoundedHttp() { }

    static HttpResponse<byte[]> send(HttpClient client, HttpRequest request, long maximum, Duration deadline)
            throws Exception {
        Body body = new Body(maximum);
        CompletableFuture<HttpResponse<byte[]>> response = client.sendAsync(request, info -> body);
        try {
            return response.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (Exception error) {
            body.abort(error);
            response.cancel(true);
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw error;
        }
    }

    private static final class Body implements HttpResponse.BodySubscriber<byte[]> {
        private final long maximum;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        Body(long maximum) {
            if (maximum < 1 || maximum > 67108864) throw new IllegalArgumentException("响应上限无效");
            this.maximum = maximum;
        }
        public CompletionStage<byte[]> getBody() { return result; }
        public synchronized void onSubscribe(Flow.Subscription value) {
            if (subscription != null || result.isDone()) { value.cancel(); return; }
            subscription = value;
            value.request(1);
        }
        public synchronized void onNext(List<ByteBuffer> buffers) {
            if (result.isDone()) return;
            long incoming = buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            // 带上具体上限，日志里可直接区分是输入图、平台接口还是模型响应超限。
            if (incoming > maximum - output.size()) { abort(new IOException("响应超过上限：" + maximum + " 字节")); return; }
            byte[] chunk = new byte[8192];
            for (ByteBuffer buffer : buffers) {
                while (buffer.hasRemaining()) {
                    int size = Math.min(buffer.remaining(), chunk.length);
                    buffer.get(chunk, 0, size);
                    output.write(chunk, 0, size);
                }
            }
            subscription.request(1);
        }
        public synchronized void onError(Throwable error) { abort(error); }
        public synchronized void onComplete() {
            if (!result.isDone()) result.complete(output.toByteArray());
        }
        synchronized void abort(Throwable error) {
            result.completeExceptionally(error);
            if (subscription != null) subscription.cancel();
            output.reset();
        }
    }
}