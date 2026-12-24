package com.ftxeven.aircore.service;

import java.util.Map;

// why something can't be done: a lang key and the values its message uses
public record Denial(String langKey,
                     Map<String, String> placeholders) {

    public static final Denial INVALID_AMOUNT = new Denial("errors.general.invalid-amount");
    public static final Denial NO_PLAYERS_ONLINE = new Denial("errors.access.no-players-online");

    public Denial {
        placeholders = Map.copyOf(placeholders);
    }

    public Denial(String langKey) {
        this(langKey, Map.of());
    }
}