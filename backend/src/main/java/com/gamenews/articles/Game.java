package com.gamenews.articles;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.DynamicUpdate;

@Entity
@Table(name = "games")
// IGDB와 ITAD는 같은 행을 사용하므로 각각 변경한 열만 갱신한다.
@DynamicUpdate
public class Game {
    public enum IgdbSyncStatus { PENDING, SYNCED, UNMAPPED, FAILED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 150)
    private String name;
    @Column(name = "steam_app_id", nullable = false, unique = true)
    private Long steamAppId;
    @Column(name = "igdb_id")
    private Long igdbId;
    @Column(name = "itad_id", length = 36)
    private String itadId;
    @Column(columnDefinition = "text")
    private String summary;
    @Column(name = "release_date")
    private LocalDate releaseDate;
    @Column(name = "cover_image_id", length = 120)
    private String coverImageId;
    @Column(length = 500)
    private String genres;
    @Column(length = 500)
    private String platforms;
    @Column(name = "official_url", length = 2048)
    private String officialUrl;
    @Enumerated(EnumType.STRING) @Column(name = "igdb_sync_status", nullable = false, length = 20)
    private IgdbSyncStatus igdbSyncStatus = IgdbSyncStatus.PENDING;
    @Column(name = "igdb_synced_at")
    private Instant igdbSyncedAt;
    @Column(name = "igdb_error_summary", length = 500)
    private String igdbErrorSummary;

    protected Game() {}
    public Game(String name, Long steamAppId) { this.name = name; this.steamAppId = steamAppId; }
    public Long getId() { return id; }
    public String getName() { return name; }
    public Long getSteamAppId() { return steamAppId; }
    public Long getIgdbId() { return igdbId; }
    public void setIgdbId(Long value) { igdbId = value; }
    public String getItadId() { return itadId; }
    public void setItadId(String value) { itadId = value; }
    public String getSummary() { return summary; }
    public LocalDate getReleaseDate() { return releaseDate; }
    public String getCoverImageId() { return coverImageId; }
    public String getGenres() { return genres; }
    public String getPlatforms() { return platforms; }
    public String getOfficialUrl() { return officialUrl; }
    public IgdbSyncStatus getIgdbSyncStatus() { return igdbSyncStatus; }
    public Instant getIgdbSyncedAt() { return igdbSyncedAt; }
    public String getIgdbErrorSummary() { return igdbErrorSummary; }

    public void syncIgdb(long igdbId, String summary, LocalDate releaseDate, String coverImageId,
                         String genres, String platforms, String officialUrl, Instant at) {
        this.igdbId = igdbId; this.summary = summary; this.releaseDate = releaseDate;
        this.coverImageId = coverImageId; this.genres = genres; this.platforms = platforms;
        this.officialUrl = officialUrl; this.igdbSyncStatus = IgdbSyncStatus.SYNCED;
        this.igdbSyncedAt = at; this.igdbErrorSummary = null;
    }
    public void markIgdbUnmapped() {
        igdbSyncStatus = IgdbSyncStatus.UNMAPPED;
        igdbErrorSummary = null;
    }
    public void markIgdbFailed(String message) {
        // 정상 캐시는 실패한 재동기화로 덮어쓰지 않는다.
        if (igdbSyncedAt == null) igdbSyncStatus = IgdbSyncStatus.FAILED;
        igdbErrorSummary = TextExcerpt.limit(message, 500);
    }
}
