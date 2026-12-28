package fr.campus.iot;

import static fr.campus.iot.Room.*;
import static org.eclipse.leshan.client.servers.ServerIdentity.SYSTEM;
import static org.eclipse.leshan.core.node.LwM2mSingleResource.newBooleanResource;
import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.leshan.core.node.LwM2mObjectInstance;
import org.eclipse.leshan.core.node.LwM2mResource;
import org.junit.jupiter.api.Test;

class RoomTest {
    private static Object read(Room room, int id) {
        return ((LwM2mResource) room.read(SYSTEM, id).getContent()).getValue();
    }

    private static void change(Room room, int id, boolean value) {
        assertTrue(room.write(SYSTEM, id, newBooleanResource(id, value)).isSuccess());
    }

    @Test void reactionToActuators() {
        Room room = new Room(1);
        change(room, LIGHT, false);
        change(room, AC, false);
        long base = (long) read(room, POWER);
        change(room, LIGHT, true);
        assertEquals(base + 180, read(room, POWER));
        change(room, AC, true);
        assertEquals(base + 180 + 1450, read(room, POWER));
        double initial = (double) read(room, TEMPERATURE);
        for (int i = 0; i < 10; i++) room.advance();
        double cooled = (double) read(room, TEMPERATURE);
        assertTrue(cooled < initial);
        change(room, AC, false);
        for (int i = 0; i < 10; i++) room.advance();
        assertTrue((double) read(room, TEMPERATURE) > cooled);
    }

    @Test void invalidUpdateIsRejectedInFull() {
        var room = new Room(2);
        boolean light = (boolean) read(room, LIGHT);
        var bad = new LwM2mObjectInstance(0, newBooleanResource(LIGHT, !light),
            newBooleanResource(OCCUPIED, false));
        assertFalse(room.write(SYSTEM, false, bad).isSuccess());
        assertEquals(light, read(room, LIGHT));
        assertEquals(0L, read(room, SEQUENCE));
    }

    @Test void staggeredOccupancyAndSensorBounds() {
        Room[] rooms = new Room[Campus.COUNT];
        for (int i = 0; i < rooms.length; i++) rooms[i] = new Room(i + 1);
        for (int step = 0; step < 140; step++) {
            int present = 0;
            for (Room room : rooms) {
                room.advance();
                if ((boolean) read(room, OCCUPIED)) present++;
                long lux = (long) read(room, LUX);
                double temperature = (double) read(room, TEMPERATURE);
                assertTrue(lux >= 70 && lux <= 600);
                assertTrue(temperature >= 20 && temperature <= 30);
            }
            assertTrue(present == 6 || present == 7);
        }
    }
}
