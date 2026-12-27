package com.ydata.aicoding.lab01;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ydata.aicoding.lab01.domain.CreateOrderRequest;
import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;
import com.ydata.aicoding.lab01.domain.TransitionRequest;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrderStateMachinePublicTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM order_audit_logs");
        jdbcTemplate.execute("DELETE FROM idempotency_records");
        jdbcTemplate.execute("DELETE FROM work_orders");
    }

    @Test
    void happyPathCreateApproveStartCompleteAndGet() throws Exception {
        CreateOrderRequest createReq = new CreateOrderRequest("Production DB Migration", "alice");
        MvcResult createResult = mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "pub-key-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn();

        WorkOrder created = objectMapper.readValue(createResult.getResponse().getContentAsString(), WorkOrder.class);
        assertNotNull(created.getId());

        mockMvc.perform(post("/api/orders/" + created.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionRequest(OrderAction.APPROVE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mockMvc.perform(post("/api/orders/" + created.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionRequest(OrderAction.START))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"));

        mockMvc.perform(post("/api/orders/" + created.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionRequest(OrderAction.COMPLETE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        MvcResult getResult = mockMvc.perform(get("/api/orders/" + created.getId()))
                .andExpect(status().isOk())
                .andReturn();

        WorkOrder fetched = objectMapper.readValue(getResult.getResponse().getContentAsString(), WorkOrder.class);
        assertEquals(OrderStatus.COMPLETED, fetched.getStatus());

        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_audit_logs WHERE order_id = ?",
                Integer.class,
                created.getId()
        );
        assertEquals(Integer.valueOf(4), auditCount);
    }
}
