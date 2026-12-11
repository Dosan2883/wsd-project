package com.gamenews.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.http.ExternalHttpSupport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ItadClientTest {
    private static final String PAID = "018d0000-0000-7000-8000-000000000001";
    private static final String FREE = "018d0000-0000-7000-8000-000000000002";
    private static final String NO_LISTING = "018d0000-0000-7000-8000-000000000003";
    private static final String UNSAFE_LINK = "018d0000-0000-7000-8000-000000000004";
    private static final String INVALID_QUOTE = "018d0000-0000-7000-8000-000000000005";
    private static final String MISSING = "018d0000-0000-7000-8000-000000000006";
    private static final String DUMMY_KEY = "test-itad-key";

    private final ObjectMapper json = new ObjectMapper();
    private final ItadProperties properties = new ItadProperties();
    private final ExternalHttpSupport http = mock(ExternalHttpSupport.class);
    private final ItadClient client = new ItadClient(json, properties, http);

    @BeforeEach void 인증설정() {
        properties.setEnabled(true);
        properties.setApiKey(DUMMY_KEY);
    }

    @Test void Steam번호로매핑을요청하고키는헤더에만포함한다() throws Exception {
        doReturn(response(200, fixture("steam-lookup.json"))).when(http).send(any(), any(), anyInt(), anyInt());

        assertThat(client.lookupSteamIds(List.of(730L, 570L, 1245620L)))
            .containsEntry(730L, PAID).containsEntry(570L, FREE).doesNotContainKey(1245620L);

        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(request.capture(), any(), anyInt(), anyInt());
        assertThat(request.getValue().method()).isEqualTo("POST");
        assertThat(request.getValue().uri().toString()).isEqualTo("https://api.isthereanydeal.com/lookup/id/shop/61/v1");
        assertThat(request.getValue().headers().firstValue("ITAD-API-Key")).contains(DUMMY_KEY);
        assertThat(requestBody(request.getValue())).isEqualTo(json.readTree("[\"app/730\",\"app/570\",\"app/1245620\"]"));
    }

    @Test void 정상가격과무료와가격없음과잘못된항목을구분한다() throws Exception {
        doReturn(response(200, fixture("prices-kr.json"))).when(http).send(any(), any(), anyInt(), anyInt());
        var result = client.prices(List.of(PAID, FREE, NO_LISTING, UNSAFE_LINK, INVALID_QUOTE, MISSING), "KR");

        var paid = result.get(PAID).quote();
        assertThat(paid.currentPrice()).isEqualByComparingTo("39800.25");
        assertThat(paid.regularPrice()).isEqualByComparingTo("59800.25");
        assertThat(paid.historicalLow()).isEqualByComparingTo("29900.10");
        assertThat(paid.currency()).isEqualTo("KRW");
        assertThat(paid.historicalLowCurrency()).isEqualTo("KRW");
        assertThat(paid.shopName()).isEqualTo("Steam");
        assertThat(paid.discountPercent()).isEqualTo(33);
        assertThat(paid.dealUrl()).isEqualTo("https://shop.example.com/paid?ref=example&target=pc%2Fgame");
        var paidOffers = result.get(PAID).offers();
        assertThat(paidOffers).extracting(ItadGateway.StoreOffer::shopName).containsExactly("Steam", "GOG");
        assertThat(paidOffers.get(0).currentPrice()).isEqualByComparingTo("39800.25");
        assertThat(paidOffers.get(1).currentPrice()).isEqualByComparingTo("48000");
        assertThat(paidOffers.getFirst().voucher()).isEqualTo("EXAMPLE");
        assertThat(paidOffers.getFirst().drm()).containsExactly("Steam");
        assertThat(paidOffers.getFirst().expiryAt()).isEqualTo(java.time.OffsetDateTime.parse("2027-01-01T12:00:00+09:00").toInstant());
        assertThat(result.get(FREE).quote().currentPrice()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.get(FREE).quote().regularPrice()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result).doesNotContainKeys(NO_LISTING, MISSING);
        assertThat(result.get(UNSAFE_LINK).quote()).isNull();
        assertThat(result.get(UNSAFE_LINK).error()).isNotBlank();
        assertThat(result.get(INVALID_QUOTE).quote()).isNull();
        assertThat(result.get(INVALID_QUOTE).error()).isNotBlank();

        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(request.capture(), any(), anyInt(), anyInt());
        assertThat(request.getValue().uri().toString())
            .isEqualTo("https://api.isthereanydeal.com/games/prices/v3?country=KR&vouchers=true&deals=false");
    }

    @Test void 빈목록과잘못된최상위형식은서로다르게처리한다() {
        doReturn(response(200, "[]"), response(200, "{}")).when(http).send(any(), any(), anyInt(), anyInt());
        assertThat(client.prices(List.of(PAID), "US")).isEmpty();
        assertThatThrownBy(() -> client.prices(List.of(PAID), "US")).isInstanceOf(ItadException.class)
            .hasMessage("ITAD 가격 응답 형식이 올바르지 않습니다.");
    }

    @Test void 가격조회배치는200건으로나눈다() throws Exception {
        doReturn(response(200, "[]")).when(http).send(any(), any(), anyInt(), anyInt());
        var ids = LongStream.rangeClosed(1, 201).mapToObj(index -> "018d0000-0000-7000-8000-%012d".formatted(index)).toList();
        assertThat(client.prices(ids, "US")).isEmpty();

        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(requests.capture(), any(), anyInt(), anyInt());
        assertThat(requestBody(requests.getAllValues().getFirst()).size()).isEqualTo(200);
        assertThat(requestBody(requests.getAllValues().getLast()).size()).isEqualTo(1);
    }

    @Test void 인증실패본문과키를예외로노출하지않는다() {
        doReturn(response(401, DUMMY_KEY)).when(http).send(any(), any(), anyInt(), anyInt());
        assertThatThrownBy(() -> client.lookupSteamIds(List.of(730L))).isInstanceOf(ItadException.class)
            .hasMessageContaining("401").hasMessageNotContaining(DUMMY_KEY);
    }

    @Test void 잘못된국가와키누락은외부요청없이거절한다() {
        assertThatThrownBy(() -> client.prices(List.of(PAID), "ZZ")).isInstanceOf(ItadException.class);
        properties.setApiKey("");
        assertThat(properties.isAvailable()).isFalse();
        assertThatThrownBy(() -> client.lookupSteamIds(List.of(730L))).isInstanceOf(ItadException.class);
        verifyNoInteractions(http);
    }

    private JsonNode requestBody(HttpRequest request) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var result = new CompletableFuture<byte[]>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer item) {
                byte[] chunk = new byte[item.remaining()];
                item.get(chunk);
                bytes.writeBytes(chunk);
            }
            @Override public void onError(Throwable error) { result.completeExceptionally(error); }
            @Override public void onComplete() { result.complete(bytes.toByteArray()); }
        });
        return json.readTree(result.get(1, TimeUnit.SECONDS));
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream input = ItadClientTest.class.getResourceAsStream("/fixtures/itad/" + name)) {
            return input.readAllBytes();
        }
    }

    private static HttpResponse<byte[]> response(int status, String body) {
        return response(status, body.getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<byte[]> response(int status, byte[] body) {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }
}
