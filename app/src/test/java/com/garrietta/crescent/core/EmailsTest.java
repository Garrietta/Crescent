package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** Email addresses in the suggestion row. */
public final class EmailsTest {
    private static Map<String, Integer> known() {
        Map<String, Integer> m = new HashMap<>();
        m.put("garrett@example.com", 5);
        m.put("g.work@company.org", 2);
        return m;
    }

    @Test
    public void recognisesAddresses() {
        assertTrue(Emails.isEmail("garrett@example.com"));
        assertTrue(Emails.isEmail("a.b+c@sub.domain.co"));
        assertFalse(Emails.isEmail("garrett@"));
        assertFalse(Emails.isEmail("not an email"));
    }

    @Test
    public void anEmailFieldOffersRememberedAddressesStraightAway() {
        List<String> s = Emails.suggest("", known(), true, 3);
        assertEquals("garrett@example.com", s.get(0));
        assertEquals(2, s.size());
    }

    @Test
    public void typedLettersNarrowThem() {
        assertEquals("g.work@company.org", Emails.suggest("g.", known(), true, 3).get(0));
    }

    @Test
    public void afterTheAtTheEndOfAnAddressIsOffered() {
        List<String> s = Emails.suggest("sam@g", known(), false, 3);
        assertEquals("sam@gmail.com", s.get(0));
        List<String> e = Emails.suggest("sam@", known(), false, 3);
        assertEquals("sam@example.com", e.get(0)); // a domain used before comes first
    }

    @Test
    public void ordinaryWordsInOrdinaryFieldsGetNothing() {
        assertTrue(Emails.suggest("hello", known(), false, 3).isEmpty());
    }

    @Test
    public void findsThePartlyTypedAddress() {
        assertEquals("garrett@ex", Emails.token("my mail is garrett@ex"));
        assertEquals("", Emails.token("word "));
    }
}
