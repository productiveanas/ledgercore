package com.productiveanas.ledgercore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.productiveanas.ledgercore.config.SecurityConfig;
import com.productiveanas.ledgercore.service.LedgerService;
import com.productiveanas.ledgercore.service.LedgerService.TransferCommand;
import com.productiveanas.ledgercore.service.LedgerService.TransferResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ledgercore_it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "ledgercore.security.writer-api-key=test-writer-key",
        "ledgercore.security.auditor-api-key=test-auditor-key"
})
class LedgerCoreIntegrationTest {

    private static final String WRITER = "test-writer-key";
    private static final String AUDITOR = "test-auditor-key";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LedgerService ledgerService;

    @Test
    void enforcesRbacAndApiKeyAuthentication() throws Exception {
        // Missing key -> 401
        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));

        // Bad key -> 401
        mockMvc.perform(get("/api/v1/accounts").header(SecurityConfig.API_KEY_HEADER, "wrong-key"))
                .andExpect(status().isUnauthorized());

        // Public actuator health -> 200
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        // Auditor cannot write -> 403
        mockMvc.perform(post("/api/v1/accounts")
                        .header(SecurityConfig.API_KEY_HEADER, AUDITOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"ACC-SEC-1","ownerName":"Blocked","currency":"USD","initialBalanceMinor":1000}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, AUDITOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"k-block","sourceAccountId":"A","destinationAccountId":"B","amountMinor":10,"currency":"USD"}
                                """))
                .andExpect(status().isForbidden());

        // Auditor can read invariant -> 200
        mockMvc.perform(get("/api/v1/audit/invariant")
                        .header(SecurityConfig.API_KEY_HEADER, AUDITOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanced").value(true));
    }

    @Test
    void validatesTransfersExportsEscapedIso20022AndSurvivesReplayStorm() throws Exception {
        // Create accounts including XML special characters to prove XML injection escaping
        mockMvc.perform(post("/api/v1/accounts")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"ACC-ALPHA","ownerName":"Alpha & Co <Treasury>","currency":"USD","initialBalanceMinor":50000}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceMinor").value(50000));

        mockMvc.perform(post("/api/v1/accounts")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"ACC-BETA","ownerName":"Beta Holdings","currency":"USD","initialBalanceMinor":10000}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/accounts")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"ACC-EUR","ownerName":"Euro Vault","currency":"EUR","initialBalanceMinor":10000}
                                """))
                .andExpect(status().isCreated());

        // Validation: same account -> 400
        mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"bad-same","sourceAccountId":"ACC-ALPHA","destinationAccountId":"ACC-ALPHA","amountMinor":100,"currency":"USD"}
                                """))
                .andExpect(status().isBadRequest());

        // Validation: currency mismatch -> 400
        mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"bad-ccy","sourceAccountId":"ACC-ALPHA","destinationAccountId":"ACC-EUR","amountMinor":100,"currency":"USD"}
                                """))
                .andExpect(status().isBadRequest());

        // Insufficient funds -> 422
        mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"bad-funds","sourceAccountId":"ACC-BETA","destinationAccountId":"ACC-ALPHA","amountMinor":999999,"currency":"USD"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_FUNDS"));

        // Valid transfer -> 201 Created
        String createBody = mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"tx-xml-001","sourceAccountId":"ACC-ALPHA","destinationAccountId":"ACC-BETA","amountMinor":12505,"currency":"USD","reference":"Invoice #42 & Settlement <OK>"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.replayed").value(false))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        JsonNode txNode = objectMapper.readTree(createBody);
        String entryId = txNode.get("entryId").asText();

        // Idempotency replay with different payload -> 409 Conflict
        mockMvc.perform(post("/api/v1/transfers")
                        .header(SecurityConfig.API_KEY_HEADER, WRITER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"tx-xml-001","sourceAccountId":"ACC-ALPHA","destinationAccountId":"ACC-BETA","amountMinor":9999,"currency":"USD"}
                                """))
                .andExpect(status().isConflict());

        // Export ISO 20022 pacs.008.001.08 XML and parse strictly with DOM parser
        String xml = mockMvc.perform(get("/api/v1/entries/" + entryId + "/pacs008")
                        .header(SecurityConfig.API_KEY_HEADER, AUDITOR))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andReturn().getResponse().getContentAsString();

        var dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        assertThat(doc.getDocumentElement().getNamespaceURI())
                .isEqualTo("urn:iso:std:iso:20022:tech:xsd:pacs.008.001.08");
        assertThat(doc.getElementsByTagName("IntrBkSttlmAmt").item(0).getTextContent()).isEqualTo("125.05");
        assertThat(doc.getElementsByTagName("Nm").item(0).getTextContent()).isEqualTo("Alpha & Co <Treasury>");
        assertThat(doc.getElementsByTagName("Ustrd").item(0).getTextContent()).isEqualTo("Invoice #42 & Settlement <OK>");

        // 50x simultaneous Virtual-Thread idempotency replay storm
        int stormSize = 50;
        CountDownLatch ready = new CountDownLatch(stormSize);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger replayedCount = new AtomicInteger();
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < stormSize; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        TransferResult r = ledgerService.transfer(new TransferCommand(
                                "storm-key-50x", "ACC-ALPHA", "ACC-BETA", 2500L, "USD", "Replay storm"));
                        if (r.replayed()) replayedCount.incrementAndGet();
                        else createdCount.incrementAndGet();
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (var f : futures) f.get();
        }

        assertThat(errors).isEmpty();
        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(replayedCount.get()).isEqualTo(stormSize - 1);

        // Alpha: 50000 - 12505 - 2500 = 34995; Beta: 10000 + 12505 + 2500 = 25005
        assertThat(ledgerService.getAccount("ACC-ALPHA").getBalanceMinor()).isEqualTo(34995L);
        assertThat(ledgerService.getAccount("ACC-BETA").getBalanceMinor()).isEqualTo(25005L);

        var audit = ledgerService.verifyGlobalInvariant();
        assertThat(audit.balanced()).isTrue();
        assertThat(audit.globalDebitsMinor()).isEqualTo(audit.globalCreditsMinor());
        assertThat(audit.totalCustomerBalancesMinor()).isEqualTo(audit.totalIssuedMinor());
    }
}
