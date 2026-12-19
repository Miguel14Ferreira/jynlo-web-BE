package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class MobilePushCallTextTest {
    @Test
    void callNotificationNamesTheCallerInThePhoneLanguage() {
        assertArrayEquals(new String[]{"📞 ana está a ligar-te", "Toca para atender na Jynlo."}, MobilePushDeliveryService.callText("ana", "pt"));
        assertArrayEquals(new String[]{"📞 ana is calling you", "Tap to answer on Jynlo."}, MobilePushDeliveryService.callText("ana", "en"));
    }
}
