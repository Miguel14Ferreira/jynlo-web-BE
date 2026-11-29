package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AutomatedAccountsTest {
    @Test
    void robotLookingAccountsAreRecognised() {
        assertThat(AutomatedAccounts.looksAutomated("maraedward.51004@gmail.com", null, "US")).isTrue();
        assertThat(AutomatedAccounts.looksAutomated("maraedward.51004@gmail.com", "", "us")).isTrue();
    }

    @Test
    void realPeopleAreNotHidden() {
        assertThat(AutomatedAccounts.looksAutomated("maraedward.51004@gmail.com", null, "PT")).isFalse();
        assertThat(AutomatedAccounts.looksAutomated("maraedward.51004@gmail.com", "https://x/p.jpg", "US")).isFalse();
        assertThat(AutomatedAccounts.looksAutomated("miguel@gmail.com", null, "US")).isFalse();
        assertThat(AutomatedAccounts.looksAutomated("maraedward.51004@gmail.com", null, null)).isFalse();
    }
}
