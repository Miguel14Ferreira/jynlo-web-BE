package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MobilePushCallTextTest {
    @Test
    void callNotificationNamesTheCallerInThePhoneLanguage() {
        assertArrayEquals(new String[]{"📞 ana está a ligar-te", "Toca para atender na Jynlo."}, MobilePushDeliveryService.callText("ana", "pt"));
        assertArrayEquals(new String[]{"📞 ana is calling you", "Tap to answer on Jynlo."}, MobilePushDeliveryService.callText("ana", "en"));
    }

    @Test
    void eachKindGoesToItsAndroidChannel() {
        assertEquals("jynlo-calls", MobilePushDeliveryService.channelFor("CALL_INCOMING"));
        assertEquals("jynlo-messages", MobilePushDeliveryService.channelFor("CHAT_MENTION"));
        assertEquals("jynlo-games", MobilePushDeliveryService.channelFor("SESSION_INVITE"));
        assertEquals("jynlo-games", MobilePushDeliveryService.channelFor("WAITLIST_PROMOTED"));
        assertEquals("jynlo-payments", MobilePushDeliveryService.channelFor("PAYMENTS_COMPLETE"));
        assertEquals("jynlo-social", MobilePushDeliveryService.channelFor("SOCIAL_POST_LIKED"));
        assertEquals("jynlo-community", MobilePushDeliveryService.channelFor("TOURNAMENT_RESULT"));
        assertEquals("jynlo-other", MobilePushDeliveryService.channelFor("VENUE_BOOKING"));
    }
}
