package fr.cerostudio.api.event;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventBusTest {

    private static final class Ping extends Event {}

    private static final class CancelablePing extends Event {
        @Override
        public boolean isCancelable() {
            return true;
        }
    }

    private final EventBus bus = new EventBus();
    private final List<String> calls = new ArrayList<>();

    @Test
    void callsListenersByPriorityThenRegistrationOrder() {
        bus.register(Ping.class, EventPriority.LOWEST, e -> calls.add("lowest"));
        bus.register(Ping.class, e -> calls.add("normal1"));
        bus.register(Ping.class, EventPriority.HIGHEST, e -> calls.add("highest"));
        bus.register(Ping.class, e -> calls.add("normal2"));

        bus.post(new Ping());

        assertEquals(Arrays.asList("highest", "normal1", "normal2", "lowest"), calls);
    }

    @Test
    void failingListenerDoesNotStopTheOthers() {
        bus.register(Ping.class, e -> { throw new IllegalStateException("test"); });
        bus.register(Ping.class, e -> { throw new NoClassDefFoundError("test"); });
        bus.register(Ping.class, e -> calls.add("ok"));

        assertDoesNotThrow(() -> bus.post(new Ping()));

        assertEquals(Arrays.asList("ok"), calls);
    }

    @Test
    void unregisteredListenerIsNoLongerCalled() {
        EventSubscription first = bus.register(Ping.class, e -> calls.add("first"));
        bus.register(Ping.class, e -> calls.add("second"));

        first.unregister();
        first.unregister();
        bus.post(new Ping());

        assertFalse(first.isActive());
        assertEquals(Arrays.asList("second"), calls);
    }

    @Test
    void listenersCanChangeDuringAPost() {
        EventSubscription[] last = new EventSubscription[1];
        bus.register(Ping.class, e -> {
            last[0].unregister();
            bus.register(Ping.class, x -> calls.add("added"));
        });
        last[0] = bus.register(Ping.class, e -> calls.add("removed"));

        bus.post(new Ping());
        assertTrue(calls.isEmpty());

        bus.post(new Ping());
        assertEquals(Arrays.asList("added"), calls);
    }

    @Test
    void cancelledEventStopsAtTheCancellingListener() {
        bus.register(CancelablePing.class, EventPriority.HIGH, e -> e.setCancelled(true));
        bus.register(CancelablePing.class, e -> calls.add("late"));

        assertTrue(bus.post(new CancelablePing()).isCancelled());
        assertTrue(calls.isEmpty());
    }
}
