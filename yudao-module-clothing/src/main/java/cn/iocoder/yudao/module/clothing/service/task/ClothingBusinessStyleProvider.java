package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.service.task.BpmBusinessStyleProvider;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/** 仅依赖 Mapper，避免 BPM 服务与服装任务服务互相注入。租户和逻辑删除由 MyBatis 拦截器处理。 */
@Component
public class ClothingBusinessStyleProvider implements BpmBusinessStyleProvider {
    @Resource private ClothingTaskMapper taskMapper;

    @Override
    public Set<String> styleNumbers(String processInstanceId) {
        if (processInstanceId == null || processInstanceId.isBlank()) return Set.of();
        return taskMapper.selectList(new LambdaQueryWrapperX<ClothingTaskDO>()
                        .eq(ClothingTaskDO::getProcessInstanceId, processInstanceId)).stream()
                .map(ClothingTaskDO::getStyleNo).filter(value -> value != null && !value.isBlank())
                .map(String::trim).collect(Collectors.toSet());
    }
}