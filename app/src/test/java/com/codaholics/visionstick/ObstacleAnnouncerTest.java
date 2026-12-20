package com.codaholics.visionstick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ObstacleAnnouncerTest {

    // minScore 0.5, minArea 4%, same label every 6 s, anything every 2.5 s
    private final ObstacleAnnouncer announcer = new ObstacleAnnouncer(0.5f, 0.04f, 6000, 2500);

    @Test
    public void announcesObstacleWithDirection() {
        assertEquals("person ahead", announcer.consider("person", 0.9f, 0.5f, 0.2f, 0));
    }

    @Test
    public void reportsLeftAndRight() {
        assertEquals("on your left", ObstacleAnnouncer.direction(0.1f));
        assertEquals("ahead", ObstacleAnnouncer.direction(0.5f));
        assertEquals("on your right", ObstacleAnnouncer.direction(0.9f));
    }

    @Test
    public void ignoresIrrelevantWeakOrDistantObjects() {
        assertNull(announcer.consider("banana", 0.9f, 0.5f, 0.2f, 0));
        assertNull(announcer.consider("person", 0.3f, 0.5f, 0.2f, 0));
        assertNull(announcer.consider("person", 0.9f, 0.5f, 0.01f, 0));
        assertNull(announcer.consider(null, 0.9f, 0.5f, 0.2f, 0));
    }

    @Test
    public void doesNotRepeatTheSameObstacleTooOften() {
        assertEquals("chair ahead", announcer.consider("chair", 0.9f, 0.5f, 0.2f, 0));
        assertNull(announcer.consider("chair", 0.9f, 0.5f, 0.2f, 3000));
        assertEquals("chair ahead", announcer.consider("chair", 0.9f, 0.5f, 0.2f, 6000));
    }

    @Test
    public void waitsBetweenAnyTwoAnnouncements() {
        assertEquals("person ahead", announcer.consider("person", 0.9f, 0.5f, 0.2f, 0));
        assertNull(announcer.consider("car", 0.9f, 0.5f, 0.2f, 1000));
        assertEquals("car ahead", announcer.consider("car", 0.9f, 0.5f, 0.2f, 2500));
    }
}
