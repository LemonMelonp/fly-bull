package cn.iocoder.yudao.imageworker;

/** 只用于平台报告；最多20次，指数退避从200毫秒到最多2秒。 */
final class ReportRetry {
    @FunctionalInterface interface Operation<T> { T run() throws Exception; }
    @FunctionalInterface interface Sleeper { void sleep(long millis) throws InterruptedException; }
    private final int attempts;
    private final Sleeper sleeper;
    ReportRetry(int attempts, Sleeper sleeper) {
        if (attempts < 1 || attempts > 20) throw new IllegalArgumentException("回报次数配置无效");
        this.attempts = attempts;
        this.sleeper = sleeper;
    }
    static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Worker 已中断");
    }
    <T> T run(Operation<T> operation) throws Exception {
        long delay = 200;
        for (int attempt = 1; ; attempt++) {
            checkInterrupted();
            try { return operation.run(); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception error) {
                checkInterrupted();
                if (attempt == attempts) throw error;
                try { sleeper.sleep(delay); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
                delay = Math.min(2000, delay * 2);
            }
        }
    }
}