package fr.cerostudio.api.event;

/** Handle returned by {@link EventBus#register}, used to stop receiving events. */
public interface EventSubscription {

    void unregister();

    boolean isActive();
}
