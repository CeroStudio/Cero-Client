package fr.cerostudio.api.event;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class EventBus {

    private static final Logger LOGGER = Logger.getLogger("CeroApi-EventBus");

    private final class Registration<T extends Event> implements EventSubscription {
        final Class<T> eventType;
        final EventPriority priority;
        final Consumer<T> listener;
        final AtomicInteger failures = new AtomicInteger();
        volatile boolean active = true;

        Registration(Class<T> eventType, EventPriority priority, Consumer<T> listener) {
            this.eventType = eventType;
            this.priority = priority;
            this.listener = listener;
        }

        @Override
        public void unregister() {
            remove(this);
        }

        @Override
        public boolean isActive() {
            return active;
        }
    }

    // Each array is sorted by priority and never modified once published, so post() can iterate without copying.
    private final ConcurrentHashMap<Class<? extends Event>, Registration<?>[]> listeners = new ConcurrentHashMap<>();

    public <T extends Event> EventSubscription register(Class<T> eventType, EventPriority priority, Consumer<T> listener) {
        if (eventType == null || priority == null || listener == null) {
            throw new IllegalArgumentException("eventType, priority et listener sont obligatoires");
        }
        Registration<T> added = new Registration<>(eventType, priority, listener);
        listeners.compute(eventType, (type, current) -> {
            List<Registration<?>> next = new ArrayList<>();
            if (current != null) {
                for (Registration<?> registration : current) {
                    next.add(registration);
                }
            }
            int index = next.size();
            while (index > 0 && next.get(index - 1).priority.compareTo(priority) > 0) {
                index--;
            }
            next.add(index, added);
            return next.toArray(new Registration<?>[0]);
        });
        return added;
    }

    public <T extends Event> EventSubscription register(Class<T> eventType, Consumer<T> listener) {
        return register(eventType, EventPriority.NORMAL, listener);
    }

    @SuppressWarnings("unchecked")
    public <T extends Event> T post(T event) {
        Registration<?>[] registrations = listeners.get(event.getClass());
        if (registrations == null) {
            return event;
        }

        for (Registration<?> registration : registrations) {
            if (event.isCancelable() && event.isCancelled()) {
                break;
            }
            if (!registration.active) {
                continue;
            }
            try {
                ((Consumer<T>) registration.listener).accept(event);
            } catch (Throwable t) {
                logFailure(registration, t);
            }
        }
        return event;
    }

    private void remove(Registration<?> removed) {
        removed.active = false;
        listeners.computeIfPresent(removed.eventType, (type, current) -> {
            List<Registration<?>> next = new ArrayList<>(current.length);
            for (Registration<?> registration : current) {
                if (registration != removed) {
                    next.add(registration);
                }
            }
            return next.isEmpty() ? null : next.toArray(new Registration<?>[0]);
        });
    }

    // A tick listener can fail 40 times per second: only log the 1st, 10th, 100th... failure.
    private static void logFailure(Registration<?> registration, Throwable t) {
        int count = registration.failures.incrementAndGet();
        int step = count;
        while (step > 0 && step % 10 == 0) {
            step /= 10;
        }
        if (step == 1) {
            LOGGER.log(Level.WARNING, "Un listener de " + registration.eventType.getSimpleName()
                    + " a levé une exception (" + count + " fois)", t);
        }
    }
}
