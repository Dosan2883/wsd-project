package com.gamenews.games;

import com.gamenews.common.SafeUrls;
import com.gamenews.common.text.TextExcerpt;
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
    public enum MetadataSource { NONE, IGDB, STEAM }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 150)
    private String name;
    @Column(name = "english_name", length = 150)
    private String englishName;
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
    @Column(name = "official_url", length = SafeUrls.MAX_URL_LENGTH)
    private String officialUrl;
    @Enumerated(EnumType.STRING) @Column(name = "igdb_sync_status", nullable = false, length = 20)
    private IgdbSyncStatus igdbSyncStatus = IgdbSyncStatus.PENDING;
    @Column(name = "igdb_synced_at")
    private Instant igdbSyncedAt;
    @Column(name = "igdb_error_summary", length = 500)
    private String igdbErrorSummary;
    @Enumerated(EnumType.STRING) @Column(name = "metadata_source", nullable = false, length = 20)
    private MetadataSource metadataSource = MetadataSource.NONE;
    @Column(name = "header_image_url", length = SafeUrls.MAX_URL_LENGTH)
    private String headerImageUrl;
    @Column(name = "steam_developers_json", columnDefinition = "text")
    private String steamDevelopersJson;
    @Column(name = "steam_publishers_json", columnDefinition = "text")
    private String steamPublishersJson;
    @Column(name = "steam_metadata_synced_at")
    private Instant steamMetadataSyncedAt;
    @Column(name = "archive_cursor_epoch")
    private Long archiveCursorEpoch;
    @Column(name = "archive_exhausted", nullable = false)
    private boolean archiveExhausted;
    @Column(name = "archive_checked_at")
    private Instant archiveCheckedAt;

    protected Game() {}
    public Game(String name, Long steamAppId) {
        this.name = name;
        this.steamAppId = steamAppId;
    }
    public Long getId() { return id; }
    public String getName() { return name; }
    public String getEnglishName() { return englishName; }
    public Long getSteamAppId() { return steamAppId; }
    public Long getIgdbId() { return igdbId; }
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
    public MetadataSource getMetadataSource() { return metadataSource; }
    public String getHeaderImageUrl() { return headerImageUrl; }
    public String getSteamDevelopersJson() { return steamDevelopersJson; }
    public String getSteamPublishersJson() { return steamPublishersJson; }
    public Instant getSteamMetadataSyncedAt() { return steamMetadataSyncedAt; }
    public Long getArchiveCursorEpoch() { return archiveCursorEpoch; }
    public boolean isArchiveExhausted() { return archiveExhausted; }

    public static String placeholderName(long steamAppId) {
        return "Steam 게임 " + steamAppId;
    }

    public boolean hasPlaceholderName() {
        return steamAppId != null && (name == null || name.isBlank() || name.equals(placeholderName(steamAppId)));
    }

    public void updateNameIfPlaceholder(String candidate) {
        if (!hasPlaceholderName()) return;
        String normalized = normalizeName(candidate);
        if (normalized != null) this.name = normalized;
    }

    public void syncIgdb(long igdbId, String englishName, String summary, LocalDate releaseDate, String coverImageId,
                         String genres, String platforms, String officialUrl, Instant at) {
        this.igdbId = igdbId;
        this.summary = summary;
        this.releaseDate = releaseDate;
        this.coverImageId = coverImageId;
        this.genres = genres;
        this.platforms = platforms;
        this.officialUrl = officialUrl;
        this.igdbSyncStatus = IgdbSyncStatus.SYNCED;
        this.igdbSyncedAt = at;
        this.igdbErrorSummary = null;
        this.metadataSource = MetadataSource.IGDB;
        updateEnglishName(englishName);
        updateNameIfPlaceholder(englishName);
    }

    public void syncSteamMetadata(String summary, LocalDate releaseDate, String genresJson, String platformsJson,
                                  String englishName, String headerImageUrl, String officialUrl, String developersJson, String publishersJson,
                                  Instant syncedAt) {
        syncSteamMetadata(null, summary, releaseDate, genresJson, platformsJson, englishName, headerImageUrl,
            officialUrl, developersJson, publishersJson, syncedAt);
    }

    public void syncSteamMetadata(String localizedName, String summary, LocalDate releaseDate, String genresJson, String platformsJson,
                                  String englishName, String headerImageUrl, String officialUrl, String developersJson, String publishersJson,
                                  Instant syncedAt) {
        this.headerImageUrl = headerImageUrl;
        this.steamDevelopersJson = developersJson;
        this.steamPublishersJson = publishersJson;
        this.steamMetadataSyncedAt = syncedAt;
        if (metadataSource != MetadataSource.IGDB || this.englishName == null) updateEnglishName(englishName);
        updateNameIfPlaceholder(localizedName != null && !localizedName.isBlank() ? localizedName
            : (englishName != null && !englishName.isBlank() ? englishName : this.englishName));

        if (metadataSource == MetadataSource.IGDB) return;
        this.summary = summary;
        this.releaseDate = releaseDate;
        this.genres = genresJson;
        this.platforms = platformsJson;
        this.officialUrl = officialUrl;
        this.metadataSource = MetadataSource.STEAM;
    }

    private void updateEnglishName(String value) {
        String normalized = normalizeName(value);
        if (normalized != null) englishName = normalized;
    }

    private static String normalizeName(String value) {
        if (value == null) return null;
        String cleaned = value.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
        return cleaned.isBlank() ? null : TextExcerpt.limit(cleaned, 150);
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
