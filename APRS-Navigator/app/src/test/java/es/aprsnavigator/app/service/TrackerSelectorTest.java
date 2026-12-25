package es.aprsnavigator.app.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class TrackerSelectorTest {

    private static TrackerSelector.Device device(String address, String name, int rssi, String... uuids) {
        return new TrackerSelector.Device(address, name, rssi, Arrays.asList(uuids));
    }

    @Test
    public void recognizesChirptennaByNameEvenWithoutServiceUuid() {
        TrackerSelector.Device tracker = device("C6:8F:42:51:43:E4", "Chirptenna APRS-43E4", -70);
        assertTrue(TrackerSelector.isSupported(tracker, ""));
        assertEquals(TrackerSelector.score(tracker, ""),
                TrackerSelector.score(device("11:22:33:44:55:66", "Chirptenna APRS-9999", -90), ""));
    }

    @Test
    public void ignoresUnrelatedDevices() {
        List<TrackerSelector.Device> devices = Arrays.asList(
                device("AA:BB:CC:DD:EE:01", "Mi Band 8", -40, "0000180d-0000-1000-8000-00805f9b34fb"),
                device("AA:BB:CC:DD:EE:02", "Auriculares", -50, "0000110b-0000-1000-8000-00805f9b34fb"),
                device("AA:BB:CC:DD:EE:03", "", -60));
        for (TrackerSelector.Device d : devices) {
            assertFalse(TrackerSelector.isSupported(d, ""));
        }
        assertEquals(null, TrackerSelector.chooseBest(devices, ""));
        assertEquals(null, TrackerSelector.chooseBest(Collections.emptyList(), ""));
    }

    @Test
    public void prefersBleKissOverNusAndHm10() {
        TrackerSelector.Device nus = device("AA:BB:CC:DD:EE:10", "Tracker", -40, TrackerSelector.UUID_NUS_SERVICE);
        TrackerSelector.Device hm10 = device("AA:BB:CC:DD:EE:11", "Tracker", -35, TrackerSelector.UUID_HM10_SERVICE);
        TrackerSelector.Device kiss = device("AA:BB:CC:DD:EE:12", "Tracker", -80, TrackerSelector.UUID_KISS_SERVICE);
        TrackerSelector.Device named = device("AA:BB:CC:DD:EE:13", "APRS Tracker", -30);

        assertTrue(TrackerSelector.score(kiss, "") > TrackerSelector.score(nus, ""));
        assertTrue(TrackerSelector.score(nus, "") > TrackerSelector.score(hm10, ""));
        assertTrue(TrackerSelector.score(hm10, "") > TrackerSelector.score(named, ""));
        List<TrackerSelector.Device> devices = Arrays.asList(named, hm10, nus, kiss);
        assertSame(kiss, TrackerSelector.chooseBest(devices, ""));
    }

    @Test
    public void savedTrackerWinsEvenWithWeakerSignalOrNoAdvertisementData() {
        TrackerSelector.Device saved = device("C6:8F:42:51:43:E4", "", -95);
        TrackerSelector.Device kiss = device("AA:BB:CC:DD:EE:12", "Otro", -30, TrackerSelector.UUID_KISS_SERVICE);
        List<TrackerSelector.Device> devices = Arrays.asList(kiss, saved);
        assertTrue(TrackerSelector.isSupported(saved, "c6:8f:42:51:43:e4"));
        assertSame(saved, TrackerSelector.chooseBest(devices, "C6:8F:42:51:43:E4"));
        // Sin tracker recordado se elige el BLE-KISS.
        assertSame(kiss, TrackerSelector.chooseBest(devices, ""));
    }

    @Test
    public void strongestSignalWinsAmongEqualPriority() {
        TrackerSelector.Device weak = device("AA:BB:CC:DD:EE:20", "Chirptenna APRS-1111", -85);
        TrackerSelector.Device strong = device("AA:BB:CC:DD:EE:21", "Chirptenna APRS-2222", -55);
        TrackerSelector.Device medium = device("AA:BB:CC:DD:EE:22", "Chirptenna APRS-3333", -70);
        assertSame(strong, TrackerSelector.chooseBest(Arrays.asList(weak, medium, strong), ""));
    }

    @Test
    public void acceptsShortUuidFormsAndDifferentCase() {
        TrackerSelector.Device hm10Short = device("AA:BB:CC:DD:EE:30", "", -60, "FFE0");
        TrackerSelector.Device nusUpper = device("AA:BB:CC:DD:EE:31", "", -60, TrackerSelector.UUID_NUS_SERVICE.toUpperCase());
        TrackerSelector.Device kissUpper = device("AA:BB:CC:DD:EE:32", "", -90, TrackerSelector.UUID_KISS_SERVICE.toUpperCase());
        assertTrue(TrackerSelector.isSupported(hm10Short, ""));
        assertTrue(TrackerSelector.isSupported(nusUpper, ""));
        assertTrue(TrackerSelector.isSupported(kissUpper, ""));
        assertSame(kissUpper, TrackerSelector.chooseBest(Arrays.asList(hm10Short, nusUpper, kissUpper), ""));
    }

    @Test
    public void nullListsAndEmptyValuesAreSafe() {
        TrackerSelector.Device d = new TrackerSelector.Device(null, null, -100, null);
        assertEquals("", d.address);
        assertEquals("", d.name);
        assertEquals(0, TrackerSelector.score(d, null));
        assertEquals(null, TrackerSelector.chooseBest(null, null));
    }
}
