package fr.cerostudio.core.ui;

import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the filled paths of an SVG icon: enough for icon libraries, not for any drawing. */
final class Svg {

    private static final Pattern PATH = Pattern.compile("<path[^>]*?\\sd=\"([^\"]*)\"");
    private static final Pattern VIEW_BOX = Pattern.compile("viewBox=\"([^\"]*)\"");
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?");

    private final String data;
    private int at;
    private final Path2D.Double path = new Path2D.Double(Path2D.WIND_NON_ZERO);
    private double x;
    private double y;
    private double controlX; // last control point, for the smooth curves
    private double controlY;

    private Svg(String data) {
        this.data = data;
    }

    /** The shape is scaled to a square of side 1. */
    static Path2D parse(String svg) {
        double[] box = {0, 0, 256, 256};
        Matcher view = VIEW_BOX.matcher(svg);
        if (view.find()) {
            String[] parts = view.group(1).trim().split("[\\s,]+");
            for (int i = 0; i < 4; i++) box[i] = Double.parseDouble(parts[i]);
        }
        Path2D.Double shape = new Path2D.Double(Path2D.WIND_NON_ZERO);
        Matcher paths = PATH.matcher(svg);
        while (paths.find()) shape.append(new Svg(paths.group(1)).read(), false);
        double size = Math.max(box[2], box[3]);
        AffineTransform fit = AffineTransform.getScaleInstance(1 / size, 1 / size);
        fit.translate(-box[0], -box[1]);
        shape.transform(fit);
        return shape;
    }

    private Path2D read() {
        char command = 0;
        char previous = 0;
        while (skipSpaces()) {
            char c = data.charAt(at);
            if (Character.isLetter(c)) {
                command = c;
                at++;
            } else if (command == 'M') {
                command = 'L';
            } else if (command == 'm') {
                command = 'l';
            }
            apply(command, Character.toUpperCase(previous));
            previous = command;
        }
        return path;
    }

    private void apply(char command, char previous) {
        boolean relative = Character.isLowerCase(command);
        double baseX = relative ? x : 0;
        double baseY = relative ? y : 0;
        boolean smoothCubic = previous == 'C' || previous == 'S';
        boolean smoothQuad = previous == 'Q' || previous == 'T';
        double x1;
        double y1;
        switch (Character.toUpperCase(command)) {
            case 'M':
                moveTo(baseX + number(), baseY + number());
                path.moveTo(x, y);
                break;
            case 'L':
                moveTo(baseX + number(), baseY + number());
                path.lineTo(x, y);
                break;
            case 'H':
                moveTo(baseX + number(), y);
                path.lineTo(x, y);
                break;
            case 'V':
                moveTo(x, baseY + number());
                path.lineTo(x, y);
                break;
            case 'C':
                x1 = baseX + number();
                y1 = baseY + number();
                cubic(x1, y1, baseX, baseY);
                break;
            case 'S':
                x1 = smoothCubic ? 2 * x - controlX : x;
                y1 = smoothCubic ? 2 * y - controlY : y;
                cubic(x1, y1, baseX, baseY);
                break;
            case 'Q':
                x1 = baseX + number();
                y1 = baseY + number();
                quad(x1, y1, baseX, baseY);
                break;
            case 'T':
                x1 = smoothQuad ? 2 * x - controlX : x;
                y1 = smoothQuad ? 2 * y - controlY : y;
                quad(x1, y1, baseX, baseY);
                break;
            case 'A':
                arc(number(), number(), number(), flag(), flag(), baseX + number(), baseY + number());
                break;
            case 'Z':
                path.closePath();
                Point2D start = path.getCurrentPoint();
                x = start.getX();
                y = start.getY();
                break;
            default:
                throw new IllegalArgumentException("commande SVG inconnue : " + command);
        }
    }

    private void moveTo(double toX, double toY) {
        x = toX;
        y = toY;
    }

    private void cubic(double x1, double y1, double baseX, double baseY) {
        controlX = baseX + number();
        controlY = baseY + number();
        moveTo(baseX + number(), baseY + number());
        path.curveTo(x1, y1, controlX, controlY, x, y);
    }

    private void quad(double x1, double y1, double baseX, double baseY) {
        controlX = x1;
        controlY = y1;
        moveTo(baseX + number(), baseY + number());
        path.quadTo(x1, y1, x, y);
    }

    /** From two points on an ellipse to its center: formulas of the SVG specification, F.6.5. */
    private void arc(double rx, double ry, double angle, boolean large, boolean sweep, double toX, double toY) {
        double fromX = x;
        double fromY = y;
        moveTo(toX, toY);
        rx = Math.abs(rx);
        ry = Math.abs(ry);
        if (rx == 0 || ry == 0) {
            path.lineTo(toX, toY);
            return;
        }
        if (fromX == toX && fromY == toY) return;
        double phi = Math.toRadians(angle);
        double cos = Math.cos(phi);
        double sin = Math.sin(phi);
        double halfX = (fromX - toX) / 2;
        double halfY = (fromY - toY) / 2;
        double px = cos * halfX + sin * halfY;
        double py = -sin * halfX + cos * halfY;
        double tooSmall = px * px / (rx * rx) + py * py / (ry * ry);
        if (tooSmall > 1) {
            rx *= Math.sqrt(tooSmall);
            ry *= Math.sqrt(tooSmall);
        }
        double down = rx * rx * py * py + ry * ry * px * px;
        double factor = Math.sqrt(Math.max(0, (rx * rx * ry * ry - down) / down)) * (large == sweep ? -1 : 1);
        double cx = factor * rx * py / ry;
        double cy = -factor * ry * px / rx;
        double start = Math.toDegrees(Math.atan2((py - cy) / ry, (px - cx) / rx));
        double end = Math.toDegrees(Math.atan2((-py - cy) / ry, (-px - cx) / rx));
        double extent = end - start;
        if (sweep && extent < 0) extent += 360;
        if (!sweep && extent > 0) extent -= 360;

        // Arc2D counts the angles in the other direction.
        Arc2D.Double arc = new Arc2D.Double(-rx, -ry, 2 * rx, 2 * ry, -start, -extent, Arc2D.OPEN);
        AffineTransform place = AffineTransform.getTranslateInstance(
                cos * cx - sin * cy + (fromX + toX) / 2, sin * cx + cos * cy + (fromY + toY) / 2);
        place.rotate(phi);
        path.append(arc.getPathIterator(place), true);
    }

    private boolean skipSpaces() {
        while (at < data.length() && (data.charAt(at) == ',' || Character.isWhitespace(data.charAt(at)))) at++;
        return at < data.length();
    }

    private double number() {
        skipSpaces();
        Matcher matcher = NUMBER.matcher(data).region(at, data.length());
        if (!matcher.lookingAt()) throw new IllegalArgumentException("nombre attendu à la position " + at);
        at = matcher.end();
        return Double.parseDouble(matcher.group());
    }

    /** A single character: the next number can follow without a space. */
    private boolean flag() {
        skipSpaces();
        return data.charAt(at++) == '1';
    }
}
