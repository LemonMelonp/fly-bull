package cn.iocoder.yudao.module.ai.service.prompt;

import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.AiPromptTemplatePageReqVO;
import cn.iocoder.yudao.module.ai.dal.mysql.prompt.AiPromptTemplateMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 校验注解动态 SQL 及参数绑定，不连接数据库。 */
class AiPromptTemplateMapperSqlTest {
    private static String sql(AiPromptTemplatePageReqVO req) {
        var method = Arrays.stream(AiPromptTemplateMapper.class.getDeclaredMethods())
                .filter(item -> item.getName().equals("selectAccessiblePage")).findFirst().orElseThrow();
        var source = new XMLLanguageDriver().createSqlSource(new MybatisConfiguration(),
                String.join("\n", method.getAnnotation(Select.class).value()), Map.class);
        return source.getBoundSql(Map.of("req", req, "userId", 10L, "tenantId", 1L))
                .getSql().replaceAll("\\s+", " ");
    }

    @Test void allWorkbenchTabsKeepTenantOwnerAndEnabledFilters() {
        for (String tab : new String[]{"ALL", "RECENT", "FAVORITE", "MINE", "SHARED"}) {
            var req = new AiPromptTemplatePageReqVO();
            req.setTab(tab);
            req.setType("IMAGE");
            req.setKeyword("' OR 1=1 --");
            req.setScene("模特图");
            String sql = sql(req);
            assertTrue(sql.contains("u.tenant_id=?"));
            assertTrue(sql.contains("t.tenant_id=?"));
            assertTrue(sql.contains("(t.visibility='SHARED' OR t.owner_id=?)"));
            assertTrue(sql.contains("t.status=0"));
            assertTrue(sql.contains("t.type=?"));
            assertTrue(sql.contains("t.scene=?"));
            assertFalse(sql.contains(req.getKeyword()));
            if (tab.equals("MINE")) assertTrue(sql.contains("AND t.owner_id=?"));
            if (tab.equals("SHARED")) assertTrue(sql.contains("AND t.visibility='SHARED'"));
            if (tab.equals("FAVORITE")) assertTrue(sql.contains("AND u.favorite=1"));
            if (tab.equals("RECENT")) assertTrue(sql.contains("ORDER BY u.last_used_time DESC"));
        }
    }

    @Test void managementStatusFilterIsOptionalButOwnershipIsNot() {
        var req = new AiPromptTemplatePageReqVO();
        req.setManagement(true);
        String all = sql(req);
        assertFalse(all.contains("t.status="));
        assertTrue(all.contains("(t.visibility='SHARED' OR t.owner_id=?)"));
        req.setStatus(1);
        assertTrue(sql(req).contains("t.status=?"));
    }
}
