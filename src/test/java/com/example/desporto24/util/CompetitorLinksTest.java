package com.example.desporto24.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CompetitorLinksTest {
    @Test
    void hidesPlaytomicLinksOnly() {
        assertThat(CompetitorLinks.visible("https://playtomic.io/clube-x/123")).isNull();
        assertThat(CompetitorLinks.visible("https://app.playtomic.io/tenant/abc")).isNull();
        assertThat(CompetitorLinks.visible("playtomic.com/clubs/y")).isNull();
        assertThat(CompetitorLinks.visible("https://www.clubex.pt/reservas")).isEqualTo("https://www.clubex.pt/reservas");
        assertThat(CompetitorLinks.visible(null)).isNull();
        assertThat(CompetitorLinks.isCompetitor("")).isFalse();
    }
}
