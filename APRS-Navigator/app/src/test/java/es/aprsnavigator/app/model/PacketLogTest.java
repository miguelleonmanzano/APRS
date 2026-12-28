package es.aprsnavigator.app.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class PacketLogTest {

    private static PacketLog fromRaw(String raw) {
        PacketLog p = new PacketLog();
        p.raw = raw;
        p.fillRouteFromRaw();
        return p;
    }

    @Test
    public void readsDestinationAndUsedDigisFromHeader() {
        PacketLog p = fromRaw("EA1XYZ-10>APLRG1,EA1ABC-11*:!L:h,bN\"z4#GLoRa APRS");
        assertEquals("EA1XYZ-10", p.source);
        assertEquals("APLRG1", p.destination);
        assertEquals(Collections.singletonList("EA1ABC-11"), p.path);
        assertEquals(Collections.singletonList("EA1ABC-11"), p.usedDigis);
        assertEquals("!L:h,bN\"z4#GLoRa APRS", p.info);
        assertFalse(p.routeUnknown());
    }

    /** Los saltos sin «*» se piden pero nadie los ha usado todavía. */
    @Test
    public void separatesRequestedHopsFromUsedOnes() {
        PacketLog p = fromRaw("EA1ABC-7>APRS,EA1ABC-11*,WIDE1-1,WIDE2-1:>En ruta");
        assertEquals(Arrays.asList("EA1ABC-11", "WIDE1-1", "WIDE2-1"), p.path);
        assertEquals(Collections.singletonList("EA1ABC-11"), p.usedDigis);
    }

    @Test
    public void directPacketHasNoHops() {
        PacketLog p = fromRaw("EA1ABC-7>APRS:!3858.95N/00151.20W>");
        assertEquals("APRS", p.destination);
        assertTrue(p.path.isEmpty());
        assertTrue(p.usedDigis.isEmpty());
        assertFalse(p.routeUnknown());
    }

    /** El «:» de un mensaje APRS no debe partir la cabecera por el sitio equivocado. */
    @Test
    public void messageColonsDoNotBreakTheHeader() {
        PacketLog p = fromRaw("EA1ABC>APRS,TCPIP,EA1ABC-17*,ED5YAW-10::EA4URC-10:TEST{51}");
        assertEquals("APRS", p.destination);
        assertEquals(Arrays.asList("TCPIP", "EA1ABC-17", "ED5YAW-10"), p.path);
        assertEquals(Collections.singletonList("EA1ABC-17"), p.usedDigis);
        assertEquals(":EA4URC-10:TEST{51}", p.info);
    }

    /** Lo ya guardado manda: una trama con ruta propia no se reescribe desde el raw. */
    @Test
    public void keepsStoredRouteWhenPresent() {
        PacketLog p = new PacketLog();
        p.raw = "EA1XYZ-10>APLRG1,EA1ABC-11*:texto";
        p.destination = "APLRG1";
        p.path.add("EA1ABC-99");
        p.fillRouteFromRaw();
        assertEquals(Collections.singletonList("EA1ABC-99"), p.path);
    }

    @Test
    public void unknownRouteWhenThereIsNothingToRead() {
        PacketLog p = fromRaw("");
        assertTrue(p.routeUnknown());
        assertTrue(fromRaw("texto suelto sin cabecera").routeUnknown());
    }
}
