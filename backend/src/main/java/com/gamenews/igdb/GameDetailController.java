package com.gamenews.igdb;

import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/games")
public class GameDetailController {
    private final GameDetailService service;
    public GameDetailController(GameDetailService service) { this.service = service; }
    @GetMapping("/{id}")
    GameDetailService.Detail detail(@PathVariable @Positive long id) { return service.detail(id); }
}
