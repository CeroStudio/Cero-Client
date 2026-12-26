package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when the game computes the light of the world. 0 is dark, 1 is the brightest option of the game. */
public final class GammaEvent extends Event {

    private double gamma;

    public GammaEvent(double gamma) {
        this.gamma = gamma;
    }

    public double getGamma() {
        return gamma;
    }

    public void setGamma(double gamma) {
        this.gamma = gamma;
    }
}
