package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实关系库验证返工轮次唯一性，避免仅用 mapper mock 漏掉原唯一索引冲突。 */
class BpmStyleAssignmentBatchSchemaTest {
    @Test void upgradeKeepsOriginalDispatchAndAllowsDistinctReviewRounds() throws Exception {
        assertEquals("", new BpmStyleAssignmentBatchDO().getReworkSourceTaskId());
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("sql/mysql/bpm-style-assignment-rework.sql"))) root = root.getParent();
        assertNotNull(root, "应能找到实际部署用的升级脚本");
        String migration = Files.readString(root.resolve("sql/mysql/bpm-style-assignment-rework.sql"));
        String create = Files.readString(root.resolve("sql/mysql/bpm-style-assignment.sql"));
        assertTrue(create.contains("`target_node_key`, `rework_source_task_id`, `deleted`"));
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:rework_schema_" + UUID.randomUUID() + ";MODE=MySQL")) {
            var statement = connection.createStatement();
            statement.execute("CREATE TABLE bpm_style_assignment_batch (tenant_id bigint, source_task_id varchar(64), "
                    + "target_node_key varchar(128), deleted boolean)");
            statement.execute("CREATE UNIQUE INDEX uk_source_target ON bpm_style_assignment_batch "
                    + "(tenant_id, source_task_id, target_node_key, deleted)");
            statement.execute("INSERT INTO bpm_style_assignment_batch VALUES (1, 'dispatch', 'retouch', false)");
            // H2 不支持 MySQL 合并 ALTER：按脚本中的同一组列/索引定义逐条执行。
            for (String line : migration.lines().map(String::trim).toList()) {
                if (line.startsWith("ADD COLUMN") || line.startsWith("ADD UNIQUE KEY")) {
                    statement.execute("ALTER TABLE bpm_style_assignment_batch " + line.replaceFirst("[,;]$", ""));
                } else if (line.startsWith("DROP INDEX")) {
                    statement.execute(line.replaceFirst(",$", ""));
                }
            }
            try (var rows = statement.executeQuery("SELECT rework_source_task_id FROM bpm_style_assignment_batch")) {
                assertTrue(rows.next()); assertEquals("", rows.getString(1));
            }
            insert(connection, 1, "review-1");
            insert(connection, 1, "review-2");
            assertThrows(SQLException.class, () -> insert(connection, 1, "review-1"));
            assertThrows(SQLException.class, () -> insert(connection, 1, ""));
            insert(connection, 2, "review-1");
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM bpm_style_assignment_batch WHERE tenant_id=1")) {
                assertTrue(rows.next()); assertEquals(3, rows.getInt(1));
            }
        }
    }

    private static void insert(Connection connection, long tenant, String reviewTask) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO bpm_style_assignment_batch "
                + "(tenant_id, source_task_id, target_node_key, rework_source_task_id, deleted) VALUES (?, 'dispatch', 'retouch', ?, false)")) {
            statement.setLong(1, tenant); statement.setString(2, reviewTask); statement.executeUpdate();
        }
    }
}
