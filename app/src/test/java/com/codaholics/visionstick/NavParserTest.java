package com.codaholics.visionstick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class NavParserTest {

    @Test
    public void detectsLeftAndRightTurns() {
        assertEquals("L", NavParser.parse("Turn left onto MG Road", "200 m"));
        assertEquals("R", NavParser.parse("200 m", "Turn right toward Anna Salai"));
        assertEquals("L", NavParser.parse("Slight left", null));
        assertEquals("R", NavParser.parse(null, "Keep right at the fork"));
    }

    @Test
    public void isCaseInsensitive() {
        assertEquals("L", NavParser.parse("TURN LEFT", ""));
    }

    @Test
    public void firstMentionedDirectionWins() {
        assertEquals("L", NavParser.parse("Turn left, then turn right", null));
        assertEquals("R", NavParser.parse("Turn right, then turn left", null));
    }

    @Test
    public void ignoresNotificationsWithoutTurns() {
        assertNull(NavParser.parse("Continue straight", "1.2 km"));
        assertNull(NavParser.parse("You have arrived", null));
        assertNull(NavParser.parse(null, null));
        assertNull(NavParser.parse("", ""));
    }
}
