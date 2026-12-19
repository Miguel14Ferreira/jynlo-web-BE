package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QaAccountsTest {

    @Test
    void googlePlayTestDevicesAreRecognisedByTheirEmail() {
        assertTrue(QaAccounts.looksLikeStoreReviewer("taylorbaldwin.79373@gmail.com"));
        assertTrue(QaAccounts.looksLikeStoreReviewer("ChadMcdaniel.22193@gmail.com"));
        assertFalse(QaAccounts.looksLikeStoreReviewer("miguel.ferreira@gmail.com"));
        assertFalse(QaAccounts.looksLikeStoreReviewer("joao.1234@gmail.com"));
        assertFalse(QaAccounts.looksLikeStoreReviewer("rui.12345@sapo.pt"));
        assertFalse(QaAccounts.looksLikeStoreReviewer(null));
    }

    @Test
    void reviewAccountsAreHiddenOnceLoaded() {
        QaAccounts.replaceReviewUsernames(Set.of("taylorb123"));
        try {
            assertTrue(QaAccounts.isHidden("TaylorB123"));
            assertTrue(QaAccounts.isHidden("jynloteste01"));
            assertFalse(QaAccounts.isHidden("miguel"));
        } finally {
            QaAccounts.replaceReviewUsernames(Set.of());
        }
    }

    @Test
    void aRobotIsHiddenAsSoonAsItSignsUp() {
        QaAccounts.replaceReviewUsernames(Set.of());
        try {
            assertFalse(QaAccounts.isHidden("carytester65627"));
            QaAccounts.addReviewUsername("CaryTester65627");
            assertTrue(QaAccounts.isHidden("carytester65627"));
            assertTrue(QaAccounts.looksLikeStoreReviewer("carychristensen.65627@gmail.com"));
        } finally {
            QaAccounts.replaceReviewUsernames(Set.of());
        }
    }
}
