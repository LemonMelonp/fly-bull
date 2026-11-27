package cn.iocoder.yudao.imageworker;

import java.util.List;
import java.util.Set;

/** 新供应商实现此接口并注册为 Bean；prepare 不得发起付费生成。 */
public interface ProviderAdapter {
    String provider();
    String defaultProtocol();
    Set<String> protocols();
    Set<String> availableReferences();
    default Set<Integer> schemaVersions() { return Set.of(1); }
    PreparedGeneration prepare(PlatformClient.Claim claim, ProviderRoute route) throws Exception;

    @FunctionalInterface
    interface PreparedGeneration {
        /** 每项仅调用一次；禁止对结果未知的模型调用重试。 */
        List<GeneratedAsset> generate() throws Exception;
        default List<GeneratedAsset> generate(Runnable beforeCall) throws Exception {
            beforeCall.run();
            return generate();
        }
    }
}