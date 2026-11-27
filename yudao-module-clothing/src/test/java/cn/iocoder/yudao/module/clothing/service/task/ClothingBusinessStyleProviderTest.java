package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingBusinessStyleProviderTest {
    @Test void readsIndependentBusinessNumbersAndDoesNotInventMissingOnes() {
        var mapper = mock(ClothingTaskMapper.class);
        var provider = new ClothingBusinessStyleProvider();
        ReflectionTestUtils.setField(provider, "taskMapper", mapper);
        assertEquals(Set.of(), provider.styleNumbers(null));
        verifyNoInteractions(mapper);
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                new ClothingTaskDO().setStyleNo("123"), new ClothingTaskDO().setStyleNo(" AB-1234 "),
                new ClothingTaskDO().setStyleNo(""), new ClothingTaskDO()));
        assertEquals(Set.of("123", "AB-1234"), provider.styleNumbers("instance"));
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertEquals(Set.of(), provider.styleNumbers("missing"));
    }
}