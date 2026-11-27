package cn.iocoder.yudao.module.clothing.service.evaluation;

import cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.evaluation.ClothingImageEvaluationMapper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ClothingImageEvaluationSchemaTest {
    @Test void actualSchemaIsIdempotentAndSeparatesAuthorsRoundsAndTenantsAndPersistsClearedStars() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("sql/mysql/clothing-image-evaluation.sql"))) root = root.getParent();
        assertNotNull(root);
        String sql = Files.readString(root.resolve("sql/mysql/clothing-image-evaluation.sql"))
                .replace("bit(1)", "boolean").replace("b'0'", "false")
                .replaceFirst("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='[^']*'", "");
        var dataSource = new org.apache.ibatis.datasource.unpooled.UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:evaluation-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment("test",
                new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), dataSource));
        configuration.addMapper(ClothingImageEvaluationMapper.class);
        var factory = new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(configuration);
        try (var session = factory.openSession(true); var statement = session.getConnection().createStatement()) {
            statement.execute(sql); statement.execute(sql);
            var mapper = session.getMapper(ClothingImageEvaluationMapper.class);
            mapper.insert(row(1L, "task-1", 7L, 1L).setMainStyleNo("display-only").setMainImageLabel("主图3-1"));
            assertEquals(3, mapper.selectById(1L).getMainImageNo());
            assertNull(mapper.selectById(1L).getMainStyleNo());
            assertNull(mapper.selectById(1L).getMainImageLabel());
            assertEquals(1L, mapper.forTaskForUpdate("task-1", 7L).get(0).getId());
            assertTrue(mapper.forTaskForUpdate("other-task", 7L).isEmpty());
            assertTrue(mapper.forTaskForUpdate("task-1", 8L).isEmpty());
            mapper.insert(row(2L, "task-1", 8L, 1L));
            mapper.insert(row(3L, "task-2", 7L, 1L));
            mapper.insert(row(4L, "task-1", 7L, 2L));
            assertThrows(org.apache.ibatis.exceptions.PersistenceException.class, () -> mapper.insert(row(5L, "task-1", 7L, 1L)));
            var update = new ClothingImageEvaluationDO().setId(1L).setRating(null).setMainImageNo(null);
            update.setUpdateTime(java.time.LocalDateTime.now());
            mapper.updateById(update);
            var cleared = mapper.selectById(1L);
            assertNull(cleared.getRating());
            assertNull(cleared.getMainImageNo());
            assertEquals("保留评论", cleared.getCommentText());
            assertEquals(4L, mapper.selectCount(null));
            mapper.insert(row(6L, "retouch-review-1", 7L, 1L).setStage("RETOUCH_REVIEW").setRating(null));
            var retouch = mapper.forRetouchStyles("p", java.util.Set.of("s1"));
            assertEquals(1, retouch.size()); assertNull(retouch.get(0).getRating());
            assertEquals("保留评论", retouch.get(0).getCommentText());
            assertTrue(mapper.forRetouchStyles("p", java.util.Set.of("someone-else")).isEmpty());
            assertTrue(mapper.forRetouchStyles("other-process", java.util.Set.of("s1")).isEmpty());
            mapper.insert(row(7L, "action-review", 7L, 1L).setStatus("SUBMITTED").setStyleId("generated-id"));
            assertEquals(java.util.List.of(7L), mapper.forMainImageLabels("p", java.util.Set.of("action-review"))
                    .stream().map(ClothingImageEvaluationDO::getId).toList());
            assertTrue(mapper.forMainImageLabels("other-process", java.util.Set.of("action-review")).isEmpty());
            assertTrue(mapper.forMainImageLabels("p", java.util.Set.of("retouch-review-1")).isEmpty());
            var sources = mapper.forRetouchSourceImages("p", java.util.Set.of("s1"), java.util.Set.of("https://test/image.png"));
            assertEquals(java.util.List.of(7L), sources.stream().map(ClothingImageEvaluationDO::getId).toList());
            assertTrue(mapper.forRetouchSourceImages("p", java.util.Set.of("other"), java.util.Set.of("https://test/image.png")).isEmpty());
            assertTrue(mapper.forRetouchSourceImages("other", java.util.Set.of("s1"), java.util.Set.of("https://test/image.png")).isEmpty());
            assertTrue(mapper.forRetouchSourceImages("p", java.util.Set.of("s1"), java.util.Set.of("https://test/other.png")).isEmpty());
        }
    }
    private static ClothingImageEvaluationDO row(Long id, String task, Long user, Long tenant) {
        var row = new ClothingImageEvaluationDO().setId(id).setTaskId(task).setUserId(user)
                .setProcessInstanceId("p").setNodeKey("review").setField("reviewField").setStage("REVIEW")
                .setStyleId("s1").setSourceStyleId("s1").setBatchId("batch-1").setResultId("r1")
                .setImageUrl("https://test/image.png").setImageKey("a".repeat(64)).setUserName("审核人")
                .setRating(4).setMainImageNo(3).setCommentText("保留评论").setVersion(1).setStatus("DRAFT").setOutcome("");
        row.setTenantId(tenant);
        // 独立 MyBatis 测试没有 Spring 的审计字段填充器。
        row.setCreateTime(java.time.LocalDateTime.now()); row.setUpdateTime(java.time.LocalDateTime.now());
        return row;
    }
}
