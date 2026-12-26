package fr.cerostudio.core.module.game;

/**
 * Turns presses of the sprint key into an on/off state. While on, the module holds the key down itself:
 * the only visible sign of a new press is then the key found up when the player releases it.
 */
final class SprintLatch {

    private enum State {
        OFF, FIRST_PRESS, ON
    }

    private State state = State.OFF;
    private boolean paused;

    /** @param keyDown state of the key in the game, before the module changes it. Returns true to hold it down. */
    boolean update(boolean keyDown) {
        if (paused) {
            // The game releases every key when a screen opens: this is not the player.
            paused = false;
            if (state == State.FIRST_PRESS) state = State.ON;
            return state == State.ON;
        }
        switch (state) {
            case OFF:
                if (keyDown) state = State.FIRST_PRESS;
                break;
            case FIRST_PRESS:
                if (!keyDown) state = State.ON;
                break;
            default:
                if (!keyDown) state = State.OFF;
        }
        return state == State.ON;
    }

    void pause() {
        paused = true;
    }

    void reset() {
        state = State.OFF;
        paused = false;
    }

    boolean isOn() {
        return state == State.ON;
    }
}
