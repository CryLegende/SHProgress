package org.Cry_Legende.sHProgress.tree;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Les noms des arbres deviennent des identifiants du jeu, toujours les mêmes pour un même nom. */
class ResourceIdsTest {

    @Test
    void lowercaseIsEnough() {
        assertTrue(ResourceIds.valid("Charbon_2.x-y/z"));
        assertEquals("charbon_2.x-y/z", ResourceIds.path("Charbon_2.x-y/z"));
    }

    @Test
    void otherCharactersAreEncodedByCode() {
        assertFalse(ResourceIds.valid("Mineur Épais"));
        assertEquals("mineur_20__e9_pais", ResourceIds.path("Mineur Épais"));
    }

    @Test
    void differentNamesStayDifferent() {
        assertFalse(ResourceIds.path("é").equals(ResourceIds.path("è")));
        assertFalse(ResourceIds.path("a b").equals(ResourceIds.path("a_b")));
    }
}
