package cn.iocoder.yudao.module.clothing.dal.mysql.task;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import cn.iocoder.yudao.framework.tenant.config.TenantProperties;
import cn.iocoder.yudao.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** H2 验证运行时节点/数据权限/分页；MySQL JSON 条件验证参数化与 SQL 解析，不替代真实 MySQL 联调。 */
class ClothingTaskMapperQueryTest {
    private final ClothingTaskMapper mapper = mock(ClothingTaskMapper.class, CALLS_REAL_METHODS);
    private Connection db;

    @BeforeEach
    void setup() throws Exception {
        TenantContextHolder.setTenantId(9L);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ClothingTaskDO.class);
        db = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        try (var sql = db.createStatement()) {
            sql.execute("CREATE TABLE clothing_task (id BIGINT PRIMARY KEY, creator VARCHAR(64), dept_id BIGINT, process_instance_id VARCHAR(64), current_node_key VARCHAR(64), business_status VARCHAR(32), frozen BOOLEAN, tenant_id BIGINT DEFAULT 9)");
            sql.execute("CREATE TABLE ACT_RU_TASK (ID_ VARCHAR(64), PROC_INST_ID_ VARCHAR(64), TENANT_ID_ VARCHAR(64), TASK_DEF_KEY_ VARCHAR(64), ASSIGNEE_ VARCHAR(64))");
            sql.execute("CREATE TABLE ACT_HI_TASKINST (PROC_INST_ID_ VARCHAR(64), TENANT_ID_ VARCHAR(64), ASSIGNEE_ VARCHAR(64), END_TIME_ TIMESTAMP, TASK_DEF_KEY_ VARCHAR(64))");
            for (int id = 1; id <= 9; id++) {
                sql.execute("INSERT INTO clothing_task (id, creator, dept_id, process_instance_id, current_node_key, business_status, frozen) VALUES (" + id + ", '" + (id == 1 || id == 6 || id == 7 ? "1" : "2") + "', " + (id == 5 ? 5 : 6) + ", 'p" + id + "', 'sample_delivery', 'RUNNING', " + (id == 7 ? "true" : "false") + ")");
                sql.execute("INSERT INTO ACT_RU_TASK VALUES ('t" + id + "', 'p" + id + "', '" + (id == 6 ? "10" : "9") + "', '" + (id == 3 ? "styling_review" : "styling_output") + "', '" + (id == 2 || id == 3 ? "1" : "2") + "')");
            }
            sql.execute("INSERT INTO ACT_RU_TASK VALUES ('parallel', 'p7', '9', 'styling_review', '2')");
            sql.execute("INSERT INTO ACT_HI_TASKINST VALUES ('p8', '9', '1', CURRENT_TIMESTAMP, 'styling_output'), ('p9', '10', '1', CURRENT_TIMESTAMP, 'styling_output')");
        }
    }

    @AfterEach
    void cleanup() throws Exception { TenantContextHolder.clear(); db.close(); }

    private record BoundQuery(String sql, List<Object> values) { }
    private BoundQuery bind(LambdaQueryWrapperX<ClothingTaskDO> wrapper) {
        String raw = "SELECT id FROM clothing_task " + wrapper.getCustomSqlSegment();
        var match = Pattern.compile("#\\{ew\\.paramNameValuePairs\\.([^}]+)}").matcher(raw);
        List<Object> values = new ArrayList<>();
        StringBuffer sql = new StringBuffer();
        while (match.find()) {
            values.add(wrapper.getParamNameValuePairs().get(match.group(1).split(",")[0]));
            match.appendReplacement(sql, "?");
        }
        match.appendTail(sql);
        var tenant = new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(new TenantProperties()));
        return new BoundQuery(tenant.parserSingle(sql.toString(), null), values);
    }
    private List<Long> query(ClothingTaskPageReqVO request, String node, boolean all, Set<Long> depts, String paging) throws Exception {
        var bound = bind(mapper.buildQueryWrapper(request, node, 1L, all, depts));
        try (var sql = db.prepareStatement(bound.sql() + paging)) {
            for (int i = 0; i < bound.values().size(); i++) sql.setObject(i + 1, bound.values().get(i));
            List<Long> result = new ArrayList<>();
            try (var rows = sql.executeQuery()) { while (rows.next()) result.add(rows.getLong(1)); }
            return result;
        }
    }

    @Test
    void onlyMineRequiresCurrentOrHistoricalNodeAssigneeEvenForManagersAndCreators() throws Exception {
        var req = new ClothingTaskPageReqVO().setOnlyMine(true);
        assertEquals(List.of(8L, 2L), query(req, "styling_output", false, Set.of(), ""));
        assertEquals(List.of(8L, 2L), query(req, "styling_output", true, Set.of(5L), ""));
        assertEquals(List.of(3L), query(req, "styling_review", false, Set.of(), ""));
        assertEquals(List.of(8L), query(req, "styling_output", false, Set.of(), " LIMIT 1 OFFSET 0"));
        // 没有自己的已办记录时，删除待办不会凭创建人身份出现在“仅看自己”中。
        try (var sql = db.createStatement()) { sql.execute("DELETE FROM ACT_RU_TASK WHERE ID_ = 't2'"); }
        assertEquals(List.of(8L), query(req, "styling_output", false, Set.of(), ""));
    }

    @Test
    void filtersCurrentRuntimeNodeAndScopeBeforePaging() throws Exception {
        var req = new ClothingTaskPageReqVO();
        assertEquals(List.of(8L, 7L, 2L, 1L), query(req, "styling_output", false, Set.of(), ""));
        assertEquals(List.of(7L, 2L), query(req, "styling_output", false, Set.of(), " LIMIT 2 OFFSET 1"));
        assertEquals(List.of(7L, 3L), query(req, "styling_review", false, Set.of(), ""));
        assertEquals(List.of(8L, 7L, 5L, 2L, 1L), query(req, "styling_output", false, Set.of(5L), ""));
    }

    @Test
    void queriesFrozenFlagRatherThanNonexistentBusinessStatus() throws Exception {
        var req = new ClothingTaskPageReqVO().setProcessStatus("FROZEN");
        assertEquals(List.of(7L), query(req, "styling_output", false, Set.of(), ""));
    }

    @Test
    void reflectsGenericBpmProgressionWithoutUpdatingBusinessCache() throws Exception {
        try (var sql = db.createStatement()) {
            sql.execute("UPDATE ACT_RU_TASK SET TASK_DEF_KEY_ = 'styling_review' WHERE PROC_INST_ID_ = 'p1'");
        }
        assertFalse(query(new ClothingTaskPageReqVO(), "styling_output", false, Set.of(), "").contains(1L));
        assertTrue(query(new ClothingTaskPageReqVO(), "styling_review", false, Set.of(), "").contains(1L));
    }

    @Test
    void retainsPreviousNodeAfterProgressionAndAfterProcessCompletion() throws Exception {
        try (var sql = db.createStatement()) {
            sql.execute("INSERT INTO ACT_HI_TASKINST VALUES ('p1', '9', '1', CURRENT_TIMESTAMP, 'styling_output')");
            sql.execute("UPDATE ACT_RU_TASK SET TASK_DEF_KEY_ = 'styling_review' WHERE PROC_INST_ID_ = 'p1'");
        }
        var req = new ClothingTaskPageReqVO();
        assertTrue(query(req, "styling_output", false, Set.of(), "").contains(1L));
        assertTrue(query(req, "styling_review", false, Set.of(), "").contains(1L));
        try (var sql = db.createStatement()) {
            sql.execute("DELETE FROM ACT_RU_TASK WHERE PROC_INST_ID_ = 'p1'");
            sql.execute("UPDATE clothing_task SET business_status = 'APPROVE' WHERE id = 1");
        }
        assertEquals(List.of(1L), query(new ClothingTaskPageReqVO().setProcessStatus("APPROVE"),
                "styling_output", false, Set.of(), ""));
    }

    @Test
    void onlyMineIncludesOwnEndedNodeButNotAnotherAssigneesHistory() throws Exception {
        try (var sql = db.createStatement()) {
            sql.execute("INSERT INTO ACT_HI_TASKINST VALUES ('p1', '9', '2', CURRENT_TIMESTAMP, 'styling_output'), ('p2', '9', '1', CURRENT_TIMESTAMP, 'styling_output')");
            sql.execute("UPDATE ACT_RU_TASK SET TASK_DEF_KEY_ = 'styling_review', ASSIGNEE_ = '2' WHERE PROC_INST_ID_ IN ('p1', 'p2')");
        }
        var req = new ClothingTaskPageReqVO().setOnlyMine(true);
        assertEquals(List.of(8L, 2L), query(req, "styling_output", false, Set.of(), ""));
        assertEquals(List.of(8L, 2L), query(req, "styling_output", true, Set.of(5L), ""));
        assertFalse(query(req, "styling_review", false, Set.of(), "").contains(2L));
    }

    @Test
    void historyMustMatchNodeTenantAndEndedStateWithoutBypassingDataScope() throws Exception {
        try (var sql = db.createStatement()) {
            sql.execute("DELETE FROM ACT_RU_TASK");
            sql.execute("DELETE FROM ACT_HI_TASKINST");
            sql.execute("INSERT INTO ACT_HI_TASKINST VALUES ('p1', '9', '1', CURRENT_TIMESTAMP, 'styling_review'), ('p2', '9', '1', NULL, 'styling_output'), ('p4', '9', '2', CURRENT_TIMESTAMP, 'styling_output'), ('p6', '10', '1', CURRENT_TIMESTAMP, 'styling_output'), ('p8', '9', '1', CURRENT_TIMESTAMP, 'styling_output')");
        }
        assertEquals(List.of(8L), query(new ClothingTaskPageReqVO(), "styling_output", false, Set.of(), ""));
        assertEquals(List.of(8L, 4L), query(new ClothingTaskPageReqVO(), "styling_output", true, Set.of(), ""));
    }

    @Test
    void reworkAndParallelHistoryDoNotDuplicateRowsOrBreakPaging() throws Exception {
        try (var sql = db.createStatement()) {
            sql.execute("INSERT INTO ACT_HI_TASKINST VALUES ('p1', '9', '1', CURRENT_TIMESTAMP, 'styling_output'), ('p1', '9', '2', CURRENT_TIMESTAMP, 'styling_output'), ('p2', '9', '1', CURRENT_TIMESTAMP, 'styling_output')");
        }
        assertEquals(List.of(8L, 7L, 2L, 1L), query(new ClothingTaskPageReqVO(), "styling_output", false, Set.of(), ""));
        assertEquals(List.of(7L, 2L), query(new ClothingTaskPageReqVO(), "styling_output", false, Set.of(), " LIMIT 2 OFFSET 1"));
    }

    @Test
    void bindsNodeDatesSeparatelyAndKeepsLegacyNameFallback() throws Exception {
        var req = new ClothingTaskPageReqVO().setNodeDeadline(new LocalDateTime[]{LocalDateTime.of(2026,9,28,0,0),LocalDateTime.of(2026,9,29,0,0)}).setDeadlineStatus("EXPIRED");
        var bound = bind(mapper.buildQueryWrapper(req, "styling_output", 1L, false, Set.of()));
        assertTrue(bound.sql().contains("JSON_SEARCH"));
        assertTrue(bound.sql().contains("'.nodeKey', '.endTime'"));
        assertTrue(bound.sql().contains("clothing_task.tenant_id = 9") || bound.sql().contains("tenant_id = 9"));
        assertFalse(bound.sql().contains("product_deadline"));
        assertTrue(bound.values().contains("styling\\_output"));
        assertTrue(bound.values().contains("AI搭配方案输出"));
        assertTrue(bound.values().contains(req.getNodeDeadline()[0]));
        assertNotNull(CCJSqlParserUtil.parse(bound.sql()));
        var global = bind(mapper.buildQueryWrapper(new ClothingTaskPageReqVO().setDeadlineStatus("EXPIRED"), null, 1L, false, Set.of()));
        assertTrue(global.sql().contains("product_deadline"));
        assertFalse(global.sql().contains("JSON_SEARCH"));
    }
    @Test
    void preservesLegacySampleDeadlineStatusContract() {
        var req = new ClothingTaskPageReqVO().setDeadlineStatus("EXPIRED");
        var bound = bind(mapper.buildQueryWrapper(req, "sample_delivery", 1L, false, Set.of()));
        assertTrue(bound.sql().contains("product_deadline"));
        assertFalse(bound.sql().contains("JSON_SEARCH"));
    }

    @Test
    void newNodeUsesRuntimeScopeAndOnlyMineWithoutStaticEnumeration() throws Exception {
        try (var sql = db.createStatement()) { sql.execute("UPDATE ACT_RU_TASK SET TASK_DEF_KEY_ = 'NewUserTask' WHERE PROC_INST_ID_ IN ('p1', 'p2', 'p6')"); }
        assertEquals(List.of(2L, 1L), query(new ClothingTaskPageReqVO(), "NewUserTask", false, Set.of(), ""));
        assertEquals(List.of(2L), query(new ClothingTaskPageReqVO().setOnlyMine(true), "NewUserTask", false, Set.of(), ""));
        var wrapper = mapper.buildQueryWrapper(new ClothingTaskPageReqVO().setDeadlineStatus("UNKNOWN"), "NewUserTask", 1L, false, Set.of());
        String sql = wrapper.getCustomSqlSegment();
        assertTrue(sql.contains("JSON_SEARCH")); assertFalse(sql.contains("COALESCE("));
        assertFalse(sql.contains("product_deadline")); assertFalse(sql.contains("$[*].nodeName"));
        assertTrue(wrapper.getParamNameValuePairs().containsValue("NewUserTask"));
    }

}
