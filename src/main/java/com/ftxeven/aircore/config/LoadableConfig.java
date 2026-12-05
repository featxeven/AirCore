package com.ftxeven.aircore.config;

public interface LoadableConfig {

    Runnable load();

    String fileName();
}