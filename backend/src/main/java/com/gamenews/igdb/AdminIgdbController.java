package com.gamenews.igdb;

import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/games")
public class AdminIgdbController {
    private final IgdbSyncService service;
    public AdminIgdbController(IgdbSyncService service) { this.service = service; }
    @PostMapping("/sync-igdb")
    IgdbSyncService.Result syncAll() { return service.syncAll(); }
    @PostMapping("/{id}/sync-igdb")
    IgdbSyncService.Result syncOne(@PathVariable @Positive long id) { return service.syncOne(id); }
}
