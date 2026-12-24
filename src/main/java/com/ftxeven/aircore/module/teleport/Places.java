package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.database.cache.LocationCache;
import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.Position;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

// the warps, or the spawns: positions stored by name
public final class Places {

    private final LocationCache cache;
    private final LocationRepository.Category category;

    Places(LocationCache cache,
           LocationRepository.Category category) {
        this.cache = cache;
        this.category = category;
    }

    public Optional<NamedLocation> find(String name) {
        return cache.find(category, name);
    }

    public List<NamedLocation> all() {
        return cache.findAll(category);
    }

    public List<String> names() {
        return all().stream()
                .map(NamedLocation::key)
                .toList();
    }

    // moving one keeps its name as first written, who made it and when
    public void save(String name,
                     Position position,
                     UUID by) {
        cache.save(category, find(name)
                .map(old -> new NamedLocation(old.key(), position, old.createdAt(), old.createdBy()))
                .orElseGet(() -> new NamedLocation(name, position, Instant.now(), by)));
    }

    public boolean delete(String name) {
        return cache.delete(category, name);
    }
}