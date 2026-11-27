package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import java.util.Arrays;
import java.util.stream.Stream;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/** 后端白名单映射页面查询权限，记录的数据权限仍由业务服务校验。 */
@Component("clothingTaskQueryPermission")
public class ClothingTaskQueryPermission {
    @Resource
    private PermissionService permissionService;

    public boolean hasNodeQuery(String nodeKey) {
        ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromKey(nodeKey);
        Long userId = getLoginUserId();
        return node != null && userId != null && permissionService.hasAnyPermissions(userId, node.getQueryPermission());
    }

    public boolean hasAnyQuery() {
        String[] permissions = Stream.concat(Stream.of("clothing:task:query"),
                Arrays.stream(ClothingTaskNodeEnum.values()).map(ClothingTaskNodeEnum::getQueryPermission))
                .toArray(String[]::new);
        Long userId = getLoginUserId();
        return userId != null && permissionService.hasAnyPermissions(userId, permissions);
    }
}
