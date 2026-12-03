package pl.betstream.wallet.adapters.inbound.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.wallet.application.port.in.ListWallets;
import pl.betstream.wallet.application.port.out.WalletSummary;

/** GET /admin/wallets. */
@WebMvcTest(AdminWalletsController.class)
class AdminWalletsControllerTest {

    private static final UUID A = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");
    private static final UUID B = UUID.fromString("7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ListWallets listWallets;

    @Test
    void walletsAsJsonWithScaleTwoAmounts() throws Exception {
        when(listWallets.recent(100)).thenReturn(List.of(
                new WalletSummary(B, new BigDecimal("0.00"), new BigDecimal("10.00"),
                        Instant.parse("2026-12-03T10:05:00Z")),
                new WalletSummary(A, new BigDecimal("70.00"), new BigDecimal("30.00"),
                        Instant.parse("2026-12-03T10:00:00Z"))));

        mvc.perform(get("/admin/wallets"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        [{"userId":"%s","available":0.00,"reserved":10.00,"createdAt":"2026-12-03T10:05:00Z"},
                         {"userId":"%s","available":70.00,"reserved":30.00,"createdAt":"2026-12-03T10:00:00Z"}]
                        """.formatted(B, A), true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"available\":70.00")));
    }

    @Test
    void noWalletsIsAnEmptyArray() throws Exception {
        when(listWallets.recent(100)).thenReturn(List.of());

        mvc.perform(get("/admin/wallets"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", true));
    }

    @Test
    void explicitLimitIsPassedOn() throws Exception {
        mvc.perform(get("/admin/wallets").param("limit", "5")).andExpect(status().isOk());

        verify(listWallets).recent(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "501", "ten"})
    void invalidLimitIs400ProblemDetail(String limit) throws Exception {
        mvc.perform(get("/admin/wallets").param("limit", limit))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(listWallets);
    }
}
