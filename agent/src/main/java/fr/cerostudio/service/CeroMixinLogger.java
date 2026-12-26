package fr.cerostudio.service;

import org.spongepowered.asm.logging.Level;
import org.spongepowered.asm.logging.LoggerAdapterAbstract;

import java.io.PrintStream;

/** Sends Mixin logs to the console. Debug and trace need -Dcero.debug=true. */
final class CeroMixinLogger extends LoggerAdapterAbstract {

    private static final boolean DEBUG = Boolean.getBoolean("cero.debug");

    CeroMixinLogger(String name) {
        super(name);
    }

    @Override
    public String getType() {
        return "CeroLogger";
    }

    @Override
    public void catching(Level level, Throwable t) {
        log(level, "Exception interceptée", t);
    }

    @Override
    public <T extends Throwable> T throwing(T t) {
        return t;
    }

    @Override
    public void log(Level level, String message, Object... params) {
        if (!isEnabled(level)) {
            return;
        }
        FormattedMessage formatted = new FormattedMessage(message, params);
        write(level, formatted.getMessage(), formatted.getThrowable());
    }

    @Override
    public void log(Level level, String message, Throwable t) {
        if (isEnabled(level)) {
            write(level, message, t);
        }
    }

    private static boolean isEnabled(Level level) {
        return DEBUG || (level != Level.DEBUG && level != Level.TRACE);
    }

    private void write(Level level, String message, Throwable t) {
        PrintStream out = level == Level.ERROR || level == Level.FATAL ? System.err : System.out;
        out.println("[" + level + "] [" + getId() + "] " + message);
        if (t != null) {
            t.printStackTrace(out);
        }
    }
}
