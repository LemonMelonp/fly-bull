package cn.iocoder.yudao.imageworker;

/** 与供应商无关的内存资产；不在日志中暴露内容。 */
public record GeneratedAsset(String mime, byte[] bytes) {
    @Override public String toString() { return "资产字节数=" + bytes.length; }
}