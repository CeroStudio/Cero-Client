package fr.cerostudio.api.module.setting;

/** A number between two limits, rounded to a multiple of the step. */
public final class NumberSetting extends Setting<Double> {

    private final double min;
    private final double max;
    private final double step;

    public NumberSetting(String id, String name, double defaultValue, double min, double max, double step) {
        super(id, name, defaultValue);
        this.min = min;
        this.max = max;
        this.step = step;
    }

    public double min() {
        return min;
    }

    public double max() {
        return max;
    }

    public double step() {
        return step;
    }

    public int asInt() {
        return (int) Math.round(get());
    }

    public float asFloat() {
        return get().floatValue();
    }

    @Override
    Double sanitize(Double value) {
        if (value.isNaN()) return defaultValue();
        double rounded = min + Math.round((value - min) / step) * step;
        rounded = Math.round(rounded * 10000) / 10000.0; // 0.1 + 0.2 must stay 0.3
        return Math.max(min, Math.min(max, rounded));
    }

    @Override
    String format(Double value) {
        return value == Math.rint(value) ? Long.toString(value.longValue()) : value.toString();
    }

    @Override
    Double parse(String text) {
        return Double.valueOf(text);
    }
}
