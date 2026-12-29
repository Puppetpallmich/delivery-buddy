package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

class VersionsTest {
    @Test fun higherVersions() {
        assertTrue(Versions.newer("v1.1", "1.0")); assertTrue(Versions.newer("1.10", "1.9")); assertTrue(Versions.newer("v2", "1.9.9")); assertTrue(Versions.newer("1.0.1", "1.0"))
    }
    @Test fun sameOrLower() {
        assertFalse(Versions.newer("v1.0", "1.0")); assertFalse(Versions.newer("1.0.0", "1.0")); assertFalse(Versions.newer("0.9", "1.0")); assertFalse(Versions.newer("1.9", "1.10"))
    }
    @Test fun unreadableTagsAreNotUpdates() {
        for (t in listOf("", "latest", "v", "1.1-beta", "99999999999.0", "1..2")) assertFalse(t, Versions.newer(t, "1.0"))
    }
}
