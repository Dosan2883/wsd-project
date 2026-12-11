package com.gamenews.igdb;

import com.gamenews.games.Game;
import jakarta.persistence.*;

@Entity
@Table(name = "game_companies", uniqueConstraints = @UniqueConstraint(name = "uk_game_companies", columnNames = {"game_id", "company_id"}))
public class GameCompany {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "game_id", nullable = false)
    private Game game;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "company_id", nullable = false)
    private Company company;
    @Column(nullable = false) private boolean developer;
    @Column(nullable = false) private boolean publisher;
    @Column(nullable = false) private boolean supporting;

    protected GameCompany() {}
    public GameCompany(Game game, Company company, boolean developer, boolean publisher, boolean supporting) {
        this.game = game;
        this.company = company;
        this.developer = developer;
        this.publisher = publisher;
        this.supporting = supporting;
    }
    public Long getId() { return id; }
    public Company getCompany() { return company; }
    public boolean isDeveloper() { return developer; }
    public boolean isPublisher() { return publisher; }
    public boolean isSupporting() { return supporting; }
}
