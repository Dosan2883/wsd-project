package com.gamenews.sync;

import com.gamenews.auth.AuthService;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.games.GameMetadataEnrichmentService;
import com.gamenews.ingestion.IngestionRun;
import com.gamenews.ingestion.SteamIngestionService;
import com.gamenews.pricing.ItadPriceService;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:startup-sync-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "ingestion.steam.enabled=true", "sync.pipeline.catalog-target-games=5",
    "integration.itad.enabled=true", "integration.itad.api-key=local-test-key"
})
@AutoConfigureMockMvc
class StartupSyncIntegrationTest {
    private static final String STATUS_PATH = "/api/system/sync-status";
    private static final String FULL_PATH = "/api/admin/sync/full";
    private static final String PASSWORD = "sync-test-password";

    @Autowired MockMvc mvc;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired StartupSyncOrchestrator orchestrator;
    @MockitoBean SteamIngestionService steam;
    @MockitoBean GameMetadataEnrichmentService metadata;
    @MockitoBean ItadPriceService itad;

    @Test void 공개상태조회와관리자권한검사() throws Exception {
        mvc.perform(get(STATUS_PATH)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("IDLE"))
            .andExpect(jsonPath("$.newsCount").value(0))
            .andExpect(jsonPath("$.newsTargetCount").value(500));

        String member = createToken("sync-member@example.com", UserAccount.Role.USER);
        String admin = createToken("sync-suspended@example.com", UserAccount.Role.ADMIN);
        var account = users.findByEmail("sync-suspended@example.com").orElseThrow();
        account.suspend("통합 동기화 권한 확인");
        users.saveAndFlush(account);

        mvc.perform(post(FULL_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(runAs(member)).andExpect(status().isForbidden());
        mvc.perform(runAs(admin)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        verifyNoInteractions(steam, metadata, itad);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void 수동실행은비동기이고중복실행을차단하며게임정보실패후가격을계속동기화한다() throws Exception {
        String admin = createToken("sync-active-admin@example.com", UserAccount.Role.ADMIN);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(steam.collectUpTo(eq(IngestionRun.Trigger.MANUAL), eq(500), any(LongConsumer.class))).thenAnswer(invocation -> {
            LongConsumer progress = invocation.getArgument(2);
            progress.accept(7);
            entered.countDown();
            if (!release.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("뉴스 수집 재개 대기 시간이 초과되었습니다.");
            }
            var run = new SteamIngestionService.RunView(1L, "Steam", IngestionRun.Trigger.MANUAL,
                IngestionRun.Status.SUCCESS, Instant.now(), Instant.now(), 7, 7, 0, 0, null);
            return new SteamIngestionService.TargetResult(run, Set.of(1L), 0L);
        });
        when(metadata.syncTargets(Set.of(1L), false)).thenThrow(new IllegalStateException("외부 오류 상세"));
        when(itad.syncTargets(null, null, false)).thenReturn(new ItadPriceService.SyncResult(1, 1, 0, 0, 0));

        try {
            mvc.perform(runAs(admin)).andExpect(status().isAccepted());
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            mvc.perform(get("/api/health")).andExpect(status().isOk());
            mvc.perform(get(STATUS_PATH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COLLECTING_NEWS"))
                .andExpect(jsonPath("$.newsCount").value(7))
                .andExpect(jsonPath("$.newsTargetCount").value(500));
            mvc.perform(runAs(admin)).andExpect(status().isConflict());

            var scheduled = new AtomicBoolean();
            orchestrator.runScheduled(() -> scheduled.set(true));
            assertThat(scheduled).isFalse();
        } finally {
            release.countDown();
        }

        // 뉴스 수집 모의 구현은 진행 건수만 보내므로 실제 공개 기사는 0건이다.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
            mvc.perform(get(STATUS_PATH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.newsCount").value(0))
                .andExpect(jsonPath("$.errorSummary").doesNotExist())
                .andExpect(jsonPath("$.stages").doesNotExist()));
        var order = inOrder(steam, metadata, itad);
        order.verify(steam).collectUpTo(eq(IngestionRun.Trigger.MANUAL), eq(500), any(LongConsumer.class));
        order.verify(metadata).syncTargets(Set.of(1L), false);
        order.verify(itad).syncTargets(null, null, false);
    }

    private String createToken(String email, UserAccount.Role role) {
        users.saveAndFlush(new UserAccount(email, passwords.encode(PASSWORD), role));
        return auth.login(email, PASSWORD).accessToken();
    }

    private MockHttpServletRequestBuilder runAs(String token) {
        return post(FULL_PATH).header("Authorization", "Bearer " + token);
    }
}
