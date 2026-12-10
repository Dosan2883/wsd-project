package com.gamenews.pricing;

import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class GamePriceController {
    private final ItadPriceService service;

    public GamePriceController(ItadPriceService service) {
        this.service = service;
    }

    @GetMapping("/games/{id}/prices")
    ItadPriceService.PriceView prices(@PathVariable @Positive long id, @RequestParam(required = false) String country) {
        return service.read(id, country);
    }

    @GetMapping("/prices/countries")
    ItadPriceService.PriceCountries countries() { return service.countries(); }

    @PostMapping("/admin/prices/sync")
    ItadPriceService.SyncResult sync(@RequestParam(required = false) String country) {
        return service.syncAll(country);
    }

    @PostMapping("/admin/games/{id}/sync-price")
    ItadPriceService.SyncResult syncOne(@PathVariable @Positive long id, @RequestParam(required = false) String country) {
        return service.syncOne(id, country);
    }
}
