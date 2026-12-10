package com.gamenews.igdb;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface IgdbGateway {
    record CompanyData(long igdbCompanyId, String name, String description, String websiteUrl,
                       boolean developer, boolean publisher, boolean supporting) {}
    record Metadata(long igdbId, String summary, LocalDate releaseDate, String coverImageId,
                    List<String> genres, List<String> platforms, String officialUrl, List<CompanyData> companies,
                    String englishName) {
        public Metadata(long igdbId, String summary, LocalDate releaseDate, String coverImageId,
                        List<String> genres, List<String> platforms, String officialUrl, List<CompanyData> companies) {
            this(igdbId, summary, releaseDate, coverImageId, genres, platforms, officialUrl, companies, null);
        }
    }

    boolean available();
    // 결과에 없는 Steam AppID는 정확한 외부 매핑을 확인하지 못한 게임이다.
    Map<Long, Metadata> fetch(List<Long> steamAppIds);
}
