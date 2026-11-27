package cn.iocoder.yudao.module.infra.api.file;

/** 业务模块实现；检查必须覆盖所有租户，不能只检查当前操作租户。 */
public interface FileReferenceChecker {
    boolean isReferenced(Long fileId);
}