package com.gamenews.pricing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Game;
import com.gamenews.articles.GameRepository;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:itad-integration;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "integration.itad.enabled=true", "integration.itad.api-key=local-test-key", "integration.itad.scheduling-enabled=false"
})
@AutoConfigureMockMvc
class ItadPriceIntegrationTest {
    private static final String PAID_ID = "018d937f-012f-73b8-ab2c-898516969e6a";
    private static final String FREE_ID = "018d937f-112f-73b8-ab2c-898516969e6a";
    private static final String EMPTY_ID = "018d937f-212f-73b8-ab2c-898516969e6a";
    private static final String ALL_SYNC = "/api/admin/prices/sync";
    private static final String DEAL = "https://isthereanydeal.com/redirect/test?affiliate=example&source=price";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired GameRepository games;
    @Autowired GamePriceSnapshotRepository snapshots;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired ItadProperties properties;
    @Autowired ItadSyncLease lease;
    @MockitoBean ItadGateway gateway;

    private long paid;
    private String admin;

    @BeforeEach void prepare() throws Exception {
        snapshots.deleteAllInBatch();
        games.deleteAllInBatch();
        users.deleteAllInBatch();
        paid = game("유료 게임", 100L);
        admin = login("price-admin@example.com", UserAccount.Role.ADMIN);
    }

    @Test void 목록은캐시만읽고단건조회는국가별가격과미판매및미연동을구분한다() throws Exception {
        long free = game("무료 게임", 200L);
        long empty = game("판매가 없는 게임", 300L);
        long unmapped = game("연동되지 않은 게임", 400L);
        mvc.perform(get("/api/games/catalog")).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].price.status").value("UNMAPPED"));
        verifyNoInteractions(gateway);

