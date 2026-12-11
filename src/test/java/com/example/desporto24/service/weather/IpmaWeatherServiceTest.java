package com.example.desporto24.service.weather;

import com.example.desporto24.controllers.SessionWeatherControllerAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class IpmaWeatherServiceTest {
    private final ObjectMapper m = new ObjectMapper();

    @Test
    void readsIpmaFilesWithTextNumbersAndPicksTheGameDay() throws Exception {
        var places = IpmaWeatherService.parsePlaces(m.readTree("""
            {"owner":"IPMA","data":[
              {"globalIdLocal":1110600,"local":"Lisboa","latitude":"38.7660","longitude":"-9.1286"},
              {"globalIdLocal":1131200,"local":"Porto","latitude":"41.1580","longitude":"-8.6294"}]}"""));
        assertThat(places).hasSize(2);
        // Cascais is closest to Lisboa; Madrid is too far from any IPMA place.
        assertThat(IpmaWeatherService.nearest(places, 38.697, -9.421).name()).isEqualTo("Lisboa");
        assertThat(IpmaWeatherService.nearest(places, 40.4168, -3.7038)).isNull();

        var types = IpmaWeatherService.parseTypes(m.readTree("""
            {"data":[{"idWeatherType":9,"descWeatherTypePT":"Períodos de chuva","descWeatherTypeEN":"Rain"}]}"""));
        var daily = m.readTree("""
            {"data":[
              {"forecastDate":"2026-12-12","tMin":"8.2","tMax":"14.6","precipitaProb":"81.0","idWeatherType":9},
              {"forecastDate":"2026-12-13","tMin":"7.0","tMax":"15.0","precipitaProb":"2.0","idWeatherType":1}]}""");
        var f = IpmaWeatherService.pick(daily, LocalDate.parse("2026-12-12"), places.get(0), types).orElseThrow();
        assertThat(f.minC()).isEqualTo(8);
        assertThat(f.maxC()).isEqualTo(15);
        assertThat(f.rainChance()).isEqualTo(81);
        assertThat(f.descriptionPt()).isEqualTo("Períodos de chuva");
        assertThat(f.source()).isEqualTo("IPMA");
        assertThat(IpmaWeatherService.pick(daily, LocalDate.parse("2026-12-20"), places.get(0), types)).isEmpty();
    }

    @Test
    void onlyOutdoorGamesInTheNextFiveDays() {
        assertThat(SessionWeatherControllerAccess.check(false, "OUTDOOR", 2)).isTrue();
        assertThat(SessionWeatherControllerAccess.check(false, null, 1)).isTrue();
        assertThat(SessionWeatherControllerAccess.check(false, "INDOOR", 1)).isFalse();
        assertThat(SessionWeatherControllerAccess.check(true, null, 1)).isFalse();
        assertThat(SessionWeatherControllerAccess.check(false, "OUTDOOR", 9)).isFalse();
        assertThat(SessionWeatherControllerAccess.check(false, "OUTDOOR", -2)).isFalse();
    }
}
