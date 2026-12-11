package com.gamenews.igdb;

import com.gamenews.common.SafeUrls;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "companies")
public class Company {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "igdb_company_id", nullable = false, unique = true)
    private Long igdbCompanyId;
    @Column(nullable = false, length = 200)
    private String name;
    @Column(columnDefinition = "text")
    private String description;
    @Column(name = "website_url", length = SafeUrls.MAX_URL_LENGTH)
    private String websiteUrl;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Company() {}
    public Company(long igdbCompanyId) { this.igdbCompanyId = igdbCompanyId; }
    public void update(String name, String description, String websiteUrl, Instant at) {
        this.name = name;
        this.description = description;
        this.websiteUrl = websiteUrl;
        this.updatedAt = at;
    }
    public Long getId() { return id; }
    public Long getIgdbCompanyId() { return igdbCompanyId; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getWebsiteUrl() { return websiteUrl; }
    public Instant getUpdatedAt() { return updatedAt; }
}
