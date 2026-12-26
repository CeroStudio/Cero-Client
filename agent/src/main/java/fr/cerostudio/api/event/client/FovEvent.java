package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when the game computes the field of view of the world, several times per frame. In degrees. */
public final class FovEvent extends Event {

    private double fov;

    public FovEvent(double fov) {
        this.fov = fov;
    }

    public double getFov() {
        return fov;
    }

    public void setFov(double fov) {
        this.fov = fov;
    }
}
