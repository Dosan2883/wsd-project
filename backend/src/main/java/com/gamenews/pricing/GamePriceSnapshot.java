package com.gamenews.pricing;

import com.gamenews.common.SafeUrls;
import com.gamenews.games.Game;
import com.gamenews.common.text.TextExcerpt;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "game_price_snapshots")
public class GamePriceSnapshot {
    public enum Status { AVAILABLE, NO_LISTING, UNMAPPED, FAILED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_id", nullable = false)
    private Game game;
    @Column(name = "country_code", nullable = false, length = 2)
    private String countryCode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;
    @Column(name = "current_price_amount", precision = 12, scale = 2)
    private BigDecimal currentPrice;
    @Column(name = "regular_price_amount", precision = 12, scale = 2)
    private BigDecimal regularPrice;
    @Column(length = 10)
    private String currency;
    @Column(name = "discount_percent")
    private Integer discountPercent;
    @Column(name = "shop_id")
    private Integer shopId;
    @Column(name = "shop_name", length = 120)
    private String shopName;
    @Column(name = "deal_url", length = SafeUrls.MAX_URL_LENGTH)
    private String dealUrl;
    @Column(name = "historical_low_amount", precision = 12, scale = 2)
    private BigDecimal historicalLow;
    @Column(name = "historical_low_currency", length = 10)
    private String historicalLowCurrency;
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "error_summary", length = 500)
    private String errorSummary;
    @OneToMany(mappedBy = "snapshot")
    @OrderBy("sortOrder ASC")
    private List<GameStorePrice> storePrices = new ArrayList<>();

    protected GamePriceSnapshot() {}

    GamePriceSnapshot(Game game, String countryCode) {
        this.game = game;
        this.countryCode = countryCode;
    }

    void update(Status nextStatus, ItadGateway.Quote quote, Instant now, Instant expiresAt, String error) {
        errorSummary = error == null ? null : TextExcerpt.limit(error, 500);
        // 이전에 확인된 가격이나 판매 상태의 기준 시각을 새 요청 실패로 갱신하지 않는다.
        if (nextStatus == Status.FAILED && status != null && status != Status.FAILED) return;

        status = nextStatus;
        currentPrice = quote == null ? null : quote.currentPrice();
        regularPrice = quote == null ? null : quote.regularPrice();
        currency = quote == null ? null : quote.currency();
        discountPercent = quote == null ? null : quote.discountPercent();
        shopId = quote == null ? null : quote.shopId();
        shopName = quote == null ? null : quote.shopName();
        dealUrl = quote == null ? null : quote.dealUrl();
        historicalLow = quote == null ? null : quote.historicalLow();
        historicalLowCurrency = quote == null ? null : quote.historicalLowCurrency();
        fetchedAt = now;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    // 비영속 ID 헬퍼를 JavaBeans 프로퍼티로 인식하지 않도록 get 접두사를 사용하지 않는다.
    public Long gameId() { return game.getId(); }
    public String getCountryCode() { return countryCode; }
    public Status getStatus() { return status; }
    public BigDecimal getCurrentPrice() { return currentPrice; }
    public BigDecimal getRegularPrice() { return regularPrice; }
    public String getCurrency() { return currency; }
    public Integer getDiscountPercent() { return discountPercent; }
    public Integer getShopId() { return shopId; }
    public String getShopName() { return shopName; }
    public String getDealUrl() { return dealUrl; }
    public BigDecimal getHistoricalLow() { return historicalLow; }
    public String getHistoricalLowCurrency() { return historicalLowCurrency; }
    public Instant getFetchedAt() { return fetchedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getErrorSummary() { return errorSummary; }
    List<GameStorePrice> storePrices() { return storePrices; }
}
