package cn.iocoder.yudao.module.ai.api.asset;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import net.sf.jsqlparser.expression.LongValue;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 渲染真实查询包装器并执行真实租户 SQL 解析，不连接数据库或加载应用配置。 */
class AiBusinessAssetApiImplTest {
    private static TenantLineInnerInterceptor tenantParser() {
        return new TenantLineInnerInterceptor(new TenantLineHandler() {
            @Override public net.sf.jsqlparser.expression.Expression getTenantId() {
                return new LongValue(10);
            }
        });
    }

    @Test void reproduceLegacyParserFailure() {
        String[] expressions = {
            "CONVERT(content_hash USING utf8mb4) COLLATE utf8mb4_bin LIKE ?",
            "CAST(id AS CHAR) LIKE ?",
            "CONCAT(?, CAST(id AS CHAR CHARACTER SET utf8mb4)) LIKE ?"
        };
        assertDoesNotThrow(() -> tenantParser().parserSingle(
            "SELECT * FROM ai_image_generation_asset WHERE " + expressions[0], null));
        assertDoesNotThrow(() -> tenantParser().parserSingle(
            "SELECT * FROM ai_image_generation_asset WHERE " + expressions[1], null));
        assertThrows(RuntimeException.class, () -> tenantParser().parserSingle(
            "SELECT * FROM ai_image_generation_asset WHERE " + expressions[2], null));
        assertThrows(RuntimeException.class, () -> tenantParser().parserSingle(
            "SELECT * FROM ai_image_generation_asset WHERE " + expressions[0]
                + " OR url LIKE ? OR " + expressions[1] + " OR " + expressions[2], null));
    }

    private AiImageGenerationAssetMapper assets;
    private AiImageGenerationTaskMapper tasks;
    private AiImageGenerationItemMapper items;
    private AiBusinessAssetApiImpl service;

    private static void assertTenantParses(LambdaQueryWrapper<?> query) {
        String sql = "SELECT * FROM ai_image_generation_asset WHERE " + query.getSqlSegment();
        // 使用 MyBatis 的实际参数映射，避免手工替换掩盖绑定错误。
        var configuration = new MybatisConfiguration();
        var source = new org.apache.ibatis.builder.SqlSourceBuilder(configuration)
            .parse(sql, java.util.Map.class, java.util.Map.of());
        var bound = source.getBoundSql(java.util.Map.of("ew", query));
        assertEquals(query.getParamNameValuePairs().size(), bound.getParameterMappings().size());
        String parsed = assertDoesNotThrow(() -> tenantParser().parserSingle(bound.getSql(), null));
        assertTrue(parsed.contains("AND tenant_id = 10"), "真实拦截器必须追加租户限制");
        assertEquals(bound.getSql().chars().filter(c -> c == '?').count(),
            parsed.chars().filter(c -> c == '?').count(), "租户解析不能丢失绑定参数");
        assertTrue(parsed.contains("ORDER BY id DESC"));
    }

