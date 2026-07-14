package com.colab.kolabshop;

import com.colab.kolabshop.service.HermesAgentClient;
import com.colab.kolabshop.service.HermesAvailabilityResult;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "kolab.web.page-fetch-enabled=false"
})
@AutoConfigureMockMvc
class AvailabilityCheckHermesDispatchTests {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private HermesAgentClient hermesAgentClient;

    @Test
    void dispatchesHermesForUnverifiedSupplierButKeepsResultForReview() throws Exception {
        when(hermesAgentClient.isConfigured()).thenReturn(true);
        when(hermesAgentClient.checkAvailability(anyLong(), any(), any()))
                .thenReturn(new HermesAvailabilityResult(
                        "succeeded",
                        true,
                        "Acetone suitable for HPLC, >=99.9%",
                        "stock visible on supplier page",
                        "ships after supplier confirmation",
                        "supplier price visible",
                        "https://www.sigmaaldrich.com/KR/ko/product/sigald/270725",
                        Instant.now(),
                        0.92,
                        List.of(),
                        "run-test",
                        "MFCD00008765 270725-2L stock visible on supplier page"
                ));

        String created = mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "270725",
                                  "product_name": "Acetone suitable for HPLC, >=99.9%",
                                  "quantity": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("running"))
                .andExpect(jsonPath("$.supplier_id").value("merck"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        verify(hermesAgentClient, timeout(1000))
                .checkAvailability(anyLong(), any(), any(SupplierProfile.class));

        long id = objectMapper.readTree(created).get("id").asLong();
        mockMvc.perform(get("/api/availability-checks/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("merck"))
                .andExpect(jsonPath("$.warnings").value(hasItem(containsString("검증되지 않은 공급사 프로필"))));
    }
}
