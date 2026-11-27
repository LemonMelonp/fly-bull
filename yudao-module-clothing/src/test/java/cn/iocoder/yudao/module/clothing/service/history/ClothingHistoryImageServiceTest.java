package cn.iocoder.yudao.module.clothing.service.history;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImagePageReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingMaterialDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.*;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.ClothingMaterialMapper;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.service.file.FileService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingHistoryImageServiceTest {
    private ClothingHistoryImageServiceImpl service;
    private ClothingTaskMapper tasks;
    private ClothingMaterialMapper materials;
    private AiImageGenerationItemMapper items;
    private AiImageGenerationAssetMapper assets;
    private ClothingMaterialDO material;
    private Map<String, Object> style;

    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(10L);
        for (Class<?> type : List.of(ClothingTaskDO.class, ClothingTaskNodeRecordDO.class,
                ClothingMaterialDO.class, AiImageGenerationItemDO.class, AiImageGenerationAssetDO.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "history-test"), type);
        }
        tasks = mock(ClothingTaskMapper.class);
        var records = mock(ClothingTaskNodeRecordMapper.class);
        materials = mock(ClothingMaterialMapper.class);
        items = mock(AiImageGenerationItemMapper.class);
        assets = mock(AiImageGenerationAssetMapper.class);
        service = new ClothingHistoryImageServiceImpl(tasks, records, materials, items, assets,
                mock(FileMapper.class), mock(FileService.class));
        var task = new ClothingTaskDO(); task.setId(1L); task.setStyleNo("123");
        when(tasks.selectList(any())).thenReturn(List.of(task));
        style = new HashMap<>(); style.put("styleName", "苹果童装");
        style.put("clothingImages", List.of("/record.png"));
        var record = new ClothingTaskNodeRecordDO(); record.setId(2L); record.setBusinessId(1L);
        record.setFormVariables(Map.of("styles", List.of(style)));
        when(records.selectList(any())).thenReturn(List.of(record));
        material = new ClothingMaterialDO(); material.setId(3L); material.setStyleNo("123");
        material.setName("苹果素材"); material.setUrl("/material.png");
        when(materials.selectList(any())).thenReturn(List.of(material));
        var item = new AiImageGenerationItemDO(); item.setId(4L); item.setStyleNo("123");
        when(items.selectList(any())).thenReturn(List.of(item));
        var asset = new AiImageGenerationAssetDO(); asset.setId(5L); asset.setItemId(4L); asset.setUrl("/asset.png");
        when(assets.selectList(any())).thenReturn(List.of(asset));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private cn.iocoder.yudao.framework.common.pojo.PageResult<cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageRespVO> search(String keyword) {
        var req = new ClothingHistoryImagePageReqVO(); req.setStyleNo(" 123 ");
        req.setKeyword(keyword); req.setPageNo(1); req.setPageSize(100);
        return service.page(req);
    }
    @Test void chineseNamesMatchAcrossRecordAndMaterialButDoNotInventAiContent() {
        assertEquals(2L, search(" 苹果 ").getTotal());
        assertEquals(0L, search("香蕉").getTotal());
    }
    @Test void emptyKeywordIncludesAllSources() {
        assertEquals(3L, search(null).getTotal());
        assertEquals(3L, search("   ").getTotal());
    }
    @Test void nullNamesAreSafeAndUrlStillMatches() {
        material.setName(null); style.put("styleName", null);
        assertEquals(0L, search("苹果").getTotal());
        assertEquals(3L, search(".png").getTotal());
        material.setUrl(null);
        assertEquals(2L, search(null).getTotal());
    }
    @Test void aiDisplayNameAndItemStyleContextAreSearchable() {
        var page = search("生成资产-5");
        assertEquals(1L, page.getTotal());
        assertEquals("生成资产-5", page.getList().get(0).getStyleName());
        assertEquals("123", page.getList().get(0).getStyleNo());
        assertEquals(1L, search("123").getTotal());
        assertEquals(1L, search("asset.png").getTotal());
    }
    @Test void queryKeepsTenantAndExistingStyleSemantics() {
        search("苹果");
        verify(tasks).selectList(argThat(q -> scoped(q, "style_no LIKE", "%123%")));
        verify(materials).selectList(argThat(q -> scoped(q, "style_no =", "123")));
        verify(items).selectList(argThat(q -> scoped(q, "style_no =", "123")
                && ((LambdaQueryWrapper<?>) q).getParamNameValuePairs().containsValue("SUCCEEDED")));
        verify(assets).selectList(argThat(q -> scoped(q, "item_id IN", 4L)));
    }
    private boolean scoped(Object raw, String sql, Object value) {
        var q = (LambdaQueryWrapper<?>) raw;
        return q.getSqlSegment().contains("tenant_id =") && q.getSqlSegment().contains(sql)
                && q.getParamNameValuePairs().containsValue(10L) && q.getParamNameValuePairs().containsValue(value);
    }

        @Test void approvedModeUsesExactTenantScopedMainStyleAndPaginatesAllCandidates() throws Exception {
        var approved = mock(cn.iocoder.yudao.module.bpm.service.task.BpmApprovedStyleOutputService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "approvedStyleOutputService", approved);
        var task = new ClothingTaskDO(); task.setId(1L); task.setTenantId(10L);
        task.setStyleNo("123"); task.setProcessInstanceId("p1");
        var other = new ClothingTaskDO(); other.setId(2L); other.setTenantId(11L); other.setStyleNo("123");
        var similar = new ClothingTaskDO(); similar.setId(3L); similar.setTenantId(10L); similar.setStyleNo("1234");
        when(tasks.selectList(any())).thenReturn(List.of(task, other, similar));
        List<String> urls = java.util.stream.IntStream.range(0, 10002).mapToObj(i -> "https://test/" + i + ".png").toList();
        when(approved.approvedRetouchHistory("p1", 10L)).thenReturn(List.of(
            new cn.iocoder.yudao.module.bpm.service.task.BpmApprovedStyleOutputService.ApprovedRetouchHistory(
                "audit", "review", "任意审核名", new Date(), Map.of("items", List.of(
                    Map.of("styleName", "修图款", "retouchedImages", urls))))));
        var req = new ClothingHistoryImagePageReqVO(); req.setStyleNo(" 123 "); req.setMode("APPROVED_RETOUCH");
        req.setPageNo(101); req.setPageSize(100);
        var page = service.page(req);
        assertEquals(10002L, page.getTotal()); assertEquals(2, page.getList().size());
        assertEquals("https://test/10001.png", page.getList().get(1).getUrl());
        verify(tasks).selectList(argThat(q -> scoped(q, "style_no =", "123") && !((LambdaQueryWrapper<?>) q).getSqlSegment().contains("LIKE")));
        verifyNoInteractions(materials, items, assets);
        var download = new cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageDownloadReqVO();
        download.setStyleNo("123"); download.setMode("APPROVED_RETOUCH");
        var selected = new cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageDownloadReqVO.Item();
        selected.setId(1L); selected.setNodeKey("review"); selected.setImageType("retouchedImages"); selected.setUrl(urls.get(10001));
        download.setItems(List.of(selected));
        // 超过一万条的候选仍通过授权校验，随后因模拟文件库为空被拒绝。
        assertEquals("图片未登记在系统文件库或文件类型不受支持",
            assertThrows(IllegalArgumentException.class, () -> service.download(download)).getMessage());
        when(approved.approvedRetouchHistory("p1", 10L)).thenReturn(List.of());
        assertEquals("存在无权下载或已失效的历史图片",
            assertThrows(IllegalArgumentException.class, () -> service.download(download)).getMessage());
        }
}