    @BeforeAll static void metadata() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "asset-search-test");
        TableInfoHelper.initTableInfo(assistant, AiImageGenerationAssetDO.class);
        TableInfoHelper.initTableInfo(assistant, AiImageGenerationTaskDO.class);
        TableInfoHelper.initTableInfo(assistant, AiImageGenerationItemDO.class);
    }

    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(10L);
        var user = new LoginUser(); user.setId(20L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null));
        assets = mock(AiImageGenerationAssetMapper.class);
        tasks = mock(AiImageGenerationTaskMapper.class);
        items = mock(AiImageGenerationItemMapper.class);
        service = new AiBusinessAssetApiImpl(assets, tasks, items);
    }

    @AfterEach void clear() {
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    private void completed() {
        var task = new AiImageGenerationTaskDO(); task.setId(30L);
        task.setTenantId(10L); task.setUserId(99L); task.setStatus("RUNNING");
        when(tasks.selectList(any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<?> query = invocation.getArgument(0);
            String sql = query.getSqlSegment();
            assertTrue(sql.contains("tenant_id ="));
            assertFalse(sql.contains("user_id") || sql.contains("status"), "共享资产不限制创建人或主任务状态");
            assertEquals(List.of(10L), List.copyOf(query.getParamNameValuePairs().values()));
            return List.of(task);
        });
        var item = new AiImageGenerationItemDO(); item.setId(40L);
        when(items.selectList(any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<?> query = invocation.getArgument(0);
            String sql = query.getSqlSegment();
            assertTrue(sql.contains("tenant_id =") && sql.contains("task_id IN") && sql.contains("execution_status ="));
            assertTrue(query.getParamNameValuePairs().values().containsAll(List.of(10L, 30L, "SUCCEEDED")));
            return List.of(item);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"生成资产-27", "生成资产-26", "资产-26", "生成资产-", "资产-2", "中文", "27", "aB12", "https://example/a.png", "中' OR 1=1 --", "' OR 1=1 --"})
    void keywordUsesBoundAsciiHashAndDisplayName(String keyword) {
        completed();
        var begin = LocalDateTime.of(2026, 10, 1, 0, 0);
        when(assets.selectPage(any(PageParam.class), any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<?> query = invocation.getArgument(1);
            String sql = query.getSqlSegment();
            boolean ascii = keyword.chars().allMatch(c -> c <= 0x7f);
            assertEquals(ascii, sql.contains("content_hash LIKE #{"));
            assertFalse(sql.contains("CONVERT(") || sql.contains("CHARACTER SET"));
            assertTrue(sql.contains("url LIKE #{"));
            assertTrue(sql.contains("OR CAST(id AS CHAR) LIKE #{"));
            assertTrue(sql.contains("OR CONCAT(#{") && sql.contains(", id) LIKE #{"));
            assertTrue(sql.contains(ascii ? "AND (content_hash LIKE" : "AND (url LIKE"),
                "所有 OR 搜索必须位于权限条件之内，不能以 OR 开始");
            assertFalse(sql.contains(keyword));
            assertTrue(sql.contains("tenant_id =") && sql.contains("task_id IN") && sql.contains("item_id IN"));
            assertTrue(sql.contains("asset_type =") && sql.contains("mime_type LIKE") && sql.contains("create_time BETWEEN"));
            assertTrue(sql.contains("ORDER BY id DESC"));
            var values = query.getParamNameValuePairs().values();
            assertTrue(values.containsAll(List.of(10L, 30L, 40L, "IMAGE", "image/%", begin, begin.plusDays(1), "生成资产-")));
            assertEquals(ascii ? 4L : 3L, values.stream().filter(("%" + keyword + "%")::equals).count());
            assertTenantParses(query);
            return new PageResult<>(List.of(), 0L);
        });
        service.pageOwnCompletedAssets(new PageParam(), " image/ ", new LocalDateTime[]{begin, begin.plusDays(1)}, " " + keyword + " ");
        verify(assets).selectPage(any(PageParam.class), any(Wrapper.class));
    }

    @Test void emptyKeywordAndOptionalTypeDoNotAddSearch() {
        completed();
        when(assets.selectPage(any(PageParam.class), any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<?> query = invocation.getArgument(1);
            assertFalse(query.getSqlSegment().contains("LIKE"));
            assertFalse(query.getSqlSegment().contains("CONCAT"));
            assertTenantParses(query);
            return new PageResult<>(List.of(), 0L);
        });
        for (String keyword : new String[]{null, "", "  "})
            service.pageOwnCompletedAssets(new PageParam(), null, null, keyword);
    }

    @Test void anonymousDoesNotQuery() {
        SecurityContextHolder.clearContext();
        assertEquals(0L, service.pageOwnCompletedAssets(new PageParam(), null, null, "生成资产-27").getTotal());
        verifyNoInteractions(assets, tasks, items);
    }

    @Test void noTenantTasksDoesNotQueryAssets() {
        when(tasks.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertEquals(0L, service.pageOwnCompletedAssets(new PageParam(), null, null, "生成资产-27").getTotal());
        verifyNoInteractions(items, assets);
    }

    @Test void noCompletedItemsDoesNotQueryAssets() {
        completed();
        when(items.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertEquals(0L, service.pageOwnCompletedAssets(new PageParam(), null, null, "生成资产-27").getTotal());
        verifyNoInteractions(assets);
    }

    private AiImageGenerationAssetDO sharedImage(String taskStatus, String itemStatus) {
        var asset = new AiImageGenerationAssetDO();
        asset.setId(50L); asset.setTenantId(10L); asset.setTaskId(30L); asset.setItemId(40L);
        asset.setAssetType("IMAGE"); asset.setMimeType("image/png"); asset.setFileId(60L);
        var task = new AiImageGenerationTaskDO();
        task.setId(30L); task.setTenantId(10L); task.setUserId(99L); task.setStatus(taskStatus);
        var item = new AiImageGenerationItemDO();
        item.setId(40L); item.setTenantId(10L); item.setTaskId(30L); item.setExecutionStatus(itemStatus);
        when(assets.selectById(50L)).thenReturn(asset);
        when(tasks.selectById(30L)).thenReturn(task);
        when(items.selectById(40L)).thenReturn(item);
        return asset;
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNNING", "REQUIRES_REVIEW", "FINISHED", "SUCCEEDED"})
    void sharedSuccessfulImageCanBeCollectedBeforeBatchCompletes(String status) {
        sharedImage(status, "SUCCEEDED");
        assertEquals(50L, service.getOwnCompletedImage(50L).id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNNING", "FAILED", "UNKNOWN"})
    void unsuccessfulItemCannotBeCollected(String status) {
        sharedImage("RUNNING", status);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
    }

    @Test void sharedListReturnsOtherUsersSuccessfulOutput() {
        completed();
        var asset = new AiImageGenerationAssetDO(); asset.setId(50L); asset.setItemId(40L);
        when(assets.selectPage(any(PageParam.class), any(Wrapper.class)))
            .thenReturn(new PageResult<>(List.of(asset), 1L));
        var result = service.pageOwnCompletedAssets(new PageParam(), null, null, null);
        assertEquals(1L, result.getTotal());
        assertEquals(50L, result.getList().get(0).id());
    }

    @Test void sharedImageStillRejectsCrossTenantAndAnonymousAccess() {
        var asset = sharedImage("RUNNING", "SUCCEEDED");
        asset.setTenantId(11L);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
        asset.setTenantId(10L);
        SecurityContextHolder.clearContext();
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
    }

    @Test void sharedImageStillValidatesRelatedTenantAndTask() {
        sharedImage("RUNNING", "SUCCEEDED");
        var task = tasks.selectById(30L);
        task.setTenantId(11L);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
        task.setTenantId(10L);
        var item = items.selectById(40L);
        item.setTenantId(11L);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
        item.setTenantId(10L); item.setTaskId(31L);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
    }

    @Test void collectionStillRequiresImageAndFileId() {
        var asset = sharedImage("RUNNING", "SUCCEEDED");
        asset.setAssetType("VIDEO");
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
        asset.setAssetType("IMAGE"); asset.setFileId(null);
        assertThrows(IllegalArgumentException.class, () -> service.getOwnCompletedImage(50L));
    }
}