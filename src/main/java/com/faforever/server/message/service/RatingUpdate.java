package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonProperty;


public record RatingUpdate(
        int gameId,
        int playerId,
        @JsonProperty("rating_type")
        String leaderboardTechnicalName,
        double newRatingMean,
        double newRatingDeviation
) {}
