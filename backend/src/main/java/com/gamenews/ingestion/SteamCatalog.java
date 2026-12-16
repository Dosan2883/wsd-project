package com.gamenews.ingestion;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.gamenews.articles.*;
import com.gamenews.common.api.ApiException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

@Component
public class SteamCatalog {
    private static final Logger logger = LoggerFactory.getLogger(SteamCatalog.class);

    public record Seed(long appId, String name) {}
    record Registration(Game game, boolean created) {}
    public static final List<Seed> GAMES = List.of(new Seed(730, "Counter-Strike 2"), new Seed(570, "Dota 2"),
        new Seed(578080, "PUBG: BATTLEGROUNDS"), new Seed(1245620, "ELDEN RING"), new Seed(1086940, "Baldur's Gate 3"));
    private static final List<Seed> FALLBACK_GAMES = List.of(
        new Seed(440, "Team Fortress 2"),
        new Seed(252490, "Rust"),
        new Seed(1172470, "Apex Legends"),
        new Seed(271590, "Grand Theft Auto V Legacy"),
        new Seed(1091500, "Cyberpunk 2077"),
        new Seed(413150, "Stardew Valley"),
        new Seed(105600, "Terraria"),
        new Seed(2358720, "Black Myth: Wukong"),
        new Seed(1938090, "Call of Duty"),
        new Seed(291550, "Brawlhalla"),
        new Seed(1085660, "Destiny 2"),
        new Seed(377160, "Fallout 4"),
        new Seed(489830, "The Elder Scrolls V: Skyrim Special Edition"),
        new Seed(739630, "Phasmophobia"),
        new Seed(548430, "Deep Rock Galactic"),
        new Seed(632360, "Risk of Rain 2"),
        new Seed(1145360, "Hades"),
        new Seed(1145350, "Hades II"),
        new Seed(646570, "Slay the Spire"),
        new Seed(1174180, "Red Dead Redemption 2"),
        new Seed(1593500, "God of War"),
        new Seed(1817070, "Marvel's Spider-Man Remastered"),
        new Seed(553850, "HELLDIVERS 2"),
        new Seed(1623730, "Palworld"),
        new Seed(1621690, "Core Keeper"),
        new Seed(892970, "Valheim"),
        new Seed(381210, "Dead by Daylight"),
        new Seed(230410, "Warframe"),
        new Seed(236390, "War Thunder"),
        new Seed(361420, "ASTRONEER"));
    private final SourceRepository sources;
    private final GameRepository games;
    private final SteamStoreSearch storeSearch;

    public SteamCatalog(SourceRepository sources, GameRepository games, SteamStoreSearch storeSearch) {
        this.sources = sources;
        this.games = games;
        this.storeSearch = storeSearch;
    }

    public Source prepare() {
        var source = source();
        GAMES.forEach(seed -> game(seed.appId(), seed.name()));
        return source;
    }

    public int ensureCatalogPool(int targetGames) {
        Set<Long> registered = new HashSet<>();
        allGames().forEach(game -> registered.add(game.getSteamAppId()));
        GAMES.forEach(seed -> register(registered, seed.appId(), seed.name()));

        for (int page = 0; page < 2 && registered.size() < targetGames; page++) {
            SteamStoreSearch.StorePage popular;
            try {
                popular = storeSearch.search("", page);
            } catch (ApiException error) {
                logger.warn("Steam 인기 게임 목록 조회 실패 (페이지 {}, {})", page, error.code());
                continue;
            }
            for (var candidate : popular.items()) {
                if (registered.size() >= targetGames) break;
                register(registered, candidate.steamAppId(), candidate.name());
            }
            if (!popular.hasNext()) break;
        }

        for (var seed : FALLBACK_GAMES) {
            if (registered.size() >= targetGames) break;
            register(registered, seed.appId(), seed.name());
        }
        return Math.toIntExact(games.count());
    }

    private void register(Set<Long> registered, long appId, String name) {
        if (registered.contains(appId)) return;
        game(appId, name);
        registered.add(appId);
    }

    public Source source() {
        return sources.findByCode("steam").orElseGet(() -> {
            try { return sources.saveAndFlush(Source.steam()); }
            catch (DataIntegrityViolationException race) { return sources.findByCode("steam").orElseThrow(() -> race); }
        });
    }

    boolean isSourceActive() {
        return sources.findByCode("steam").map(Source::isActive).orElse(true);
    }

    public Game game(long appId) {
        return game(appId, null);
    }

    public Game game(long appId, String fallbackName) {
        return registerGame(appId, fallbackName).game();
    }

    boolean needsOfficialName(long appId) {
        if (GAMES.stream().anyMatch(seed -> seed.appId() == appId)) return false;
        return games.findBySteamAppId(appId).map(Game::hasPlaceholderName).orElse(true);
    }

    Registration registerGame(long appId, String fallbackName) {
        return games.findBySteamAppId(appId).map(game -> {
            if (game.hasPlaceholderName()) {
                String candidate = resolveKnownName(appId, fallbackName);
                if (candidate != null && !candidate.equals(Game.placeholderName(appId))) {
                    if (game.getId() != null) {
                        games.replacePlaceholderName(game.getId(), Game.placeholderName(appId), candidate);
                    }
                    game.updateNameIfPlaceholder(candidate);
                    return new Registration(game.getId() != null
                        ? games.findBySteamAppId(appId).orElse(game) : game, false);
                }
            }
            return new Registration(game, false);
        }).orElseGet(() -> {
            String resolved = resolveKnownName(appId, fallbackName);
            String name = resolved != null ? resolved : Game.placeholderName(appId);
            try { return new Registration(games.saveAndFlush(new Game(name, appId)), true); }
            catch (DataIntegrityViolationException race) {
                return new Registration(games.findBySteamAppId(appId).orElseThrow(() -> race), false);
            }
        });
    }

    public List<Game> allGames() { return games.findAll(Sort.by("id")); }

    private static String resolveKnownName(long appId, String fallbackName) {
        return GAMES.stream().filter(seed -> seed.appId() == appId).map(Seed::name).findFirst()
            .or(() -> Optional.ofNullable(cleanName(fallbackName)))
            .or(() -> FALLBACK_GAMES.stream().filter(seed -> seed.appId() == appId).map(Seed::name).findFirst())
            .orElse(null);
    }

    private static String cleanName(String hint) {
        if (hint == null) return null;
        String name = hint.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
        if (name.isBlank()) return null;
        if (name.length() <= 150) return name;
        return name.substring(0, Character.isHighSurrogate(name.charAt(149)) ? 149 : 150);
    }
}
