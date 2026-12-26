package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when a message is added to the chat of the player. */
public final class ChatEvent extends Event {

    private final String text;

    public ChatEvent(String text) {
        this.text = text;
    }

    /** Message without its formatting. */
    public String getText() {
        return text;
    }
}
