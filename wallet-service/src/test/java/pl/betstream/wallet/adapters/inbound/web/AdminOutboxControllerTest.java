package pl.betstream.wallet.adapters.inbound.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.wallet.application.port.in.InspectOutbox;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxState;

/** GET /admin/outbox. */
@WebMvcTest(AdminOutboxController.class)
class AdminOutboxControllerTest {

    private static final UUID ID = UUID.fromString("0f1e2d3c-4b5a-4968-8776-655443322110");
    private static final UUID BET = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private InspectOutbox inspectOutbox;

    @Test
    void recordsAsJson() throws Exception {
        when(inspectOutbox.recent(Optional.empty(), 50)).thenReturn(List.of(
                new OutboxRecordView(ID, BET, "wallet.funds-reserved", BET.toString(), OutboxState.SENT,
                        Instant.parse("2026-12-03T10:00:00Z"), Instant.parse("2026-12-03T10:00:01Z"),
                        "{\"betId\":\"x\"}"),
                new OutboxRecordView(BET, ID, "wallet.funds-rejected", "m", OutboxState.PENDING,
                        Instant.parse("2026-12-03T09:00:00Z"), null, "{}")));

        mvc.perform(get("/admin/outbox"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        [{"id":"%s","aggregateId":"%s","topic":"wallet.funds-reserved","messageKey":"%s","status":"SENT",
                          "createdAt":"2026-12-03T10:00:00Z","sentAt":"2026-12-03T10:00:01Z",
                          "payload":"{\\"betId\\":\\"x\\"}"},
                         {"id":"%s","aggregateId":"%s","topic":"wallet.funds-rejected","messageKey":"m","status":"PENDING",
                          "createdAt":"2026-12-03T09:00:00Z","sentAt":null,"payload":"{}"}]
                        """.formatted(ID, BET, BET, BET, ID), true));
    }

    @Test
    void limitDefaultsToFiftyAndNoFilter() throws Exception {
        mvc.perform(get("/admin/outbox")).andExpect(status().isOk());

        verify(inspectOutbox).recent(Optional.empty(), 50);
    }

    @Test
    void explicitLimitAndStatusArePassedOn() throws Exception {
        mvc.perform(get("/admin/outbox").param("limit", "10").param("status", "PENDING"))
                .andExpect(status().isOk());

        verify(inspectOutbox).recent(Optional.of(OutboxState.PENDING), 10);
    }

    @ParameterizedTest
    @CsvSource({"limit,0", "limit,501", "limit,ten", "status,FOO", "status,LOST"})
    void invalidParameterIs400ProblemDetail(String name, String value) throws Exception {
        mvc.perform(get("/admin/outbox").param(name, value))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(inspectOutbox);
    }
}
