package es.aprsnavigator.app.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import es.aprsnavigator.app.model.Province;

public class ProvinceCatalogTest {

    @Test
    public void containsAllFiftyTwoProvinces() {
        assertEquals(52, ProvinceCatalog.all().size());
        java.util.HashSet<String> names = new java.util.HashSet<>();
        for (Province p : ProvinceCatalog.all()) {
            names.add(p.name);
            assertTrue("BBox inválida en " + p.name, p.minLat < p.maxLat && p.minLon < p.maxLon);
        }
        assertEquals(52, names.size());
    }

    @Test
    public void albaceteIsPresentAndCoversCapital() {
        Province a = ProvinceCatalog.albacete();
        assertEquals("Albacete", a.name);
        // La capital (38.994, -1.859) y Alcaraz (38.667, -2.556) caen dentro.
        assertTrue(38.994 >= a.minLat && 38.994 <= a.maxLat && -1.859 >= a.minLon && -1.859 <= a.maxLon);
        assertTrue(38.667 >= a.minLat && 38.667 <= a.maxLat && -2.556 >= a.minLon && -2.556 <= a.maxLon);
    }

    @Test
    public void searchIgnoresAccentsAndCase() {
        assertFalse(ProvinceCatalog.search("avila", 5).isEmpty());
        assertEquals("Ávila", ProvinceCatalog.search("AVILA", 5).get(0).name);
        assertFalse(ProvinceCatalog.search("albac", 5).isEmpty());
        assertEquals("Albacete", ProvinceCatalog.findByName("albacete").name);
        assertNotNull(ProvinceCatalog.search("a coru", 5));
    }
}
