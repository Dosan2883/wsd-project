package com.gamenews.pricing;

import com.gamenews.common.SafeUrls;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.games.GameMetadataFormatter;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "game_store_prices")
public class GameStorePrice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private GamePriceSnapshot snapshot;
    @Column(name = "shop_id", nullable = false)
    private int shopId;
    @Column(name = "shop_name", nullable = false, length = 120)
    private String shopName;
    @Column(name = "current_price_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal currentPrice;
    @Column(name = "regular_price_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal regularPrice;
    @Column(nullable = false, length = 10)
    private String currency;
    @Column(name = "discount_percent", nullable = false)
    private int discountPercent;
    @Column(length = 120)
    private String voucher;
    @Column(name = "drm_json", length = 500)
    private String drmJson;
    @Column(name = "expiry_at")
    private Instant expiryAt;
    @Column(name = "deal_url", nullable = false, length = SafeUrls.MAX_URL_LENGTH)
    private String dealUrl;
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected GameStorePrice() {}

    GameStorePrice(GamePriceSnapshot snapshot, ItadGateway.StoreOffer offer, String drmJson, int sortOrder) {
        this.snapshot = snapshot;
        this.shopId = offer.shopId();
        this.shopName = offer.shopName();
        this.currentPrice = offer.currentPrice();
        this.regularPrice = offer.regularPrice();
        this.currency = offer.currency();
        this.discountPercent = offer.discountPercent();
        this.voucher = offer.voucher();
        this.drmJson = drmJson;
        this.expiryAt = offer.expiryAt();
        this.dealUrl = offer.dealUrl();
        this.sortOrder = sortOrder;
    }

    ItadGateway.StoreOffer view(ObjectMapper json) {
        return new ItadGateway.StoreOffer(shopId, shopName, currentPrice, regularPrice, currency, discountPercent,
            voucher, GameMetadataFormatter.names(json, drmJson), expiryAt, dealUrl);
    }
}
