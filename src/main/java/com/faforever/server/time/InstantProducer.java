package com.faforever.server.time;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import java.time.Clock;
import java.time.InstantSource;

@ApplicationScoped
class InstantProducer {

    @Produces
    InstantSource instantSource() {
        return Clock.systemUTC();
    }


}
