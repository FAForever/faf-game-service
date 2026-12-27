package com.faforever.server.message.client.dto;

/// An option the game sends as a `[key, value]` pair, written back in the same shape.
public interface KeyedOption<T> {

    String key();

    T value();
}