        when(gateway.lookupSteamIds(List.of(100L, 200L, 300L, 400L))).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Map.of(100L, PAID_ID, 200L, FREE_ID, 300L, EMPTY_ID);
        });
        when(gateway.prices(anyList(), eq("KR"))).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(call.<List<String>>getArgument(0)).containsExactly(PAID_ID, FREE_ID, EMPTY_ID);
            return Map.of(PAID_ID, paidQuote(), FREE_ID, priceResult(BigDecimal.ZERO, BigDecimal.ZERO, 0));
        });

        mvc.perform(as(post(ALL_SYNC), admin)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(4))
            .andExpect(jsonPath("$.available").value(2)).andExpect(jsonPath("$.noListing").value(1))
            .andExpect(jsonPath("$.unmapped").value(1)).andExpect(jsonPath("$.failed").value(0));
        assertThat(games.findById(paid).orElseThrow().getItadId()).isEqualTo(PAID_ID);
        mvc.perform(get(prices(paid))).andExpect(status().isOk()).andExpect(jsonPath("$.country").value("KR"))
            .andExpect(jsonPath("$.status").value("AVAILABLE")).andExpect(jsonPath("$.currentPrice").value(39800))
            .andExpect(jsonPath("$.regularPrice").value(60000)).andExpect(jsonPath("$.currency").value("KRW"))
            .andExpect(jsonPath("$.discountPercent").value(34)).andExpect(jsonPath("$.shopName").value("Steam"))
            .andExpect(jsonPath("$.dealUrl").value(DEAL)).andExpect(jsonPath("$.fetchedAt").isNotEmpty());
        mvc.perform(get(prices(paid)).param("country", "US")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("NO_LISTING")).andExpect(jsonPath("$.currentPrice").doesNotExist());
        mvc.perform(get(prices(empty))).andExpect(jsonPath("$.status").value("NO_LISTING"))
            .andExpect(jsonPath("$.currentPrice").doesNotExist());
        mvc.perform(get(prices(unmapped))).andExpect(jsonPath("$.status").value("UNMAPPED"));
        mvc.perform(get(prices(free))).andExpect(jsonPath("$.status").value("AVAILABLE"))
            .andExpect(jsonPath("$.currentPrice").value(0)).andExpect(jsonPath("$.regularPrice").value(0));
    }

    @Test void 재조회실패시기존시각과가격을보존하고기한이끝난가격은숨긴다() throws Exception {
        when(gateway.lookupSteamIds(List.of(100L))).thenReturn(Map.of(100L, PAID_ID));
        when(gateway.prices(List.of(PAID_ID), "KR")).thenReturn(Map.of(PAID_ID, paidQuote()))
            .thenThrow(new ItadException("테스트 응답 지연"));
        when(gateway.prices(eq(List.of(PAID_ID)), eq("KR"), anyInt())).thenThrow(new ItadException("테스트 요청 실패"));
        var sync = "/api/admin/games/" + paid + "/sync-price";
        mvc.perform(as(post(sync), admin)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(1));

        Instant staleTime = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(7, ChronoUnit.HOURS);
        ageSnapshot(staleTime);
        mvc.perform(as(post(sync), admin)).andExpect(status().isOk()).andExpect(jsonPath("$.failed").value(1));
        var saved = snapshots.findByGameIdAndCountryCode(paid, "KR").orElseThrow();
        assertThat(saved.getFetchedAt()).isEqualTo(staleTime);
        assertThat(saved.getErrorSummary()).isNotBlank();
        mvc.perform(get(prices(paid))).andExpect(status().isOk()).andExpect(jsonPath("$.stale").value(true))
            .andExpect(jsonPath("$.currentPrice").value(39800));

        ageSnapshot(Instant.now().minus(73, ChronoUnit.HOURS));
        mvc.perform(get(prices(paid))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"))
            .andExpect(jsonPath("$.currentPrice").doesNotExist()).andExpect(jsonPath("$.dealUrl").doesNotExist());
        mvc.perform(get("/api/games/" + paid)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("유료 게임"));
        mvc.perform(get("/api/articles")).andExpect(status().isOk());
        verify(gateway, times(1)).prices(eq(List.of(PAID_ID)), eq("KR"), anyInt());
    }

    @Test void 공개국가목록은서버에서허용한국가와통화만반환한다() throws Exception {
        mvc.perform(get("/api/prices/countries")).andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.defaultCountry").value("KR"))
            .andExpect(jsonPath("$.countries.length()").value(7))
            .andExpect(jsonPath("$.countries[0].code").value("KR")).andExpect(jsonPath("$.countries[0].currency").value("KRW"))
            .andExpect(jsonPath("$.countries[1].code").value("US")).andExpect(jsonPath("$.countries[1].currency").value("USD"))
            .andExpect(jsonPath("$.countries[2].code").value("JP")).andExpect(jsonPath("$.countries[2].currency").value("JPY"))
            .andExpect(jsonPath("$.countries[3].code").value("GB")).andExpect(jsonPath("$.countries[3].currency").value("GBP"))
            .andExpect(jsonPath("$.countries[4].code").value("DE")).andExpect(jsonPath("$.countries[4].currency").value("EUR"))
            .andExpect(jsonPath("$.countries[5].code").value("CA")).andExpect(jsonPath("$.countries[5].currency").value("CAD"))
            .andExpect(jsonPath("$.countries[6].code").value("AU")).andExpect(jsonPath("$.countries[6].currency").value("AUD"));
        var allowed = properties.getAllowedCountries();
        properties.setAllowedCountries(List.of(" jp ", "ca", "ZZ", "JP"));
        properties.setDefaultCountry("ca");
        try {
            mvc.perform(get("/api/prices/countries")).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultCountry").value("CA"))
                .andExpect(jsonPath("$.countries.length()").value(2))
                .andExpect(jsonPath("$.countries[0].code").value("JP"))
                .andExpect(jsonPath("$.countries[1].code").value("CA"));
            mvc.perform(get(prices(paid)).param("country", "KR")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_PRICE_COUNTRY"));
            mvc.perform(as(put("/api/games/" + paid + "/bookmark"), admin)).andExpect(status().isOk());
            mvc.perform(as(get("/api/me/bookmarks"), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].price.country").value("CA"));
        } finally {
            properties.setAllowedCountries(allowed);
            properties.setDefaultCountry("KR");
        }
        verifyNoInteractions(gateway);
    }

    @Test void 상세와가격요청은한번만갱신하며이후동일국가캐시를사용한다() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(gateway.lookupSteamIds(eq(List.of(100L)), anyInt())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Map.of(100L, PAID_ID);
        });
        when(gateway.prices(eq(List.of(PAID_ID)), eq("KR"), anyInt())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(call.<Integer>getArgument(2)).isBetween(1, 5000);
            started.countDown();
            assertThat(release.await(4, TimeUnit.SECONDS)).isTrue();
            return Map.of(PAID_ID, paidQuote());
        });
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = requests.submit(() -> mvc.perform(get("/api/games/" + paid).param("country", " kr "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.price.currentPrice").value(39800)));
            var second = requests.submit(() -> mvc.perform(get(prices(paid))).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPrice").value(39800)));
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> second.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            first.get(6, TimeUnit.SECONDS);
            second.get(6, TimeUnit.SECONDS);
        }
        mvc.perform(get(prices(paid))).andExpect(status().isOk()).andExpect(jsonPath("$.country").value("KR"))
            .andExpect(jsonPath("$.currentPrice").value(39800));
        verify(gateway, times(1)).lookupSteamIds(eq(List.of(100L)), anyInt());
        verify(gateway, times(1)).prices(eq(List.of(PAID_ID)), eq("KR"), anyInt());
    }

    @Test void 비활성설정과권한및실행권을외부호출전에검사한다() throws Exception {
        mvc.perform(get(prices(paid)).param("country", "ZZ")).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_PRICE_COUNTRY"));
        mvc.perform(get(prices(Long.MAX_VALUE))).andExpect(status().isNotFound());
        mvc.perform(post(ALL_SYNC)).andExpect(status().isUnauthorized());
        String member = login("price-member@example.com", UserAccount.Role.USER);
        mvc.perform(as(post(ALL_SYNC), member)).andExpect(status().isForbidden());
        assertThat(lease.acquire("test-owner")).isTrue();
        try {
            mvc.perform(as(post(ALL_SYNC), admin)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ITAD_SYNC_RUNNING"));
        } finally {
            lease.release("test-owner");
        }

        String testKey = properties.getApiKey();
        properties.setApiKey("");
        try {
            mvc.perform(as(post(ALL_SYNC), admin)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ITAD_DISABLED"));
            mvc.perform(get(prices(paid))).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
            mvc.perform(get("/api/prices/countries")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
            mvc.perform(get("/api/articles")).andExpect(status().isOk());
        } finally {
            properties.setApiKey(testKey);
        }
        verifyNoInteractions(gateway);
    }

    private long game(String name, long appId) { return games.saveAndFlush(new Game(name, appId)).getId(); }

    private void ageSnapshot(Instant fetchedAt) {
        jdbc.update("UPDATE game_price_snapshots SET fetched_at = ?, expires_at = ? WHERE game_id = ? AND country_code = 'KR'",
            Timestamp.from(fetchedAt), Timestamp.from(fetchedAt.plus(6, ChronoUnit.HOURS)), paid);
    }

    private static String prices(long gameId) { return "/api/games/" + gameId + "/prices"; }

    private static ItadGateway.PriceResult paidQuote() {
        return priceResult(new BigDecimal("39800.00"), new BigDecimal("60000.00"), 34);
    }

    private static ItadGateway.PriceResult priceResult(BigDecimal current, BigDecimal regular, int cut) {
        var quote = new ItadGateway.Quote(current, regular, "KRW", cut, 61, "Steam", DEAL, null, null);
        var offer = new ItadGateway.StoreOffer(61, "Steam", current, regular, "KRW", cut, null, List.of("Steam"), null, DEAL);
        return new ItadGateway.PriceResult(quote, null, List.of(offer));
    }

    private String login(String email, UserAccount.Role role) throws Exception {
        users.saveAndFlush(new UserAccount(email, passwords.encode("test-password-123"), role));
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", "test-password-123"))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("accessToken").asText();
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }
}
