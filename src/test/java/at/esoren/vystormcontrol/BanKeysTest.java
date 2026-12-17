package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BanKeysTest {
    @Test
    void givenAnIpv4Address_whenMasked_thenTheLastTwoOctetsAreHidden() {
        assertEquals("203.0.x.x", BanKeys.mask("203.0.113.7"));
    }

    @Test
    void givenAnIpv6Address_whenMasked_thenOnlyTheFirstTwoGroupsStay() {
        assertEquals("2001:db8:x:x", BanKeys.mask("2001:db8:0:0:0:0:0:1"));
    }

    @Test
    void givenNoOrAMalformedAddress_whenMasked_thenOnlyXIsShown() {
        assertEquals("x", BanKeys.mask(null));
        assertEquals("x", BanKeys.mask(" "));
        assertEquals("x", BanKeys.mask("1.2.3"));
    }

    @Test
    void givenTwoAddresses_whenHashed_thenEachKeyIsStableShortAndDistinct() {
        String a = BanKeys.hash("203.0.113.7");
        assertEquals(a, BanKeys.hash("203.0.113.7"));
        assertTrue(a.matches("ip[0-9a-f]{12}"), a);
        assertNotEquals(a, BanKeys.hash("203.0.113.8"));
    }
}
