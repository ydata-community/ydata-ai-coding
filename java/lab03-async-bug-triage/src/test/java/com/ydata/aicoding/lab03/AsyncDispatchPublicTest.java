package com.ydata.aicoding.lab03;

import com.ydata.aicoding.lab03.context.TenantContext;
import com.ydata.aicoding.lab03.domain.DispatchResult;
import com.ydata.aicoding.lab03.service.AsyncDispatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class AsyncDispatchPublicTest {

    @Autowired
    private AsyncDispatchService asyncDispatchService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        jdbcTemplate.execute("DELETE FROM dispatch_tasks");
    }

    @Test
    void singleSequentialRequestSucceedsAndPersistsTask() {
        DispatchResult result = asyncDispatchService.processBatch("tenantA", "task-pub-1", "order-42");

        assertEquals("task-pub-1", result.getTaskId());
        assertEquals("tenantA", result.getObservedTenantId());
        assertEquals("enriched:order-42", result.getEnrichedResult());

        Integer persisted = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dispatch_tasks WHERE task_id = ?",
                Integer.class,
                "task-pub-1"
        );
        assertEquals(Integer.valueOf(1), persisted);
    }
}
